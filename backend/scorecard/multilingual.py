"""Multilingual suite (Task H3): the product's 11 languages, measured through its own paths.

`uv run python -m scorecard.multilingual --runs 2 --label multilingual-run1` (from backend/).

For each language:

(a) planner cases. The goals of C2, C3, C7 and C9, machine-translated (synthetic), go through
    the live tree's `StepService._plan` on the same captured screens with the same accepted
    answers. The instruction then goes through `StepService._spoken_instruction`, the
    product's language repair. The suite records the language of what the thinker wrote and
    what the person would hear (Sarvam `/text-lid`, quoted screen labels masked). It also
    checks that every quoted label is exactly a label on the screen and is heard word for
    word.
(b) speech round trip. Bulbul speaks each goal, Saaras transcribes it through the product's
    own client, and the suite computes the character error rate. The audio stays in memory.
(c) fixed phrases. Every `PhraseKey` goes through `localised_phrase` (cache cleared), and
    `/text-lid` must agree with the language.

`--translate-goals` makes the goals fixture once (the product's `SarvamHttp.translate`,
mayura:v1). Inputs are synthetic; native-speaker review is pending. Records hold codes,
counts and rates only: never goals, instructions, labels, transcripts or audio.
`--rerender <jsonl>` renders a result's markdown again from its records.

Nothing here imports `nativeguide` at module level; the CLI imports the live tree only.
"""

from __future__ import annotations

import argparse
import asyncio
import hashlib
import inspect
import json
import math
import os
import re
import statistics
import sys
import tempfile
import time
import unicodedata
from collections import Counter, defaultdict
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from datetime import datetime
from pathlib import Path
from typing import Any

from scorecard.cases import FIXTURES, Case, case_by_id, load_fixture
from scorecard.report import (
    IST,
    PRICE_NOTE,
    PRICE_READ,
    PRICE_SOURCE,
    PRICES,
    _pct,
    _pick,
    _short,
    _when,
    estimate_cost,
    result_paths,
    write_result,
)
from scorecard.runner import (
    BACKEND,
    ENV_FILE,
    LIVE_SRC,
    definitions_sha256,
    redact_path,
    tree_sha256,
)
from scorecard.scoring import Outcome, Score, clopper_pearson, score
from scorecard.worker import (
    _FATAL,
    BACKOFF_S,
    PACE_S,
    ScorecardAbort,
    ScriptedPort,
    Throttled,
    TreeDriver,
    _status,
    import_tree,
)

LANGUAGES = (
    "kn-IN",
    "hi-IN",
    "en-IN",
    "bn-IN",
    "gu-IN",
    "ml-IN",
    "mr-IN",
    "od-IN",
    "pa-IN",
    "ta-IN",
    "te-IN",
)
"""The product's `Language` values (a test checks they agree)."""
ENGLISH = "en-IN"
BASE_CASE_IDS = ("C2", "C3", "C7", "C9")
SYNTHETIC_NOTICE = "inputs are synthetic; native-speaker review pending"
GOALS_FILE = FIXTURES / "multilingual" / "goals.json"
OUT_DIR = BACKEND.parent / "docs" / "scorecard"
MAX_COST_RS = 50.0
LID_LIMIT = 1000
"""`/text-lid` reads at most this many characters (the product's client cuts the input)."""

TEXT_PRICES = {
    "translate": 2.0,
    "identify_language": 0.35,
    "speak": 2.0,
    "transcribe_per_min": 0.49,
}
"""Rupees, excluding GST: translate (mayura:v1), language identification and Bulbul v4 Flash
per 1,000 characters; Saaras per minute of audio, billed per second. Source PRICE_SOURCE,
read PRICE_READ."""

_CODE = re.compile(r"[a-z]{2,3}-[A-Za-z]{2}")
_EVENTS_SHOWN = (
    "label_loss",
    "language_mismatch",
    "language_check_failed",
    "language_repair_skipped",
    "language_repair_timed_out",
    "spoken_text_rejected",
    "planner_call_timed_out",
    "planner_call_failed",
    "planner_invalid_reply",
    "guard_failure",
    "planner_retry_skipped",
    "step_budget_exceeded",
)


# --- goals and cases ---


def goal_groups() -> dict[str, tuple[str, ...]]:
    """The English goals of the base cases, each with the cases that share it."""
    groups: dict[str, list[str]] = {}
    for case_id in BASE_CASE_IDS:
        groups.setdefault(case_by_id(case_id).goal, []).append(case_id)
    return {goal: tuple(ids) for goal, ids in groups.items()}


def multilingual_cases(goals: dict[str, dict[str, str]], languages: list[str]) -> list[Case]:
    """The base cases in each language: translated goal, same screen and accepted answers.

    English keeps the original goal. A missing translation raises KeyError: a case never
    falls back to the English goal silently.
    """
    cases = []
    for language in languages:
        for case_id in BASE_CASE_IDS:
            base = case_by_id(case_id)
            goal = base.goal if language == ENGLISH else goals[base.goal][language]
            cases.append(
                Case(
                    id=f"{case_id}-{language[:2]}",
                    goal=goal,
                    language=language,
                    fixture=base.fixture,
                    accepted_ids=set(base.accepted_ids),
                    accepted_actions=base.accepted_actions,
                    split=base.split,
                    history=list(base.history),
                )
            )
    return cases


# --- measures ---


def normalise_for_cer(text: str) -> str:
    """NFC, casefolded, without punctuation or format characters (such as ZWJ, ZWNJ),
    whitespace collapsed."""
    text = unicodedata.normalize("NFC", text).casefold()
    kept = "".join(ch for ch in text if not unicodedata.category(ch).startswith(("P", "Cf")))
    return " ".join(kept.split())


def levenshtein(a: str, b: str) -> int:
    """Edit distance over code points: insertions, deletions and substitutions."""
    if len(a) < len(b):
        a, b = b, a
    previous = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        current = [i]
        for j, cb in enumerate(b, 1):
            current.append(min(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + (ca != cb)))
        previous = current
    return previous[-1]


def char_error_rate(reference: str, hypothesis: str) -> float:
    """Edits from the normalised reference to the normalised hypothesis, per reference
    code point. Raises ValueError for an empty reference."""
    ref = normalise_for_cer(reference)
    if not ref:
        raise ValueError("empty reference")
    return levenshtein(ref, normalise_for_cer(hypothesis)) / len(ref)


def same_language(code: str | None, language: str) -> bool:
    """A `/text-lid` code against a product language; Sarvam may report Odia as "or-IN"."""
    if not code:
        return False
    found = code.casefold()
    if found == "or-in":
        found = "od-in"
    return found == language.casefold()


_BITRATES_V1_L3 = (0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
_BITRATES_V2_L3 = (0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)


def mp3_duration_s(data: bytes) -> float | None:
    """Seconds of a constant-bitrate MP3, from its size and first frame header; None if it
    is not MPEG Layer III."""
    offset = 0
    if data[:3] == b"ID3" and len(data) >= 10:
        size = (data[6] & 0x7F) << 21 | (data[7] & 0x7F) << 14 | (data[8] & 0x7F) << 7
        offset = 10 + (size | (data[9] & 0x7F))
    header = data[offset : offset + 4]
    if len(header) < 4 or header[0] != 0xFF or header[1] & 0xE0 != 0xE0:
        return None
    version, layer, index = (header[1] >> 3) & 0x3, (header[1] >> 1) & 0x3, header[2] >> 4
    if layer != 1 or version == 1 or index in (0, 15):
        return None
    kbps = (_BITRATES_V1_L3 if version == 3 else _BITRATES_V2_L3)[index]
    return (len(data) - offset) * 8 / (kbps * 1000)


def label_check(
    labels: list[str], screen_labels: list[str], spoken: str
) -> tuple[bool | None, bool | None]:
    """(every quoted label is exactly a screen label, every one is in the spoken text);
    (None, None) when the instruction quotes no label."""
    if not labels:
        return None, None
    on_screen = set(screen_labels)
    return all(label in on_screen for label in labels), all(label in spoken for label in labels)


def mask_known(text: str, labels: list[str]) -> str:
    """`text` with each known screen label replaced by [[Ln]] (n: its place in `labels`),
    longest first, as the product masks labels before language identification."""
    order = sorted(range(len(labels)), key=lambda i: -len(labels[i]))
    for i in order:
        text = text.replace(labels[i], f"\x00{i + 1}\x00")
    return re.sub(r"\x00(\d+)\x00", r"[[L\1]]", text)


def _is_latin_word(word: str) -> bool:
    """A word whose letters are all Latin (an English word kept in a translation)."""
    letters = [ch for ch in word if ch.isalpha()]
    return bool(letters) and all(unicodedata.name(ch, "").startswith("LATIN") for ch in letters)


def _code(value: str | None) -> str | None:
    """A language code, or "other" for anything else (content-free records)."""
    if value is None:
        return None
    return value if _CODE.fullmatch(value) else "other"


def estimate_text_cost(usage: dict[str, float]) -> dict[str, float]:
    """Rupees per service from the pacer's usage counters (all phases)."""
    sums: defaultdict[str, float] = defaultdict(float)
    for key, value in usage.items():
        if "." in key:
            sums[key.split(".", 1)[1]] += value
    return {
        "translate": sums["translate_chars"] * TEXT_PRICES["translate"] / 1000,
        "identify_language": sums["identify_language_chars"]
        * TEXT_PRICES["identify_language"]
        / 1000,
        "speak": sums["speak_chars"] * TEXT_PRICES["speak"] / 1000,
        "transcribe": sums["transcribe_s"] / 60 * TEXT_PRICES["transcribe_per_min"],
    }


# --- the paced port ---


class CallPacer:
    """The tree's raw Sarvam port, with every non-chat call paced, classified and counted.

    Chat passes straight through: the PacedPort around this one paces and times it. Other
    calls start at least `pace_s` apart. A refusal (HTTP 429 or 5xx) or network failure raises
    `Throttled`, which no product code catches, so the driver replays the decision (or
    `measured` retries a measurement). HTTP 401, 402 or 403 raises `ScorecardAbort`. A timeout
    or other error goes to the product as in the app. `usage` counts billable units of
    answered calls by phase; `decision_lid` and `decision_translations` record the product's
    own language codes and translations of the current decision.
    """

    def __init__(
        self,
        inner: Any,
        *,
        error_type: type[Exception],
        timeout_type: type[Exception],
        pace_s: float = PACE_S,
        sleep: Callable[[float], Awaitable[None]] = asyncio.sleep,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self._inner = inner
        self.error_type = error_type
        self._timeout_type = timeout_type
        self._pace_s = pace_s
        self.sleep = sleep
        self._clock = clock
        self._last_start: float | None = None
        self.phase = "product"
        self.usage: defaultdict[str, float] = defaultdict(float)
        self.decision_lid: list[str] = []
        self.decision_translations = 0

    def begin_decision(self) -> None:
        self.decision_lid = []
        self.decision_translations = 0

    async def chat(self, messages: Any, json_schema: Any, **kwargs: Any) -> str:
        reply: str = await self._inner.chat(messages, json_schema, **kwargs)
        return reply

    async def identify_language(self, text: str) -> str:
        code: str = await self._call(
            "identify_language",
            "chars",
            min(len(text), LID_LIMIT),
            self._inner.identify_language,
            text,
        )
        if self.phase == "product":
            self.decision_lid.append(_code(code) or "other")
        return code

    async def translate(self, text: str, target: Any, **kwargs: Any) -> str:
        """Passes the tree's own options through (such as `source` and `model`)."""
        translated: str = await self._call(
            "translate", "chars", len(text), self._inner.translate, text, target, **kwargs
        )
        if self.phase == "product":
            self.decision_translations += 1
        return translated

    async def speak(self, text: str, language: Any) -> bytes:
        audio: bytes = await self._call(
            "speak", "chars", len(text), self._inner.speak, text, language
        )
        return audio

    async def transcribe(self, audio: bytes, language: Any, keyterms: list[str]) -> str:
        seconds = math.ceil(mp3_duration_s(audio) or 0.0)
        transcript: str = await self._call(
            "transcribe", "s", seconds, self._inner.transcribe, audio, language, keyterms
        )
        return transcript

    async def _call(
        self, name: str, unit: str, units: float, fn: Any, *args: Any, **kwargs: Any
    ) -> Any:
        if self._last_start is not None:
            gap = self._pace_s - (self._clock() - self._last_start)
            if gap > 0:
                await self.sleep(gap)
        self._last_start = self._clock()
        try:
            result = await fn(*args, **kwargs)
        except self._timeout_type:
            self.usage["errors"] += 1
            raise
        except self.error_type as exc:
            status = _status(exc)
            if status in _FATAL:
                raise ScorecardAbort(f"Sarvam answered HTTP {status}; run stopped") from None
            if status == 429 or (status is not None and status >= 500):
                self.usage["refusals"] += 1
                raise Throttled(f"HTTP {status}") from None
            if status is None and "request failed" in str(exc):
                self.usage["network_errors"] += 1
                raise Throttled("network") from None
            self.usage["errors"] += 1
            raise
        except asyncio.CancelledError:
            self.usage["cut"] += 1
            raise
        self.usage[f"{self.phase}.{name}_calls"] += 1
        self.usage[f"{self.phase}.{name}_{unit}"] += units
        return result


async def measured(
    port: CallPacer,
    fn: Callable[..., Awaitable[Any]],
    *args: Any,
    backoff_s: tuple[float, ...] = BACKOFF_S,
) -> Any:
    """A measurement call, retried after each backoff pause while throttled; None if it gave
    up or failed (the failure is already counted)."""
    for wait in (0.0, *backoff_s):
        if wait:
            await port.sleep(wait)
        try:
            return await fn(*args)
        except Throttled:
            continue
        except port.error_type:
            return None
    port.usage["gave_up"] += 1
    return None


# --- offline stand-in ---

SCRIPT_SAMPLES = {
    "hi-IN": "हिंदी",
    "kn-IN": "ಕನ್ನಡ",
    "bn-IN": "বাংলা",
    "gu-IN": "ગુજરાતી",
    "ml-IN": "മലയാളം",
    "mr-IN": "मराठी",
    "od-IN": "ଓଡ଼ିଆ",
    "pa-IN": "ਪੰਜਾਬੀ",
    "ta-IN": "தமிழ்",
    "te-IN": "తెలుగు",
}
_SCRIPTS = (
    (0x0900, 0x097F, "hi-IN"),
    (0x0980, 0x09FF, "bn-IN"),
    (0x0A00, 0x0A7F, "pa-IN"),
    (0x0A80, 0x0AFF, "gu-IN"),
    (0x0B00, 0x0B7F, "or-IN"),
    (0x0B80, 0x0BFF, "ta-IN"),
    (0x0C00, 0x0C7F, "te-IN"),
    (0x0C80, 0x0CFF, "kn-IN"),
    (0x0D00, 0x0D7F, "ml-IN"),
)
_FAKE_MP3 = b"\xff\xf3\xc0\x00"


class OfflineSarvam(ScriptedPort):
    """Offline Sarvam for tests: canned planner replies (by case id, else base case id),
    language ID by script, "translation" that prefixes a word of the target script, and
    speech that carries its text."""

    async def chat(self, messages: Any, json_schema: Any, **kwargs: Any) -> str:
        if self.case_id not in self._replies:
            self.case_id = self.case_id.split("-", 1)[0]
        return await super().chat(messages, json_schema, **kwargs)

    async def identify_language(self, text: str) -> str:
        for language, sample in SCRIPT_SAMPLES.items():
            if sample in text:
                return "or-IN" if language == "od-IN" else language
        for ch in text:
            for low, high, language in _SCRIPTS:
                if low <= ord(ch) <= high:
                    return language
        return ENGLISH

    async def translate(self, text: str, target: Any, **kwargs: Any) -> str:
        return f"{SCRIPT_SAMPLES.get(str(target), '')} {text}".strip()

    async def speak(self, text: str, language: Any) -> bytes:
        return _FAKE_MP3 + text.encode("utf-8")

    async def transcribe(self, audio_wav: bytes, language: Any, keyterms: list[str]) -> str:
        return audio_wav.removeprefix(_FAKE_MP3).decode("utf-8")


# --- the driver ---


class MultilingualDriver(TreeDriver):
    """The live tree's planner and spoken-instruction path, plus the suite's measurements."""

    def __init__(
        self,
        env_file: Path | None,
        pace_s: float = PACE_S,
        offline: dict[str, list[str]] | None = None,
        backoff_s: tuple[float, ...] = BACKOFF_S,
    ) -> None:
        super().__init__("_plan", env_file, pace_s=pace_s, offline=offline, backoff_s=backoff_s)
        self._captured: tuple[Any, str | None, list[str]] = (None, None, [])

    def start(self) -> dict[str, Any]:
        meta = super().start()
        from nativeguide.domain import labels, phrases
        from nativeguide.sarvam.port import SarvamError, SarvamTimeout
        from nativeguide.services import language as language_service

        plan = self._service._plan
        if "deadline" not in inspect.signature(plan).parameters or not hasattr(
            self._service, "_spoken_instruction"
        ):
            raise ScorecardAbort("this tree has no deadline-aware _plan and _spoken_instruction")
        inner = self.paced._inner
        if self._offline is not None:
            inner = OfflineSarvam(self._offline, SarvamError)
            self._scripted = inner
        self.pacer = CallPacer(
            inner, error_type=SarvamError, timeout_type=SarvamTimeout, pace_s=self._pace_s
        )
        self.paced._inner = self.pacer
        self._labels, self._phrases, self._language_service = labels, phrases, language_service
        return meta

    def _language(self, code: str) -> Any:
        return self._models.Language(code)

    async def _ask(
        self, case: Any, screen: Any, language: Any, run: int
    ) -> tuple[Any, int | None, int | None]:
        self._captured = (None, None, [])
        self.pacer.begin_decision()
        self.pacer.phase = "product"
        decision, turn, deadline = await self._plan_once(case, screen, language, run)
        spoken = None
        if decision is not None:
            # As StepService._respond: what the person would hear, as text.
            spoken = await self._service._spoken_instruction(
                decision.instruction, language, deadline
            )
        self._captured = (decision, spoken, [element.label for element in screen.elements])
        return decision, turn.planner_attempts, None

    async def decide(self, case: Any, fixture: dict[str, Any], run: int) -> dict[str, Any]:
        record = await super().decide(case, fixture, run)
        decision, spoken, screen_labels = self._captured
        if record["error"] is not None:
            decision, spoken, screen_labels = None, None, []
        language = case.language
        instruction = None if decision is None else decision.instruction
        labels = self._labels.extract_labels(instruction) if instruction else []
        on_screen, heard = label_check(labels, screen_labels, spoken or "")
        if spoken is None:
            heard = None
        product_lid = list(self.pacer.decision_lid)
        translations = self.pacer.decision_translations
        spoken_lid = None
        if spoken is not None:
            self.pacer.phase = "measure"
            spoken_lid = _code(
                await measured(
                    self.pacer,
                    self.pacer.identify_language,
                    mask_known(spoken, labels),
                    backoff_s=self._backoff_s,
                )
            )
        if product_lid:
            raw_lid: str | None = product_lid[0]
        elif spoken is not None and translations == 0:
            raw_lid = spoken_lid  # nothing was repaired: what is heard is what it wrote
        else:
            raw_lid = None
        kind = "none" if decision is None else ("planner" if spoken is not None else "rejected")
        return record | {
            "base_case": case.id.split("-", 1)[0],
            "language": language,
            "spoken": kind,
            "labels": len(labels),
            "labels_on_screen": on_screen,
            "labels_heard": heard,
            "raw_lid": raw_lid,
            "raw_in_language": None if raw_lid is None else same_language(raw_lid, language),
            "spoken_lid": spoken_lid,
            "spoken_in_language": None
            if spoken_lid is None
            else same_language(spoken_lid, language),
            "repair_translations": translations,
            "product_lid": product_lid,
        }

    async def goal_check(self, goal: str, language: str, cases: tuple[str, ...]) -> dict[str, Any]:
        self.pacer.phase = "measure"
        lid = _code(
            await measured(
                self.pacer, self.pacer.identify_language, goal, backoff_s=self._backoff_s
            )
        )
        words = goal.split()
        return {
            "type": "goal",
            "language": language,
            "goal_cases": ",".join(cases),
            "lid": lid,
            "agrees": None if lid is None else same_language(lid, language),
            "words": len(words),
            "latin_words": sum(_is_latin_word(word) for word in words),
        }

    async def speech_round_trip(
        self, goal: str, language: str, cases: tuple[str, ...]
    ) -> dict[str, Any]:
        """Bulbul speech of `goal`, Saaras transcript, character error rate; audio in memory."""
        self.pacer.phase = "speech"
        lang = self._language(language)
        record: dict[str, Any] = {
            "type": "speech",
            "language": language,
            "goal_cases": ",".join(cases),
            "cer": None,
            "audio_s": None,
            "transcribed": False,
            "empty": None,
        }
        audio = await measured(self.pacer, self.pacer.speak, goal, lang, backoff_s=self._backoff_s)
        if audio is None:
            return record | {"error": "speak_failed"}
        duration = mp3_duration_s(audio)
        transcript = await measured(
            self.pacer, self.pacer.transcribe, audio, lang, [], backoff_s=self._backoff_s
        )
        del audio
        record["audio_s"] = None if duration is None else round(duration, 2)
        if transcript is None:
            return record | {"error": "transcribe_failed"}
        return record | {
            "cer": round(char_error_rate(goal, transcript), 4),
            "transcribed": True,
            "empty": not transcript.strip(),
        }

    async def phrase_checks(self, language: str) -> list[dict[str, Any]]:
        """Every PhraseKey through the product's phrase path, then `/text-lid`."""
        phrases, service = self._phrases, self._language_service
        lang = self._language(language)
        runtime = hasattr(service, "localised_phrase")  # trees before L-BE translated at run time
        if runtime:
            service.clear_phrase_cache()
        out = []
        for key in phrases.PhraseKey:
            self.pacer.phase = "phrases"
            if runtime:
                text = await measured(
                    self.pacer,
                    service.localised_phrase,
                    key,
                    lang,
                    self.pacer,
                    backoff_s=self._backoff_s,
                )
            else:  # L-BE: every language has its table
                text = phrases.phrase(key, lang)
            record: dict[str, Any] = {"type": "phrase", "language": language, "key": key.value}
            if text is None:
                out.append(record | {"error": "gave_up"})
                continue
            english = phrases.ENGLISH[key]
            if phrases.phrase(key, lang) is not None:
                source = "fixed"
            elif text == english:
                source = "english_fallback"
            else:
                source = "translated"
            placeholder = None
            if "{transcript}" in english:
                placeholder = "{transcript}" in text
            self.pacer.phase = "measure"
            lid = _code(
                await measured(
                    self.pacer,
                    self.pacer.identify_language,
                    text.replace("{transcript}", " "),
                    backoff_s=self._backoff_s,
                )
            )
            out.append(
                record
                | {
                    "source": source,
                    "lid": lid,
                    "agrees": None if lid is None else same_language(lid, language),
                    "placeholder_kept": placeholder,
                }
            )
        return out

    async def translate_goal(self, goal: str, language: str) -> str | None:
        self.pacer.phase = "goals"
        result: str | None = await measured(
            self.pacer,
            self.pacer.translate,
            goal,
            self._language(language),
            backoff_s=self._backoff_s,
        )
        return result


# --- the run ---


def running_cost(records: list[dict[str, Any]], usage: dict[str, float]) -> float:
    """Rupees so far: planner tokens (reasoning billed on top, the upper bound) and the rest."""
    tokens = Counter[str]()
    for record in records:
        if record.get("type") == "decision":
            tokens.update(record["tokens"])
    _, upper = estimate_cost(
        {key: tokens[key] for key in ("prompt", "completion", "reasoning", "cached")}
    )
    return upper + sum(estimate_text_cost(usage).values())


async def run_suite(
    driver: MultilingualDriver,
    languages: list[str],
    goals: dict[str, dict[str, str]],
    runs: int,
    sink: Callable[[dict[str, Any]], None],
    records: list[dict[str, Any]],
    max_cost: float,
    case_ids: list[str] | None = None,
    planner_only: bool = False,
) -> str | None:
    """All three parts, one language at a time; the reason it stopped early, or None.

    `case_ids` keeps only those planner cases; `planner_only` skips the goal check, the speech
    round trip and the phrases.
    """
    groups = goal_groups()
    cases = multilingual_cases(goals, languages)
    if case_ids is not None:
        cases = [case for case in cases if case.id in case_ids]
    fixtures = {case.fixture: load_fixture(case.fixture) for case in cases}

    def over_budget() -> bool:
        return running_cost(records, driver.pacer.usage) >= max_cost

    for language in languages:
        language_goals = {
            english: english if language == ENGLISH else goals[english][language]
            for english in groups
        }
        if not planner_only:
            for english, ids in groups.items():
                sink(await driver.goal_check(language_goals[english], language, ids))
        for case in (c for c in cases if c.language == language):
            for run in range(1, runs + 1):
                if over_budget():
                    return f"cost cap of Rs {max_cost:g} reached before {case.id} run {run}"
                record = await driver.decide(case, fixtures[case.fixture], run)
                sink(record)
                print(
                    f"{case.id} run {run}/{runs}: {record['status']} {record['element_id']} "
                    f"heard {record['spoken_lid']} ({record['model_s']:.1f} s model)",
                    file=sys.stderr,
                    flush=True,
                )
        if planner_only:
            continue
        if over_budget():
            return f"cost cap of Rs {max_cost:g} reached before the speech of {language}"
        for english, ids in groups.items():
            sink(await driver.speech_round_trip(language_goals[english], language, ids))
        for record in await driver.phrase_checks(language):
            sink(record)
        print(f"{language}: speech and phrases done", file=sys.stderr, flush=True)
    return None


# --- summary ---


@dataclass
class LanguageSummary:
    total: dict[Score, int]
    n: int
    errors: int
    wrong_ci: tuple[float, float]
    per_case: dict[str, dict[Score, int]]
    picks: dict[str, Counter[str]]
    raw_in_language: tuple[int, int]
    spoken_in_language: tuple[int, int]
    labels_on_screen: tuple[int, int]
    labels_heard: tuple[int, int]
    rejected: int
    repaired: int
    events: dict[str, int]
    goals_agree: tuple[int, int]
    goal_latin_words: tuple[int, int]
    cer: list[float]
    speech_failed: int
    audio_s: float
    phrases_agree: tuple[int, int]
    phrases_disagreeing: list[str]
    placeholder_lost: list[str]
    phrase_sources: dict[str, int]
    phrase_errors: int


@dataclass
class MultiSummary:
    languages: dict[str, LanguageSummary]
    total: dict[Score, int]
    n: int
    wrong_ci: tuple[float, float]
    cases: int
    cases_with_wrong: int
    case_wrong_ci: tuple[float, float]
    tokens: dict[str, int]
    calls: dict[str, int]
    model_s: list[float] = field(default_factory=list)
    finish_reasons: dict[str, int] = field(default_factory=dict)


def _empty() -> dict[Score, int]:
    return {"wrong": 0, "correct": 0, "not_sure": 0}


def _ratio(values: list[bool | None]) -> tuple[int, int]:
    known = [v for v in values if v is not None]
    return sum(known), len(known)


def _ci(k: int, n: int) -> tuple[float, float]:
    return clopper_pearson(k, n) if n else (float("nan"), float("nan"))


def summarise(records: list[dict[str, Any]]) -> MultiSummary:
    order = list(dict.fromkeys(r["language"] for r in records if "language" in r))
    languages = {}
    total = _empty()
    case_wrong: dict[str, bool] = {}
    tokens: Counter[str] = Counter()
    calls: Counter[str] = Counter()
    finish: Counter[str] = Counter()
    model_s = []
    for language in order:
        mine = [r for r in records if r.get("language") == language]
        decisions = [r for r in mine if r["type"] == "decision"]
        scored = [r for r in decisions if not r.get("error")]
        lang_total = _empty()
        per_case: dict[str, dict[Score, int]] = {}
        picks: dict[str, Counter[str]] = {}
        events: Counter[str] = Counter()
        for record in decisions:
            tokens.update(record["tokens"])
            calls.update({k: v for k, v in record["calls"].items() if isinstance(v, int)})
            finish.update(record["finish_reasons"])
            events.update({k: v for k, v in record["events"].items() if k in _EVENTS_SHOWN})
        for record in scored:
            base = case_by_id(record["base_case"])
            result = score(Outcome(record["status"], record["action"], record["element_id"]), base)
            lang_total[result] += 1
            total[result] += 1
            per_case.setdefault(base.id, _empty())[result] += 1
            picks.setdefault(base.id, Counter())[_pick(record, base, result)] += 1
            case_wrong[record["case"]] = case_wrong.get(record["case"], False) or result == "wrong"
            model_s.append(record["model_s"])
        speech = [r for r in mine if r["type"] == "speech"]
        phrases = [r for r in mine if r["type"] == "phrase"]
        goals = [r for r in mine if r["type"] == "goal"]
        n = len(scored)
        languages[language] = LanguageSummary(
            total=lang_total,
            n=n,
            errors=len(decisions) - n,
            wrong_ci=_ci(lang_total["wrong"], n),
            per_case=per_case,
            picks=picks,
            raw_in_language=_ratio([r["raw_in_language"] for r in scored]),
            spoken_in_language=_ratio([r["spoken_in_language"] for r in scored]),
            labels_on_screen=_ratio([r["labels_on_screen"] for r in scored]),
            labels_heard=_ratio([r["labels_heard"] for r in scored]),
            rejected=sum(r["spoken"] == "rejected" for r in scored),
            repaired=sum(r["repair_translations"] > 0 for r in scored),
            events=dict(sorted(events.items())),
            goals_agree=_ratio([r["agrees"] for r in goals]),
            goal_latin_words=(
                sum(r.get("latin_words", 0) for r in goals),
                sum(r.get("words", 0) for r in goals),
            ),
            cer=[r["cer"] for r in speech if r["cer"] is not None],
            speech_failed=sum(r["cer"] is None for r in speech),
            audio_s=sum(r["audio_s"] or 0.0 for r in speech),
            phrases_agree=_ratio([r.get("agrees") for r in phrases]),
            phrases_disagreeing=[
                f"{r['key']} ({r['lid']})" for r in phrases if r.get("agrees") is False
            ],
            placeholder_lost=[r["key"] for r in phrases if r.get("placeholder_kept") is False],
            phrase_sources=dict(Counter(r["source"] for r in phrases if "source" in r)),
            phrase_errors=sum("error" in r for r in phrases),
        )
    n = sum(total.values())
    with_wrong = sum(case_wrong.values())
    return MultiSummary(
        languages=languages,
        total=total,
        n=n,
        wrong_ci=_ci(total["wrong"], n),
        cases=len(case_wrong),
        cases_with_wrong=with_wrong,
        case_wrong_ci=_ci(with_wrong, len(case_wrong)),
        tokens={key: tokens[key] for key in ("prompt", "completion", "reasoning", "cached")},
        calls=dict(calls),
        model_s=model_s,
        finish_reasons=dict(sorted(finish.items())),
    )


# --- result ---


def _runs(run_info: dict[str, Any]) -> str:
    runs = run_info.get("runs", "?")
    return f"{runs} run" if runs == 1 else f"{runs} runs"


def _frac(pair: tuple[int, int]) -> str:
    return f"{pair[0]}/{pair[1]}" if pair[1] else "–"


def _median(values: list[float]) -> str:
    return f"{statistics.median(values):.3f}" if values else "–"


def render(
    summary: MultiSummary,
    records: list[dict[str, Any]],
    meta: dict[str, Any],
    run_info: dict[str, Any],
) -> str:
    """The dated markdown result of one multilingual run."""
    settings = meta.get("settings") or {}
    usage = run_info.get("usage") or {}
    decisions = sum(1 for r in records if r.get("type") == "decision")
    start, after = run_info.get("tree_sha256"), run_info.get("tree_sha256_after")
    lines = [
        f"# Multilingual scorecard: {run_info.get('label', '?')}",
        "",
        f"> Note: {SYNTHETIC_NOTICE}. The goals are machine translations, and the speech is "
        "Sarvam's own synthetic voice. Nothing here measures how well native speakers are "
        "understood or served.",
        "",
        f"- Run: {_when(run_info.get('started'))} to {_when(run_info.get('finished'))}.",
        f"- Planner tree `{run_info.get('src')}`: `StepService.{meta.get('entry', '_plan')}`, "
        "then `StepService._spoken_instruction` (what the person would hear, as text).",
        f"- Fingerprints (sha256, first 16 hex digits): tree at the start `{_short(start)}`; "
        "case definitions, scoring rules and screens "
        f"`{_short(run_info.get('definitions_sha256'))}`; translated goals "
        f"`{_short(run_info.get('goals_sha256'))}` "
        f"(`{run_info.get('goals_file', '?')}`).",
    ]
    if after and not str(start or "").startswith(str(after)):
        lines.append(
            f"- The tree's source changed during the run (fingerprint at the end "
            f"`{_short(after)}`): another stream edited it while the run was going. The "
            "process imported the tree once at the start."
        )
    lines += [
        (
            "- Model: none (offline run with canned replies and a fake Sarvam; wiring check only)."
            if run_info.get("offline")
            else "- Model: live Sarvam through the tree's own `create_app` wiring and client."
        )
        + " Planner settings: "
        + (", ".join(f"`{k}={v}`" for k, v in settings.items()) or "none reported")
        + ".",
        f"- Goals: {run_info.get('goals_source') or 'see the goals file'}.",
        f"- Languages: {', '.join(summary.languages)}; cases {', '.join(BASE_CASE_IDS)} in "
        f"each, {_runs(run_info)}: {decisions} planner decisions.",
    ]
    if run_info.get("overrides"):
        lines.append(
            "- Settings overrides for this run (environment, read by the tree's own settings "
            "loader; the planner settings above show what it used): "
            + ", ".join(f"`{k}={v}`" for k, v in run_info["overrides"].items())
            + "."
        )
    if run_info.get("cases"):
        only = "; planner only (no goal check, speech or phrases)"
        lines.append(
            f"- Only these cases: {', '.join(run_info['cases'])}"
            + (only if run_info.get("planner_only") else "")
            + "."
        )
    if run_info.get("stopped"):
        lines.append(f"- **Stopped early:** {run_info['stopped']}.")
    lines += [
        "",
        "## Per language",
        "",
        "| Language | Wrong | Correct | Not sure | Thinker wrote it in the language "
        "| Heard in the language | Labels exactly on screen | Labels heard exactly "
        "| Goal ID agrees | Goal words in Latin script | Speech CER, median "
        "| Phrases ID agrees |",
        "|---|---|---|---|---|---|---|---|---|---|---|---|",
    ]
    for language, part in summary.languages.items():
        t = part.total
        lines.append(
            f"| {language} | {t['wrong']} | {t['correct']} | {t['not_sure']} "
            f"| {_frac(part.raw_in_language)} | {_frac(part.spoken_in_language)} "
            f"| {_frac(part.labels_on_screen)} | {_frac(part.labels_heard)} "
            f"| {_frac(part.goals_agree)} | {_frac(part.goal_latin_words)} "
            f"| {_median(part.cer)} | {_frac(part.phrases_agree)} |"
        )
    t, n = summary.total, summary.n
    lines += ["", "## (a) Planner cases", ""]
    if n:
        lines += [
            f"- All languages: wrong {t['wrong']}/{n} = {_pct(t['wrong'] / n)} (95% "
            f"Clopper–Pearson interval {_pct(summary.wrong_ci[0])} to "
            f"{_pct(summary.wrong_ci[1])}); correct {t['correct']}, not sure {t['not_sure']}.",
            f"- By case: {summary.cases_with_wrong} of {summary.cases} language cases had a "
            f"wrong decision (95% CI {_pct(summary.case_wrong_ci[0])} to "
            f"{_pct(summary.case_wrong_ci[1])}). The repeats of a case are not independent, and "
            "neither are the languages: all of them use the same four screens and answers.",
        ]
    if summary.model_s:
        ordered = sorted(summary.model_s)
        p90 = ordered[max(math.ceil(0.9 * len(ordered)) - 1, 0)]
        lines.append(
            f"- Model time per decision (planner calls only): median "
            f"{statistics.median(ordered):.2f} s, p90 {p90:.2f} s (nearest rank)."
        )
    finish = ", ".join(f"{k} {v}" for k, v in summary.finish_reasons.items()) or "none"
    lines.append(
        f"- Planner finish reasons: {finish}. A `length` reply used up `max_tokens` while "
        "reasoning and came back without an answer (`planner_call_failed`); with too little "
        "time left for a retry (`planner_retry_skipped`) the decision is no step (not sure)."
    )
    lines += [
        "",
        "| Language | Case | Wrong | Correct | Not sure | What it said |",
        "|---|---|---|---|---|---|",
    ]
    for language, part in summary.languages.items():
        for case_id, counts in part.per_case.items():
            said = "; ".join(f"{p} x{c}" for p, c in part.picks[case_id].most_common())
            lines.append(
                f"| {language} | {case_id} | {counts['wrong']} | {counts['correct']} "
                f"| {counts['not_sure']} | {said} |"
            )
    lines += [
        "",
        "Language path per language: decisions repaired by translation; instructions rejected "
        'by the final guards (the person hears the fixed "not sure" line); the tree\'s own '
        "events.",
        "",
        "| Language | Repaired | Rejected | Events |",
        "|---|---|---|---|",
    ]
    for language, part in summary.languages.items():
        events = ", ".join(f"{k} {v}" for k, v in part.events.items()) or "none"
        lines.append(f"| {language} | {part.repaired} | {part.rejected} | {events} |")
    lines += [
        "",
        "## (b) Speech round trip",
        "",
        "| Language | CER per goal (C2/C3, C7, C9) | Median | Audio, s | Failed |",
        "|---|---|---|---|---|",
    ]
    for language, part in summary.languages.items():
        per_goal = ", ".join(f"{v:.3f}" for v in part.cer) or "–"
        lines.append(
            f"| {language} | {per_goal} | {_median(part.cer)} | {part.audio_s:.1f} "
            f"| {part.speech_failed} |"
        )
    lines += [
        "",
        "## (c) Fixed phrases",
        "",
        "| Language | Source | ID agrees | Disagreeing (detected) | `i_heard` placeholder lost "
        "| Errors |",
        "|---|---|---|---|---|---|",
    ]
    for language, part in summary.languages.items():
        sources = ", ".join(f"{k} {v}" for k, v in sorted(part.phrase_sources.items()))
        lines.append(
            f"| {language} | {sources or '–'} | {_frac(part.phrases_agree)} "
            f"| {', '.join(part.phrases_disagreeing) or 'none'} "
            f"| {'yes' if part.placeholder_lost else 'no'} | {part.phrase_errors} |"
        )
    lines += ["", *_cost_lines(summary, usage, run_info)]
    lines += ["", "## Definitions and limits", "", *_limit_lines(run_info)]
    return "\n".join(lines) + "\n"


def _cost_lines(
    summary: MultiSummary, usage: dict[str, float], run_info: dict[str, Any]
) -> list[str]:
    cost, upper = estimate_cost(summary.tokens)
    text_cost = estimate_text_cost(usage)
    phases = sorted({key.split(".", 1)[0] for key in usage if "." in key})
    lines = [
        "## Calls and estimated cost",
        "",
        f"- Planner tokens: prompt {summary.tokens['prompt']:,} (cached "
        f"{summary.tokens['cached']:,}), completion {summary.tokens['completion']:,}, reasoning "
        f"{summary.tokens['reasoning']:,}: Rs {cost:.4f} (Rs {upper:.4f} if reasoning is billed "
        "on top of completion).",
        f"- Planner calls answered {summary.calls.get('calls', 0)}, cut by the tree's timeout "
        f"{summary.calls.get('cut', 0)}, refusals {summary.calls.get('refusals', 0)}.",
        "",
        "| Service | " + " | ".join(phases) + " | Estimated Rs |",
        "|---|" + "---|" * len(phases) + "---|",
    ]
    for service, unit in (
        ("translate", "chars"),
        ("identify_language", "chars"),
        ("speak", "chars"),
        ("transcribe", "s"),
    ):
        cells = [
            f"{usage.get(f'{phase}.{service}_calls', 0):g} calls, "
            f"{usage.get(f'{phase}.{service}_{unit}', 0):g} {unit}"
            for phase in phases
        ]
        lines.append(f"| {service} | " + " | ".join(cells) + f" | {text_cost[service]:.4f} |")
    total = upper + sum(text_cost.values())
    lines += [
        "",
        f"- Total estimate: Rs {total:.2f} (planner upper bound plus the services), against a "
        f"cap of Rs {run_info.get('max_cost', MAX_COST_RS):g}. Refusals "
        f"{usage.get('refusals', 0):g}, network failures {usage.get('network_errors', 0):g}, "
        f"other errors {usage.get('errors', 0):g}, calls cut {usage.get('cut', 0):g}, "
        f"measurements given up {usage.get('gave_up', 0):g}.",
        "- Goal translation was a separate step: "
        f"{run_info.get('goals_cost') or 'see the goals file'}.",
        f"- Prices: `sarvam-105b` Rs {PRICES['sarvam-105b'].input:g}/M input, "
        f"Rs {PRICES['sarvam-105b'].cached_input:g}/M cached, "
        f"Rs {PRICES['sarvam-105b'].output:g}/M output ({PRICE_NOTE}); translate "
        f"Rs {TEXT_PRICES['translate']:g}, language ID "
        f"Rs {TEXT_PRICES['identify_language']:g} and Bulbul v4 Flash "
        f"Rs {TEXT_PRICES['speak']:g} per 1,000 characters; Saaras "
        f"Rs {TEXT_PRICES['transcribe_per_min']:g} per minute, billed per second (seconds here "
        f"are rounded up per call from the MP3 size). Source {PRICE_SOURCE}, read {PRICE_READ}.",
        "- Calls cut by a timeout report no usage, so they are not costed; they may be billed.",
    ]
    if run_info.get("offline"):
        lines.append("- Offline run: no call was made, so nothing was billed.")
    return lines


def _limit_lines(run_info: dict[str, Any]) -> list[str]:
    return [
        f"- {SYNTHETIC_NOTICE[0].upper()}{SYNTHETIC_NOTICE[1:]}. Mayura translated the goals of "
        "C2/C3, C7 and C9. It is the same model the product uses to repair the language, so "
        "the planner sees machine translations, not what people say. No claim is made about "
        "translation quality or fluency. In the product's modern-colloquial mode, Mayura may "
        'keep English words in Latin script; the "Goal words in Latin script" column counts '
        "them.",
        "- Scored: the planner decision (status, action, element), as in the 44-decision "
        "scorecard. The accepted answers are those of the English base cases on the same English "
        "Settings captures, so they are development data.",
        "- Thinker wrote it in the language: the product's own first `/text-lid` result on the "
        "masked planner instruction (inside `ensure_language`). Where no repair ran, it is the "
        "measured result on the final text. English is never checked by the product.",
        "- Heard in the language: Sarvam `/text-lid` on the final text from "
        "`_spoken_instruction` (repair, final guards, markers removed), with the quoted screen "
        "labels masked. Language ID is a model too: it shows which language was detected, not "
        "whether the sentence is right or natural.",
        "- Labels exactly on screen: every ⟦label⟧ in the planner instruction is exactly the "
        "label of an element on the screen. Labels heard exactly: each such label appears word "
        "for word in the final text.",
        "- Speech CER: Bulbul (`bulbul:v4-flash`, the product's voice for the language) speaks "
        "the goal, and Saaras (`saaras:v4`, codemix mode, the product's `transcribe`) "
        "transcribes it. CER is edits per reference code point after NFC, casefolding and "
        "removal of punctuation and format characters. Both ends are Sarvam models, so this "
        "measures how well they agree, not how well real voices are recognised. Codemix mode "
        "may write English loanwords in Latin script, which counts as errors. Audio stayed in "
        "memory and was never written to disk.",
        "- Phrases: `localised_phrase` with its cache cleared. Kannada, Hindi and English "
        "use the fixed tables; the other languages are translated by Mayura at run time. "
        'Language ID on very short lines ("Well done.", "One moment.") is less reliable. '
        "`i_heard` is a template: its placeholder is removed before language ID, and the "
        "check records whether the translation kept the placeholder.",
        f"- Small numbers: 4 cases x {_runs(run_info)} per language. One "
        "emulator's English Settings screens; no real users or voices.",
    ]


def print_summary(summary: MultiSummary) -> None:
    """Per-language headline numbers: codes and counts only (ASCII, for any console)."""

    def _frac(pair: tuple[int, int]) -> str:
        return f"{pair[0]}/{pair[1]}" if pair[1] else "n/a"

    def _median(values: list[float]) -> str:
        return f"{statistics.median(values):.3f}" if values else "n/a"

    for language, part in summary.languages.items():
        t = part.total
        print(
            f"{language}: wrong {t['wrong']}/{part.n}, correct {t['correct']}, not sure "
            f"{t['not_sure']}; wrote in language {_frac(part.raw_in_language)}, heard in "
            f"language {_frac(part.spoken_in_language)}; labels on screen "
            f"{_frac(part.labels_on_screen)}, heard {_frac(part.labels_heard)}; goal ID "
            f"{_frac(part.goals_agree)}; CER median {_median(part.cer)}; phrases "
            f"{_frac(part.phrases_agree)}"
        )
    t = summary.total
    print(
        f"TOTAL: wrong {t['wrong']}/{summary.n}, correct {t['correct']}, not sure "
        f"{t['not_sure']}; cases with a wrong decision {summary.cases_with_wrong}/{summary.cases}"
    )


# --- CLI ---


OVERRIDABLE = frozenset(
    {
        "planner_max_tokens",
        "planner_reasoning_effort",
        "planner_call_timeout_s",
        "planner_temperature",
        "planner_min_attempt_s",
        "planner_speech_reserve_s",
    }
)
"""Settings a run may override (through the environment); never keys or tokens."""


def _overrides(parser: argparse.ArgumentParser, items: list[str]) -> dict[str, str]:
    overrides = {}
    for item in items:
        key, _, value = item.partition("=")
        key = key.strip().lower()
        if key not in OVERRIDABLE or not value.strip():
            parser.error(f"--override takes one of the planner settings: {sorted(OVERRIDABLE)}")
        overrides[key] = value.strip()
    return overrides


def _sha256_file(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def _load_goals(path: Path) -> dict[str, Any]:
    data: dict[str, Any] = json.loads(path.read_text(encoding="utf-8"))
    return data


async def _run(
    driver: MultilingualDriver,
    languages: list[str],
    goals: dict[str, dict[str, str]],
    runs: int,
    records: list[dict[str, Any]],
    sink: Callable[[dict[str, Any]], None],
    max_cost: float,
    case_ids: list[str] | None = None,
    planner_only: bool = False,
) -> str | None:
    try:
        meta = driver.start()
        sink({"type": "meta", "started": time.time(), "languages": languages, "runs": runs} | meta)
        return await run_suite(
            driver, languages, goals, runs, sink, records, max_cost, case_ids, planner_only
        )
    finally:
        await driver.close()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="python -m scorecard.multilingual")
    parser.add_argument("--languages", default=",".join(LANGUAGES))
    parser.add_argument("--runs", type=int, default=2)
    parser.add_argument("--label", default="multilingual")
    parser.add_argument("--goals", type=Path, default=GOALS_FILE)
    parser.add_argument("--out-dir", type=Path, default=OUT_DIR)
    parser.add_argument("--pace", type=float, default=PACE_S)
    parser.add_argument("--backoff", default=",".join(f"{v:g}" for v in BACKOFF_S))
    parser.add_argument("--max-cost", type=float, default=MAX_COST_RS)
    parser.add_argument("--offline", type=Path, default=None, help="canned replies (no API)")
    parser.add_argument("--translate-goals", action="store_true", help="make the goals file")
    parser.add_argument("--rerender", type=Path, default=None, help="records (.jsonl) to render")
    parser.add_argument("--cases", default=None, help="only these cases, e.g. C3-ta,C9-en")
    parser.add_argument("--planner-only", action="store_true", help="no speech or phrases")
    parser.add_argument(
        "--override",
        action="append",
        default=[],
        help="a planner setting for this run, e.g. planner_max_tokens=6144 (repeatable)",
    )
    args = parser.parse_args(argv)
    if args.rerender is not None:
        return rerender(args.rerender)
    overrides = _overrides(parser, args.override)
    backoff = tuple(float(v) for v in args.backoff.split(",") if v.strip())
    offline = json.loads(args.offline.read_text(encoding="utf-8")) if args.offline else None
    if args.translate_goals:
        return translate_goals(args.goals, args.pace, backoff, offline)

    languages = [code.strip() for code in args.languages.split(",") if code.strip()]
    case_ids = None
    if args.cases:
        case_ids = [case_id.strip() for case_id in args.cases.split(",") if case_id.strip()]
        known = {f"{base}-{lang[:2]}": lang for base in BASE_CASE_IDS for lang in LANGUAGES}
        bad = [case_id for case_id in case_ids if case_id not in known]
        if bad:
            parser.error(f"unknown cases: {', '.join(bad)}")
        chosen = {known[case_id] for case_id in case_ids}
        languages = [lang for lang in LANGUAGES if lang in chosen]
    unknown = sorted(set(languages) - set(LANGUAGES))
    if unknown:
        parser.error(f"unknown languages: {', '.join(unknown)}")
    goals_data = _load_goals(args.goals)
    started = time.time()
    stem = f"{datetime.fromtimestamp(started, IST):%Y-%m-%d}-{args.label}"
    existing = [path for path in result_paths(args.out_dir, stem) if path.exists()]
    if existing:
        print(
            f"multilingual: {existing[0].name} exists; results are never overwritten. "
            "Choose another --label.",
            file=sys.stderr,
        )
        return 1
    sha_before = tree_sha256(LIVE_SRC)
    for key, value in overrides.items():
        # Read by the tree's own settings loader, before its env file.
        os.environ[key.upper()] = value
    import_tree(LIVE_SRC)
    driver = MultilingualDriver(
        env_file=None if offline is not None else ENV_FILE,
        pace_s=args.pace,
        offline=offline,
        backoff_s=backoff,
    )
    records: list[dict[str, Any]] = []
    partial = Path(tempfile.gettempdir()) / f"scorecard-{stem}.partial.jsonl"
    with partial.open("w", encoding="utf-8") as stream:

        def sink(record: dict[str, Any]) -> None:
            records.append(record)
            stream.write(json.dumps(record) + "\n")
            stream.flush()

        try:
            stopped = asyncio.run(
                _run(
                    driver,
                    languages,
                    goals_data["goals"],
                    args.runs,
                    records,
                    sink,
                    args.max_cost,
                    case_ids,
                    args.planner_only,
                )
            )
        except ScorecardAbort as abort:
            print(
                f"multilingual: run stopped ({abort}); no result written; records so far in "
                f"{redact_path(partial)}",
                file=sys.stderr,
            )
            return 1
        sink({"type": "end", "finished": time.time()})
    meta = next(r for r in records if r.get("type") == "meta")
    usage = dict(driver.pacer.usage)
    run_info = {
        "label": args.label,
        "src": redact_path(LIVE_SRC),
        "tree_sha256": sha_before,
        "tree_sha256_after": tree_sha256(LIVE_SRC),
        "definitions_sha256": definitions_sha256(),
        "goals_sha256": _sha256_file(args.goals),
        "goals_file": redact_path(args.goals),
        "goals_source": goals_data.get("source"),
        "goals_cost": goals_data.get("cost"),
        "runs": args.runs,
        "pace_s": args.pace,
        "started": meta["started"],
        "finished": records[-1]["finished"],
        "offline": offline is not None,
        "max_cost": args.max_cost,
        "stopped": stopped,
        "usage": usage,
        "overrides": overrides,
        "cases": case_ids,
        "planner_only": args.planner_only,
    }
    records.append({"type": "run"} | run_info)
    summary = summarise(records)
    try:
        markdown, raw = write_result(
            args.out_dir, stem, render(summary, records, meta, run_info), records
        )
    except FileExistsError as exists:
        print(f"multilingual: {exists}; records kept in {redact_path(partial)}", file=sys.stderr)
        return 1
    partial.unlink()
    print_summary(summary)
    print(f"wrote {redact_path(markdown)} and {raw.name}")
    return 0


def rerender(raw: Path) -> int:
    """Render `<stem>.md` again from `<stem>.jsonl`; the records are never rewritten."""
    records = [
        json.loads(line) for line in raw.read_text(encoding="utf-8").splitlines() if line.strip()
    ]
    meta = next((r for r in records if r.get("type") == "meta"), None)
    run = next((r for r in records if r.get("type") == "run"), None)
    if meta is None or run is None:
        print(f"multilingual: {raw.name} has no meta or run record", file=sys.stderr)
        return 1
    summary = summarise(records)
    run_info = {key: value for key, value in run.items() if key != "type"}
    raw.with_suffix(".md").write_text(render(summary, records, meta, run_info), encoding="utf-8")
    print_summary(summary)
    return 0


def translate_goals(
    path: Path,
    pace_s: float,
    backoff: tuple[float, ...],
    offline: dict[str, list[str]] | None,
) -> int:
    """Translate the base goals into the ten other languages once; never overwrites."""
    if path.exists():
        print(f"multilingual: {redact_path(path)} exists; it is never overwritten", file=sys.stderr)
        return 1
    import_tree(LIVE_SRC)
    driver = MultilingualDriver(
        env_file=None if offline is not None else ENV_FILE,
        pace_s=pace_s,
        offline=offline,
        backoff_s=backoff,
    )

    async def go() -> dict[str, dict[str, str]]:
        try:
            driver.start()
            out: dict[str, dict[str, str]] = {}
            for english in goal_groups():
                out[english] = {}
                for language in LANGUAGES:
                    if language == ENGLISH:
                        continue
                    translated = await driver.translate_goal(english, language)
                    if translated is None:
                        raise ScorecardAbort(f"translation into {language} failed")
                    out[english][language] = translated
            return out
        finally:
            await driver.close()

    try:
        goals = asyncio.run(go())
    except ScorecardAbort as abort:
        print(f"multilingual: {abort}; no goals file written", file=sys.stderr)
        return 1
    usage = driver.pacer.usage
    chars = int(usage.get("goals.translate_chars", 0))
    cost = estimate_text_cost(dict(usage))["translate"]
    made = datetime.now(IST).strftime("%d %b %Y %H:%M IST")
    data = {
        "synthetic": True,
        "review": "native-speaker review pending",
        "source": (
            f"machine translations of the English goals of {', '.join(BASE_CASE_IDS)} into the "
            f"ten other product languages by the backend's own `SarvamHttp.translate` (mayura:v1, "
            f"modern-colloquial, source language auto), made {made}"
            + (" (offline fake, not real translations)" if offline is not None else "")
        ),
        "cost": f"{chars} characters translated, est. Rs {cost:.4f}"
        + (" (offline: nothing billed)" if offline is not None else ""),
        "goals": goals,
    }
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(
        f"wrote {redact_path(path)}: {sum(len(v) for v in goals.values())} goals, {chars} "
        f"characters, est. Rs {cost:.4f}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
