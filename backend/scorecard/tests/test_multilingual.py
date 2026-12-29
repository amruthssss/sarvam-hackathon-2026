# ruff: noqa: S101
"""Multilingual suite (H3): pure helpers, the paced port, the summary and an offline run."""

import asyncio
import json
import subprocess
import sys
from pathlib import Path

import pytest

from scorecard.multilingual import (
    BASE_CASE_IDS,
    LANGUAGES,
    SYNTHETIC_NOTICE,
    TEXT_PRICES,
    CallPacer,
    char_error_rate,
    estimate_text_cost,
    goal_groups,
    label_check,
    levenshtein,
    mask_known,
    measured,
    mp3_duration_s,
    multilingual_cases,
    normalise_for_cer,
    render,
    same_language,
    summarise,
)
from scorecard.worker import ScorecardAbort, Throttled

BACKEND = Path(__file__).resolve().parents[2]
UNTESTED = ("bn-IN", "gu-IN", "ml-IN", "mr-IN", "od-IN", "pa-IN", "ta-IN", "te-IN")


# --- languages, goals and cases ---


def test_languages_are_the_products_eleven() -> None:
    done = subprocess.run(  # noqa: S603 - our own interpreter
        [
            sys.executable,
            "-c",
            "from nativeguide.domain.models import Language; print(','.join(Language))",
        ],
        cwd=BACKEND,
        capture_output=True,
        text=True,
        check=True,
    )
    assert sorted(LANGUAGES) == sorted(done.stdout.strip().split(","))
    assert len(LANGUAGES) == 11


def test_base_cases_are_the_display_and_sound_cases() -> None:
    assert BASE_CASE_IDS == ("C2", "C3", "C7", "C9")


def goals_for(*languages: str) -> dict[str, dict[str, str]]:
    english = {"Make the text bigger", "Turn on dark theme", "Change the ringtone"}
    return {goal: {lang: f"{lang} {goal}" for lang in languages} for goal in english}


def test_multilingual_cases_carry_the_base_answers_and_translated_goals() -> None:
    goals = goals_for("ta-IN", "hi-IN")
    cases = multilingual_cases(goals, ["en-IN", "ta-IN", "hi-IN"])
    assert [c.id for c in cases[:4]] == ["C2-en", "C3-en", "C7-en", "C9-en"]
    by_id = {c.id: c for c in cases}
    assert len(cases) == 12
    assert by_id["C2-en"].goal == "Make the text bigger"  # English keeps the original goal
    assert by_id["C7-ta"].goal == "ta-IN Turn on dark theme"
    assert by_id["C7-ta"].language == "ta-IN"
    assert by_id["C7-ta"].accepted_ids == {"e12", "e13"}
    assert by_id["C9-hi"].fixture == "sound"
    assert by_id["C9-hi"].accepted_ids == {"e15"}


def test_a_missing_translation_is_an_error_never_a_silent_english_goal() -> None:
    with pytest.raises(KeyError):
        multilingual_cases(goals_for("ta-IN"), ["te-IN"])


def test_goal_groups_name_the_cases_sharing_a_goal() -> None:
    groups = goal_groups()
    assert groups == {
        "Make the text bigger": ("C2", "C3"),
        "Turn on dark theme": ("C7",),
        "Change the ringtone": ("C9",),
    }


# --- character error rate ---


def test_levenshtein_counts_edits() -> None:
    assert levenshtein("", "") == 0
    assert levenshtein("abc", "abc") == 0
    assert levenshtein("abc", "abd") == 1
    assert levenshtein("abc", "") == 3
    assert levenshtein("kitten", "sitting") == 3


def test_normalise_for_cer_drops_case_punctuation_joiners_and_extra_space() -> None:
    assert normalise_for_cer("  Make the TEXT, bigger! ") == "make the text bigger"
    assert normalise_for_cer("ಅಕ್ಷರ\u200c ದೊಡ್ಡದು।") == "ಅಕ್ಷರ ದೊಡ್ಡದು"
    # NFC: a decomposed and a composed form compare equal.
    assert normalise_for_cer("e\u0301") == normalise_for_cer("\u00e9")


def test_char_error_rate_is_edits_over_reference_length() -> None:
    assert char_error_rate("abcd", "abcd") == 0.0
    assert char_error_rate("abcd", "abed") == 0.25
    assert char_error_rate("Make the text bigger.", "make the text bigger") == 0.0
    assert char_error_rate("ab", "abcd") == 1.0  # insertions count too
    with pytest.raises(ValueError, match="empty"):
        char_error_rate(" .", "anything")


def test_same_language_accepts_odias_two_codes() -> None:
    assert same_language("or-IN", "od-IN")
    assert same_language("OD-in", "od-IN")
    assert same_language("ta-IN", "ta-IN")
    assert not same_language("en-IN", "ta-IN")
    assert not same_language(None, "ta-IN")


def mp3_frame_header() -> bytes:
    # MPEG-2 Layer III, no CRC, 128 kbps, 22050 Hz: what Bulbul returned on 29 Dec.
    return b"\xff\xf3\xc0\x00"


def test_mp3_duration_from_size_and_header_bitrate() -> None:
    audio = mp3_frame_header() + bytes(16_000 - 4)
    assert mp3_duration_s(audio) == pytest.approx(1.0)
    tag = b"ID3\x04\x00\x00" + bytes([0, 0, 0, 10]) + bytes(10)  # a 10-byte ID3v2 body
    assert mp3_duration_s(tag + audio) == pytest.approx(1.0)
    assert mp3_duration_s(b"not audio") is None


# --- labels ---


def test_label_check_wants_exact_screen_labels_and_every_label_heard() -> None:
    screen = ["Display size and text", "Dark theme", "Colors"]
    assert label_check(["Dark theme"], screen, "தமிழ் Dark theme ஐ தட்டவும்") == (True, True)
    assert label_check(["Dark Theme"], screen, "Dark Theme") == (False, True)  # case matters
    assert label_check(["Dark theme"], screen, "டார்க் தீம்") == (True, False)
    assert label_check([], screen, "anything") == (None, None)


def test_mask_known_hides_screen_labels_from_language_identification() -> None:
    masked = mask_known("தட்டவும் Display size and text பிறகு Display", ["Display size and text"])
    assert masked == "தட்டவும் [[L1]] பிறகு Display"
    assert mask_known("Tap Dark theme or Dark", ["Dark", "Dark theme"]) == "Tap [[L2]] or [[L1]]"


# --- the paced port ---


class FakeError(Exception):
    pass


class FakeTimeout(FakeError):
    pass


class Raw:
    """A raw port that raises the queued errors, then answers."""

    def __init__(self, *errors: Exception) -> None:
        self.errors = list(errors)

    def _next(self) -> None:
        if self.errors:
            raise self.errors.pop(0)

    async def identify_language(self, text: str) -> str:
        self._next()
        return "ta-IN"

    async def translate(self, text: str, target: object) -> str:
        self._next()
        return "translated"

    async def speak(self, text: str, language: object) -> bytes:
        self._next()
        return mp3_frame_header() + bytes(16_000 - 4)

    async def transcribe(self, audio: bytes, language: object, keyterms: list[str]) -> str:
        self._next()
        return "heard"

    async def chat(self, messages: object, schema: object, **kwargs: object) -> str:
        return "chat"


class Clock:
    def __init__(self) -> None:
        self.now = 0.0
        self.slept: list[float] = []

    def __call__(self) -> float:
        return self.now

    async def sleep(self, seconds: float) -> None:
        self.slept.append(seconds)
        self.now += seconds


def pacer(raw: Raw, clock: Clock | None = None) -> CallPacer:
    clock = clock or Clock()
    return CallPacer(
        raw,
        error_type=FakeError,
        timeout_type=FakeTimeout,
        pace_s=0.8,
        sleep=clock.sleep,
        clock=clock,
    )


def test_pacer_counts_billable_units_by_phase() -> None:
    port = pacer(Raw())
    port.phase = "phrases"
    assert asyncio.run(port.translate("x" * 30, "ta-IN")) == "translated"
    assert asyncio.run(port.identify_language("y" * 1500)) == "ta-IN"
    port.phase = "speech"
    audio = asyncio.run(port.speak("z" * 12, "ta-IN"))
    assert asyncio.run(port.transcribe(audio, "ta-IN", [])) == "heard"
    assert port.usage["phrases.translate_chars"] == 30
    assert port.usage["phrases.identify_language_chars"] == 1000  # the API reads 1000 at most
    assert port.usage["speech.speak_chars"] == 12
    assert port.usage["speech.transcribe_s"] == pytest.approx(1.0)
    assert port.usage["phrases.translate_calls"] == 1
    assert port.usage["speech.transcribe_calls"] == 1


def test_pacer_spaces_call_starts() -> None:
    clock = Clock()
    port = pacer(Raw(), clock)
    asyncio.run(port.identify_language("a"))
    asyncio.run(port.identify_language("b"))
    assert clock.slept == [pytest.approx(0.8)]


def test_pacer_turns_refusals_into_throttled_and_stops_on_bad_key() -> None:
    port = pacer(Raw(FakeError("translate: HTTP 429")))
    with pytest.raises(Throttled):
        asyncio.run(port.translate("x", "ta-IN"))
    assert port.usage["refusals"] == 1
    assert port.usage.get("product.translate_chars", 0) == 0  # a refused call is not billed
    port = pacer(Raw(FakeError("translate: request failed")))
    with pytest.raises(Throttled):
        asyncio.run(port.translate("x", "ta-IN"))
    assert port.usage["network_errors"] == 1
    port = pacer(Raw(FakeError("identify_language: HTTP 403")))
    with pytest.raises(ScorecardAbort):
        asyncio.run(port.identify_language("x"))


def test_pacer_passes_timeouts_and_other_errors_to_the_product() -> None:
    port = pacer(Raw(FakeTimeout("translate: timed out"), FakeError("translate: empty")))
    with pytest.raises(FakeTimeout):
        asyncio.run(port.translate("x", "ta-IN"))
    with pytest.raises(FakeError):
        asyncio.run(port.translate("x", "ta-IN"))
    assert port.usage["errors"] == 2


def test_pacer_records_the_products_language_codes_per_decision() -> None:
    port = pacer(Raw())
    port.begin_decision()
    asyncio.run(port.identify_language("a"))
    asyncio.run(port.translate("a", "ta-IN"))
    asyncio.run(port.identify_language("b"))
    assert port.decision_lid == ["ta-IN", "ta-IN"]
    assert port.decision_translations == 1
    port.begin_decision()
    assert port.decision_lid == []
    assert port.decision_translations == 0


def test_measured_retries_throttled_calls_then_gives_up() -> None:
    clock = Clock()
    port = pacer(Raw(FakeError("x: HTTP 429"), FakeError("x: HTTP 503")), clock)
    value = asyncio.run(measured(port, port.identify_language, "a", backoff_s=(1, 2, 3)))
    assert value == "ta-IN"
    assert 1 in clock.slept
    assert 2 in clock.slept
    port = pacer(Raw(*[FakeError("x: HTTP 429")] * 4), Clock())
    assert asyncio.run(measured(port, port.identify_language, "a", backoff_s=(1, 2, 3))) is None
    assert port.usage["gave_up"] == 1


def test_text_cost_uses_the_dated_prices() -> None:
    assert TEXT_PRICES["translate"] == 2.0
    assert TEXT_PRICES["identify_language"] == 0.35
    assert TEXT_PRICES["speak"] == 2.0
    assert TEXT_PRICES["transcribe_per_min"] == 0.49
    usage = {
        "phrases.translate_chars": 1000,
        "measure.identify_language_chars": 2000,
        "speech.speak_chars": 500,
        "speech.transcribe_s": 120.0,
    }
    cost = estimate_text_cost(usage)
    assert cost["translate"] == pytest.approx(2.0)
    assert cost["identify_language"] == pytest.approx(0.7)
    assert cost["speak"] == pytest.approx(1.0)
    assert cost["transcribe"] == pytest.approx(0.98)


# --- summary and result ---


def decision(case: str, language: str, status: str | None, element: str | None, **kw):
    base = {
        "type": "decision",
        "case": f"{case}-{language[:2]}",
        "base_case": case,
        "language": language,
        "run": 1,
        "status": status,
        "action": "tap" if element else None,
        "element_id": element,
        "error": None,
        "model_s": 5.0,
        "wall_s": 6.0,
        "attempts": 1,
        "unparseable": 0,
        "calls": {"calls": 1, "call_s": [5.0], "refusals": 0, "cut": 0, "timeouts": 0},
        "events": {},
        "guard_failures": {},
        "finish_reasons": {"stop": 1},
        "tokens": {"prompt": 1000, "completion": 100, "reasoning": 50, "cached": 900},
        "spoken": "planner",
        "labels": 1,
        "labels_on_screen": True,
        "labels_heard": True,
        "raw_lid": "en-IN",
        "raw_in_language": False,
        "spoken_lid": language,
        "spoken_in_language": True,
        "repair_translations": 1,
    }
    base.update(kw)
    return base


def records_for_two_languages():
    return [
        {"type": "meta", "entry": "_plan", "settings": {}, "step_budget_s": 28.0},
        {
            "type": "goal",
            "language": "ta-IN",
            "goal_cases": "C2,C3",
            "lid": "ta-IN",
            "agrees": True,
        },
        decision("C2", "ta-IN", "next_step", "e15"),
        decision("C9", "ta-IN", "next_step", "e17"),  # wrong: Media
        decision(
            "C3",
            "ta-IN",
            None,
            None,
            spoken="none",
            labels=0,
            labels_on_screen=None,
            labels_heard=None,
            raw_lid=None,
            raw_in_language=None,
            spoken_lid=None,
            spoken_in_language=None,
        ),
        decision(
            "C2",
            "en-IN",
            "next_step",
            "e15",
            raw_lid="en-IN",
            raw_in_language=True,
            spoken_lid="en-IN",
            repair_translations=0,
        ),
        {
            "type": "speech",
            "language": "ta-IN",
            "goal_cases": "C2,C3",
            "cer": 0.1,
            "audio_s": 1.5,
            "transcribed": True,
        },
        {
            "type": "speech",
            "language": "ta-IN",
            "goal_cases": "C7",
            "cer": 0.3,
            "audio_s": 1.5,
            "transcribed": True,
        },
        {
            "type": "speech",
            "language": "en-IN",
            "goal_cases": "C2,C3",
            "cer": 0.0,
            "audio_s": 1.0,
            "transcribed": True,
        },
        {
            "type": "phrase",
            "language": "ta-IN",
            "key": "need_user",
            "source": "translated",
            "lid": "ta-IN",
            "agrees": True,
            "placeholder_kept": None,
        },
        {
            "type": "phrase",
            "language": "ta-IN",
            "key": "well_done",
            "source": "translated",
            "lid": "en-IN",
            "agrees": False,
            "placeholder_kept": None,
        },
        {
            "type": "phrase",
            "language": "ta-IN",
            "key": "i_heard",
            "source": "translated",
            "lid": "ta-IN",
            "agrees": True,
            "placeholder_kept": False,
        },
        {
            "type": "phrase",
            "language": "en-IN",
            "key": "need_user",
            "source": "fixed",
            "lid": "en-IN",
            "agrees": True,
            "placeholder_kept": None,
        },
        {"type": "end", "finished": 2.0},
    ]


def test_summary_is_per_language() -> None:
    summary = summarise(records_for_two_languages())
    ta = summary.languages["ta-IN"]
    assert ta.total == {"wrong": 1, "correct": 1, "not_sure": 1}
    assert ta.n == 3
    assert ta.spoken_in_language == (2, 2)  # of decisions with a planner instruction heard
    assert ta.raw_in_language == (0, 2)
    assert ta.labels_on_screen == (2, 2)
    assert ta.labels_heard == (2, 2)
    assert ta.cer == [0.1, 0.3]
    assert ta.phrases_agree == (2, 3)
    assert ta.phrases_disagreeing == ["well_done (en-IN)"]
    assert ta.placeholder_lost == ["i_heard"]
    assert ta.goals_agree == (1, 1)
    en = summary.languages["en-IN"]
    assert en.total == {"wrong": 0, "correct": 1, "not_sure": 0}
    assert summary.total["wrong"] == 1
    assert summary.n == 4
    assert summary.cases == 4
    assert summary.cases_with_wrong == 1


def test_render_states_the_synthetic_inputs_and_per_language_figures() -> None:
    records = records_for_two_languages()
    run_info = {
        "label": "t",
        "src": "backend/src",
        "tree_sha256": "a" * 64,
        "tree_sha256_after": "a" * 64,
        "definitions_sha256": "b" * 64,
        "goals_sha256": "c" * 64,
        "runs": 1,
        "pace_s": 0.8,
        "started": 1.0,
        "finished": 2.0,
        "offline": False,
        "usage": {"speech.speak_chars": 100},
    }
    text = render(summarise(records), records, records[0], run_info)
    assert SYNTHETIC_NOTICE in text
    assert "| ta-IN |" in text
    assert "| en-IN |" in text
    assert "well_done (en-IN)" in text
    assert "a" * 16 in text
    assert "c" * 16 in text
    assert "Rs " in text
    assert "native-speaker review pending" in text
    assert "The tree's source changed" not in text
    assert "Planner finish reasons: stop 4." in text
    assert "median 5.00 s" in text
    changed = run_info | {"tree_sha256_after": "d" * 64}
    assert "The tree's source changed" in render(summarise(records), records, records[0], changed)


# --- offline end to end ---

REPLIES = {
    "C2": [
        '{"status":"next_step","element_id":"e15","action":"tap",'
        '"instruction":"Tap ⟦Display size and text⟧.",'
        '"done_when":{"kind":"text_visible","value":"Font size"}}'
    ],
    "C3": ["not json"],
    "C7": [
        '{"status":"next_step","element_id":"e12","action":"tap",'
        '"instruction":"Tap ⟦Dark theme⟧.",'
        '"done_when":{"kind":"screen_changed","value":""}}'
    ],
    "C9": [
        '{"status":"next_step","element_id":"e17","action":"tap",'
        '"instruction":"Tap ⟦Media⟧.",'
        '"done_when":{"kind":"screen_changed","value":""}}'
    ],
}

GOALS = {
    "Make the text bigger": {"ta-IN": "எழுத்தை பெரிதாக்கு", "od-IN": "ଲେଖା ବଡ଼ କର"},
    "Turn on dark theme": {"ta-IN": "இருண்ட தீம் இயக்கு", "od-IN": "ଡାର୍କ ଥିମ୍ ଚାଲୁ କର"},
    "Change the ringtone": {"ta-IN": "ரிங்டோனை மாற்று", "od-IN": "ରିଙ୍ଗଟୋନ୍ ବଦଳାଅ"},
}


def run_offline(tmp_path: Path, label: str) -> subprocess.CompletedProcess[str]:
    replies = tmp_path / "replies.json"
    replies.write_text(json.dumps(REPLIES, ensure_ascii=False), encoding="utf-8")
    goals = tmp_path / "goals.json"
    goals.write_text(json.dumps({"goals": GOALS}, ensure_ascii=False), encoding="utf-8")
    return subprocess.run(  # noqa: S603 - our own interpreter and module
        [
            sys.executable,
            "-m",
            "scorecard.multilingual",
            "--offline",
            str(replies),
            "--goals",
            str(goals),
            "--languages",
            "en-IN,ta-IN,od-IN",
            "--runs",
            "1",
            "--pace",
            "0",
            "--out-dir",
            str(tmp_path / "out"),
            "--label",
            label,
        ],
        cwd=BACKEND,
        capture_output=True,
        text=True,
        encoding="utf-8",
        check=False,
    )


def test_offline_run_measures_every_language_through_the_product_path(tmp_path: Path) -> None:
    done = run_offline(tmp_path, "ml-offline")
    assert done.returncode == 0, done.stderr
    [markdown] = (tmp_path / "out").glob("*-ml-offline.md")
    [raw] = (tmp_path / "out").glob("*-ml-offline.jsonl")
    text = markdown.read_text(encoding="utf-8")
    assert SYNTHETIC_NOTICE in text
    for language in ("en-IN", "ta-IN", "od-IN"):
        assert f"| {language} |" in text
    records = [json.loads(line) for line in raw.read_text(encoding="utf-8").splitlines()]
    decisions = [r for r in records if r["type"] == "decision"]
    assert len(decisions) == 12
    ta = {r["base_case"]: r for r in decisions if r["language"] == "ta-IN"}
    # The English instruction was repaired into Tamil by the product's own language path.
    assert ta["C2"]["raw_in_language"] is False
    assert ta["C2"]["spoken_in_language"] is True
    assert ta["C2"]["repair_translations"] == 1
    assert ta["C2"]["labels_on_screen"] is True
    assert ta["C2"]["labels_heard"] is True
    assert ta["C3"]["status"] is None  # never a parseable reply: not sure
    od = {r["base_case"]: r for r in decisions if r["language"] == "od-IN"}
    assert od["C2"]["spoken_lid"] == "or-IN"
    assert od["C2"]["spoken_in_language"] is True
    goal_checks = [r for r in records if r["type"] == "goal"]
    assert len(goal_checks) == 9
    assert all(r["agrees"] for r in goal_checks)
    assert {r["latin_words"] for r in goal_checks if r["language"] == "ta-IN"} == {0}
    assert all(r["latin_words"] == r["words"] for r in goal_checks if r["language"] == "en-IN")
    speech = [r for r in records if r["type"] == "speech"]
    assert len(speech) == 9  # 3 goals x 3 languages
    assert all(r["cer"] == 0.0 for r in speech)
    phrases = [r for r in records if r["type"] == "phrase"]
    keys = {r["key"] for r in phrases}
    assert len(phrases) == 3 * len(keys)
    assert {"need_user", "i_heard", "one_moment"} <= keys
    assert all(r["agrees"] for r in phrases)
    # Content-free records: no goal, instruction, label or transcript text, no audio.
    raw_text = raw.read_text(encoding="utf-8")
    for text_part in ("எழுத்தை", "Display size", "Make the text bigger", "⟦", "Tap "):
        assert text_part not in raw_text
    assert not [p for p in (tmp_path / "out").iterdir() if p.suffix in (".mp3", ".wav")]
    assert "Display size" not in done.stderr
    assert "எழுத்தை" not in done.stderr


def test_offline_run_refuses_to_overwrite(tmp_path: Path) -> None:
    assert run_offline(tmp_path, "twice").returncode == 0
    again = run_offline(tmp_path, "twice")
    assert again.returncode != 0
    assert "exists" in again.stderr


def test_all_untested_languages_are_translated_not_fixed() -> None:
    # The phrase path translates exactly the eight languages without a fixed table.
    assert sorted(set(LANGUAGES) - {"kn-IN", "hi-IN", "en-IN"}) == sorted(UNTESTED)


def test_translate_goals_writes_a_marked_synthetic_fixture_once(tmp_path: Path) -> None:
    replies = tmp_path / "replies.json"
    replies.write_text("{}", encoding="utf-8")
    goals = tmp_path / "goals.json"
    command = [
        sys.executable,
        "-m",
        "scorecard.multilingual",
        "--translate-goals",
        "--goals",
        str(goals),
        "--offline",
        str(replies),
        "--pace",
        "0",
    ]
    done = subprocess.run(  # noqa: S603 - our own interpreter and module
        command, cwd=BACKEND, capture_output=True, text=True, encoding="utf-8", check=False
    )
    assert done.returncode == 0, done.stderr
    data = json.loads(goals.read_text(encoding="utf-8"))
    assert data["synthetic"] is True
    assert data["review"] == "native-speaker review pending"
    assert "offline" in data["source"]
    assert set(data["goals"]) == set(goal_groups())
    for translations in data["goals"].values():
        assert sorted(translations) == sorted(set(LANGUAGES) - {"en-IN"})
    assert multilingual_cases(data["goals"], list(LANGUAGES))  # every language has its goals
    again = subprocess.run(  # noqa: S603 - our own interpreter and module
        command, cwd=BACKEND, capture_output=True, text=True, encoding="utf-8", check=False
    )
    assert again.returncode != 0
    assert "never overwritten" in again.stderr


def test_latin_words_are_english_words_kept_in_a_translation() -> None:
    from scorecard.multilingual import _is_latin_word

    assert _is_latin_word("theme")
    assert _is_latin_word("ringtone,")
    assert not _is_latin_word("ಥೀಮ್")
    assert not _is_latin_word("Dಥ")  # mixed: not wholly Latin
    assert not _is_latin_word("123")


# --- cutoff experiment: chosen cases, planner only, settings overrides ---


def run_offline_args(tmp_path: Path, label: str, *extra: str) -> subprocess.CompletedProcess[str]:
    replies = tmp_path / "replies.json"
    replies.write_text(json.dumps(REPLIES, ensure_ascii=False), encoding="utf-8")
    goals = tmp_path / "goals.json"
    goals.write_text(json.dumps({"goals": GOALS}, ensure_ascii=False), encoding="utf-8")
    return subprocess.run(  # noqa: S603 - our own interpreter and module
        [
            sys.executable,
            "-m",
            "scorecard.multilingual",
            "--offline",
            str(replies),
            "--goals",
            str(goals),
            "--runs",
            "1",
            "--pace",
            "0",
            "--out-dir",
            str(tmp_path / "out"),
            "--label",
            label,
            *extra,
        ],
        cwd=BACKEND,
        capture_output=True,
        text=True,
        encoding="utf-8",
        check=False,
    )


def test_chosen_cases_planner_only_with_a_settings_override(tmp_path: Path) -> None:
    done = run_offline_args(
        tmp_path,
        "cut",
        "--cases",
        "C3-ta,C2-od,C9-en",
        "--planner-only",
        "--override",
        "planner_max_tokens=6144",
    )
    assert done.returncode == 0, done.stderr
    [raw] = (tmp_path / "out").glob("*-cut.jsonl")
    records = [json.loads(line) for line in raw.read_text(encoding="utf-8").splitlines()]
    assert {r["type"] for r in records} == {"meta", "decision", "end", "run"}
    assert [r["case"] for r in records if r["type"] == "decision"] == ["C9-en", "C2-od", "C3-ta"]
    meta = records[0]
    assert meta["settings"]["planner_max_tokens"] == 6144  # the tree's own settings saw it
    run = records[-1]
    assert run["overrides"] == {"planner_max_tokens": "6144"}
    assert run["cases"] == ["C3-ta", "C2-od", "C9-en"]
    [markdown] = (tmp_path / "out").glob("*-cut.md")
    assert "planner_max_tokens=6144" in markdown.read_text(encoding="utf-8")


def test_only_planner_settings_may_be_overridden(tmp_path: Path) -> None:
    done = run_offline_args(tmp_path, "bad", "--cases", "C2-en", "--override", "sarvam_api_key=x")
    assert done.returncode != 0
    assert "planner" in done.stderr
    done = run_offline_args(tmp_path, "bad2", "--cases", "C2-xx")
    assert done.returncode != 0


class RawWithOptions(Raw):
    """A raw port whose translate takes the product's keyword options."""

    def __init__(self) -> None:
        super().__init__()
        self.seen: list[dict[str, object]] = []

    async def translate(self, text: str, target: object, **kwargs: object) -> str:
        self.seen.append(kwargs)
        return "translated"


def test_pacer_passes_the_products_translate_options_on() -> None:
    raw = RawWithOptions()
    port = pacer(raw)
    port.phase = "phrases"
    text = asyncio.run(
        port.translate("Well done.", "gu-IN", source="en-IN", model="sarvam-translate:v1")
    )
    assert text == "translated"
    assert raw.seen == [{"source": "en-IN", "model": "sarvam-translate:v1"}]
    asyncio.run(port.translate("Tap [[L1]].", "gu-IN"))  # the repair path passes none
    assert raw.seen[-1] == {}
    assert port.usage["phrases.translate_calls"] == 2
