"""The worker process: imports ONE planner tree and runs the cases through its planning path.

Started by runner.py as `python -m scorecard.worker ...` in a fresh interpreter, with the
tree's source folder (the frozen baseline or the live backend/src) first on sys.path, so two
trees never mix in one process.

The tree is wired by its own `create_app(settings)`, exactly as the server wires it; the only
change is that the Sarvam port handed to `StepService` is wrapped in `PacedPort`, which spaces
call starts, times each call and turns a rate-limit refusal into `Throttled`. The driver then
replays the whole decision after a backoff, outside the tree, so throttling never eats into the
tree's own per-call timeout or step budget and is never scored. Then:

- `_plan` entry: `StepService._plan(goal, session, req, turn)` with a minimal real `Session`,
  `StepRequest` and `_Turn`, on the scrubbed snapshot (as `_step` does).
- `plan_step` entry: `StepService.plan_step(goal=..., language=..., screen=..., history=...,
  visits=[], last_step=None)` (Task B4's seam), on the scrubbed snapshot.

Output: one JSON line per decision in the --out file (status, action, element id, timings,
counts; no labels, no goal text, no instruction text). Progress goes to stderr: case id, run,
status, action and element id only. Settings come from the tree's own `load_settings`; the key
is never read here beyond handing it to the tree, and never printed.
"""

from __future__ import annotations

import argparse
import asyncio
import importlib
import inspect
import json
import logging
import os
import re
import sys
import time
from collections import Counter
from collections.abc import Awaitable, Callable
from dataclasses import asdict, dataclass, field
from pathlib import Path
from types import ModuleType
from typing import Any, TextIO

PACE_S = 0.8
"""Planner calls start at least this far apart, and each decision starts this long after the
previous call ended (Sarvam rate-limits bursts)."""
BACKOFF_S = (5.0, 15.0, 30.0)
"""Pauses before replaying a throttled decision; after the last, the decision is an error."""

_HTTP_STATUS = re.compile(r"HTTP (\d{3})")
_FATAL = frozenset({401, 402, 403})
_EVENT = re.compile(r"[a-z_]{1,64}")


class ScorecardAbort(Exception):  # noqa: N818 - "abort" reads better than "AbortError" here
    """The run cannot continue (bad key, no credits, forbidden): stop, never score it."""


def import_tree(src: Path) -> ModuleType:
    """Import `nativeguide` from `src` only; refuse if any `nativeguide` is already imported."""
    if any(name == "nativeguide" or name.startswith("nativeguide.") for name in sys.modules):
        raise RuntimeError("nativeguide is already imported in this process")
    root = src.resolve()
    sys.path.insert(0, str(root))
    module = importlib.import_module("nativeguide")
    location = Path(module.__file__ or "").resolve()
    if not location.is_relative_to(root):
        raise RuntimeError(f"nativeguide came from {location}, not from {root}")
    return module


class Throttled(Exception):  # noqa: N818 - a signal to the driver, not a failure
    """Sarvam refused the call (HTTP 429 or 5xx) or the network failed: replay the decision.

    Not a subclass of the tree's SarvamError, so no tree catches it as a planner failure.
    """


@dataclass
class CallStats:
    """What the port saw during one decision attempt."""

    calls: int = 0
    """Calls answered."""
    call_s: list[float] = field(default_factory=list)
    """Durations of the calls the person would wait for: answered, timed out, cut by the
    tree's own timeout, or answered with an invalid response. Not refused calls."""
    refusals: int = 0
    network_errors: int = 0
    timeouts: int = 0
    cut: int = 0
    """Calls cancelled from outside, such as by the tree's own per-call timeout."""
    invalid_responses: int = 0


class PacedPort:
    """Wraps the tree's Sarvam port: spaces call starts, times calls, flags throttling.

    - Before a call, waits only until `pace_s` has passed since the previous call STARTED, so a
      call that itself took longer than `pace_s` is followed at once: inside a tree's per-call
      timeout a longer wait would eat the call's own time. The driver keeps the gap between
      decisions.
    - Refusal (HTTP 429 or 5xx, after the port's own single retry) or network failure:
      `Throttled`; the driver replays the decision after a backoff.
    - Timeout, a cut by the tree's own timeout, or any other error (such as an empty reply):
      re-raised at once, so the tree handles it as the app does; its time counts.
    - HTTP 401, 402 or 403: `ScorecardAbort`, which no tree catches.
    Error messages from the tree's port are content-free; only the status code is read.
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
        self._error_type = error_type
        self._timeout_type = timeout_type
        self._pace_s = pace_s
        self._sleep = sleep
        self._clock = clock
        self._last_start: float | None = None
        self.last_end: float | None = None
        self.stats = CallStats()

    def begin(self) -> CallStats:
        """Start counting a new decision attempt."""
        self.stats = CallStats()
        return self.stats

    async def chat(self, messages: Any, json_schema: Any, **kwargs: Any) -> str:
        if self._last_start is not None:
            gap = self._pace_s - (self._clock() - self._last_start)
            if gap > 0:
                await self._sleep(gap)
        start = self._clock()
        self._last_start = start
        try:
            reply: str = await self._inner.chat(messages, json_schema, **kwargs)
        except self._timeout_type:
            self.stats.timeouts += 1
            self._spent(start)
            raise
        except self._error_type as exc:
            status = _status(exc)
            if status in _FATAL:
                raise ScorecardAbort(f"Sarvam answered HTTP {status}; run stopped") from None
            if status == 429 or (status is not None and status >= 500):
                self.stats.refusals += 1
                self.last_end = self._clock()
                raise Throttled(f"HTTP {status}") from None
            if status is None and "request failed" in str(exc):
                self.stats.network_errors += 1
                self.last_end = self._clock()
                raise Throttled("network") from None
            self.stats.invalid_responses += 1
            self._spent(start)
            raise
        except asyncio.CancelledError:
            self.stats.cut += 1
            self._spent(start)
            raise
        self.stats.calls += 1
        self._spent(start)
        return reply

    def _spent(self, start: float) -> None:
        self.last_end = self._clock()
        self.stats.call_s.append(self.last_end - start)

    def __getattr__(self, name: str) -> Any:
        return getattr(self._inner, name)


def _status(exc: Exception) -> int | None:
    match = _HTTP_STATUS.search(str(exc))
    return None if match is None else int(match.group(1))


@dataclass
class LogCounts:
    """Content-free counts from the tree's own log records during one decision."""

    events: Counter[str] = field(default_factory=Counter)
    guard_failures: Counter[str] = field(default_factory=Counter)
    finish_reasons: Counter[str] = field(default_factory=Counter)
    tokens: dict[str, int] = field(
        default_factory=lambda: {"prompt": 0, "completion": 0, "reasoning": 0, "cached": 0}
    )


class LogTally(logging.Handler):
    """Counts the tree's log events by key; keeps numbers and enum values only, never text.

    The tree's records are content-free by design (event key, then names and numbers); this
    still keeps only tokens that look like event keys or enum values.
    """

    def __init__(self) -> None:
        super().__init__(level=logging.INFO)
        self.counts = LogCounts()

    def begin(self) -> LogCounts:
        self.counts = LogCounts()
        return self.counts

    def emit(self, record: logging.LogRecord) -> None:
        event = str(record.msg).split(" ", 1)[0]
        if not _EVENT.fullmatch(event):
            event = "other"
        self.counts.events[event] += 1
        args = record.args if isinstance(record.args, tuple) else ()
        if event == "guard_failure" and args:
            for failure in str(args[0]).split(","):
                self.counts.guard_failures[failure if _EVENT.fullmatch(failure) else "other"] += 1
        elif event == "sarvam_usage" and len(args) == 5:
            reason = str(args[0])
            self.counts.finish_reasons[reason if _EVENT.fullmatch(reason) else "other"] += 1
            for key, value in zip(
                ("prompt", "completion", "reasoning", "cached"), args[1:], strict=True
            ):
                if isinstance(value, int) and not isinstance(value, bool):
                    self.counts.tokens[key] += value


class ScriptedPort:
    """Offline stand-in for Sarvam: answers each planner call with the case's next canned reply.

    For wiring checks without the API (`--offline replies.json`, {case id: [raw reply, ...]}).
    A reply "!HTTP 429" (any status) raises the tree's SarvamError with that status instead.
    """

    live = False

    def __init__(self, replies: dict[str, list[str]], error_type: type[Exception]) -> None:
        self._replies = replies
        self._error_type = error_type
        self._used: Counter[str] = Counter()
        self.case_id = ""

    async def chat(self, messages: Any, json_schema: Any, **kwargs: Any) -> str:
        replies = self._replies.get(self.case_id) or ["not json"]
        reply = replies[self._used[self.case_id] % len(replies)]
        self._used[self.case_id] += 1
        if reply.startswith("!HTTP "):
            raise self._error_type(f"chat: {reply[1:]}")
        return reply

    async def transcribe(self, audio_wav: bytes, language: Any, keyterms: list[str]) -> str:
        raise NotImplementedError

    async def identify_language(self, text: str) -> str:
        raise NotImplementedError

    async def translate(self, text: str, target: Any) -> str:
        raise NotImplementedError

    async def speak(self, text: str, language: Any) -> bytes:
        raise NotImplementedError


PLANNER_PARALLEL_ENV = "SCORECARD_PLANNER_PARALLEL"
"""Identical planner calls per attempt for a run (1 to 3); default 1, whatever the tree's own
setting, so runs compare unless one asks (python -m scorecard and scorecard.multilingual)."""


def planner_parallel_from_env() -> int:
    """The run's planner_parallel, from PLANNER_PARALLEL_ENV; 1 if unset."""
    value = os.environ.get(PLANNER_PARALLEL_ENV, "1").strip()
    if value not in ("1", "2", "3"):
        raise ScorecardAbort(f"{PLANNER_PARALLEL_ENV} must be 1, 2 or 3")
    return int(value)


def with_planner_parallel(kwargs: dict[str, Any], parallel: int) -> dict[str, Any]:
    """The tree's StepService arguments with the run's planner_parallel, if the tree has one."""
    return kwargs | {"planner_parallel": parallel} if "planner_parallel" in kwargs else kwargs


class TreeDriver:
    """Builds the tree's StepService through its own create_app and asks it for decisions."""

    def __init__(
        self,
        entry: str,
        env_file: Path | None,
        pace_s: float = PACE_S,
        offline: dict[str, list[str]] | None = None,
        backoff_s: tuple[float, ...] = BACKOFF_S,
    ) -> None:
        self._entry_wanted = entry
        self._env_file = env_file
        self._pace_s = pace_s
        self._offline = offline
        self._backoff_s = backoff_s
        self.tally = LogTally()

    def start(self) -> dict[str, Any]:
        """Wire the tree; returns content-free facts about it for the result header."""
        from nativeguide.api import app as app_module
        from nativeguide.config import Settings, load_settings
        from nativeguide.domain import models
        from nativeguide.domain.scrub import scrub_snapshot
        from nativeguide.sarvam.port import SarvamError, SarvamTimeout
        from nativeguide.services import sessions, steps

        self._models, self._scrub, self._steps, self._sessions = (
            models,
            scrub_snapshot,
            steps,
            sessions,
        )
        if self._offline is not None:
            settings = Settings(_env_file=None, demo_token="scorecard-offline-0000")  # noqa: S106
            self._scripted: ScriptedPort | None = ScriptedPort(self._offline, SarvamError)
            injected: Any = self._scripted
        else:
            settings = load_settings(self._env_file) if self._env_file else load_settings()
            self._scripted, injected = None, None
            if settings.sarvam_api_key is None:
                raise ScorecardAbort("no Sarvam key in the settings: live run impossible")

        captured: dict[str, Any] = {}
        real = app_module.StepService
        pace_s = self._pace_s
        parallel = planner_parallel_from_env()

        class _Capturing(real):  # type: ignore[misc, valid-type]
            def __init__(self, port: Any, *args: Any, **kwargs: Any) -> None:
                paced = PacedPort(
                    port, error_type=SarvamError, timeout_type=SarvamTimeout, pace_s=pace_s
                )
                kwargs = with_planner_parallel(kwargs, parallel)
                super().__init__(paced, *args, **kwargs)
                captured["service"], captured["port"], captured["paced"] = self, port, paced
                captured["planner_parallel"] = kwargs.get("planner_parallel")

        _quiet_root_logging()
        app_module.StepService = _Capturing
        try:
            app_module.create_app(settings, port=injected)
        finally:
            app_module.StepService = real
        if "service" not in captured:
            raise ScorecardAbort("create_app built no StepService")
        if self._offline is None and not isinstance(captured["port"], app_module.SarvamHttp):
            raise ScorecardAbort("the tree did not build a live Sarvam port")
        package_logger = logging.getLogger("nativeguide")
        package_logger.setLevel(logging.INFO)
        package_logger.addHandler(self.tally)

        self._service = captured["service"]
        self._raw_port = captured["port"]
        self.paced: PacedPort = captured["paced"]
        has_plan_step = hasattr(real, "plan_step")
        if self._entry_wanted == "plan_step" and not has_plan_step:
            raise ScorecardAbort("this tree has no StepService.plan_step")
        self.entry = (
            "plan_step"
            if self._entry_wanted == "plan_step" or (self._entry_wanted == "auto" and has_plan_step)
            else "_plan"
        )
        return {
            "entry": self.entry,
            "has_plan_step": has_plan_step,
            "offline": self._offline is not None,
            "snapshot_fields": sorted(models.ScreenSnapshot.model_fields),
            "step_budget_s": getattr(steps, "STEP_BUDGET_S", None),
            "planner_attempts": getattr(steps, "PLANNER_ATTEMPTS", None),
            "planner_parallel": captured.get("planner_parallel"),
            "settings": _planner_settings(settings),
        }

    async def decide(self, case: Any, fixture: dict[str, Any], run: int) -> dict[str, Any]:
        """One decision for `case` on its fixture; a content-free record.

        A throttled attempt (refusal or network failure) is discarded and the whole decision
        replayed after the next backoff pause, outside the tree; after the last pause the
        record is an error, never scored. Discarded attempts' tokens still count for cost.
        """
        models = self._models
        data = dict(fixture["snapshot"])
        if "more_below" in models.ScreenSnapshot.model_fields:
            # Approximation, recorded in the result: XML has no scroll-forward flag; on these
            # pages opened at the top, "scrollable" means the list can scroll forward.
            data["more_below"] = bool(fixture["scrollable"])
        screen = self._scrub(models.ScreenSnapshot.model_validate(data))
        language = models.Language(case.language)
        if self._scripted is not None:
            self._scripted.case_id = case.id
        refusals = network_errors = discarded_calls = replays = 0
        spent: Counter[str] = Counter()
        result: tuple[Any, int | None, int | None] | None = None
        for replay, wait in enumerate((0.0, *self._backoff_s)):
            replays = replay
            if wait:
                await asyncio.sleep(wait)
            await self._pause_after_last_call()
            stats = self.paced.begin()
            logs = self.tally.begin()
            started = time.monotonic()
            try:
                result = await self._ask(case, screen, language, run)
            except Throttled:
                refusals += stats.refusals
                network_errors += stats.network_errors
                discarded_calls += stats.calls
                spent.update(logs.tokens)
                continue
            wall_s = time.monotonic() - started
            break
        if result is None:
            decision, attempts, unparseable = None, None, None
            stats, logs, wall_s = CallStats(), LogCounts(), 0.0
        else:
            decision, attempts, unparseable = result
        if unparseable is None and result is not None:
            unparseable = logs.events.get("planner_invalid_reply", 0)
        tokens = Counter(logs.tokens)
        tokens.update(spent)
        calls = asdict(stats) | {
            "call_s": [round(s, 3) for s in stats.call_s],
            "refusals": refusals + stats.refusals,
            "network_errors": network_errors + stats.network_errors,
            "replays": replays,
            "discarded_calls": discarded_calls,
            "gave_up": int(result is None),
        }
        return {
            "type": "decision",
            "case": case.id,
            "run": run,
            "status": None if decision is None else decision.status,
            "action": None if decision is None else decision.action,
            "element_id": None if decision is None else decision.element_id,
            "error": "gave_up_after_refusals" if result is None else None,
            "model_s": round(sum(stats.call_s), 3),
            "wall_s": round(wall_s, 3),
            "attempts": attempts,
            "unparseable": unparseable,
            "calls": calls,
            "events": dict(logs.events),
            "guard_failures": dict(logs.guard_failures),
            "finish_reasons": dict(logs.finish_reasons),
            "tokens": {key: tokens[key] for key in ("prompt", "completion", "reasoning", "cached")},
        }

    async def _pause_after_last_call(self) -> None:
        """Start each decision attempt at least `pace_s` after the previous call ended."""
        last_end = self.paced.last_end
        if last_end is not None:
            gap = self._pace_s - (time.monotonic() - last_end)
            if gap > 0:
                await asyncio.sleep(gap)

    async def _ask(
        self, case: Any, screen: Any, language: Any, run: int
    ) -> tuple[Any, int | None, int | None]:
        """The tree's decision, its attempt count and (plan_step only) its unparseable count."""
        if self.entry == "plan_step":
            planned = await self._service.plan_step(
                goal=case.goal,
                language=language,
                screen=screen,
                history=list(case.history),
                visits=[],
                last_step=None,
            )
            return (
                planned.decision,
                getattr(planned, "attempts", None),
                getattr(planned, "unparseable", None),
            )
        decision, turn, _ = await self._plan_once(case, screen, language, run)
        return decision, turn.planner_attempts, None

    async def _plan_once(
        self, case: Any, screen: Any, language: Any, run: int
    ) -> tuple[Any, Any, float | None]:
        """`StepService._plan` as `_step` calls it: (decision, turn, deadline or None)."""
        models = self._models
        req = models.StepRequest(
            session_id="scorecard", language=language, screen=screen, step_id=f"{case.id}-{run}"
        )
        session = self._sessions.Session(
            id="scorecard",
            language=language,
            last_seen=0.0,
            goal=case.goal,
            history=list(case.history),
        )
        turn = self._steps._Turn()
        plan = self._service._plan
        if "deadline" not in inspect.signature(plan).parameters:
            return await plan(case.goal, session, req, turn), turn, None
        # As StepService._step: the step budget starts now and bounds the whole planning; if
        # it runs out the app answers need_user, so the decision is "no step" (not sure).
        clock = self._service._clock
        deadline = clock() + self._service._step_budget_s
        decision = None
        try:
            async with asyncio.timeout(deadline - clock()):
                decision = await plan(case.goal, session, req, turn, deadline)
        except TimeoutError:
            self.tally.counts.events["step_budget_exceeded"] += 1
        return decision, turn, deadline

    async def close(self) -> None:
        aclose = getattr(getattr(self, "_raw_port", None), "aclose", None)
        if aclose is not None:
            await aclose()


def _quiet_root_logging() -> None:
    """Root handler on stderr at ERROR, so create_app's basicConfig adds nothing louder."""
    root = logging.getLogger()
    if not root.handlers:
        handler = logging.StreamHandler(sys.stderr)
        handler.setLevel(logging.ERROR)
        root.addHandler(handler)
    for handler in root.handlers:
        handler.setLevel(max(handler.level, logging.ERROR))


_SETTINGS_SHOWN = (
    "planner_mode",
    "planner_schema_mode",
    "planner_temperature",
    "planner_reasoning_effort",
    "planner_max_tokens",
    "planner_call_timeout_s",
    "planner_model",
    "talker_model",
)


def _planner_settings(settings: Any) -> dict[str, Any]:
    """The non-secret planner settings the tree has (names vary by tree)."""
    return {name: getattr(settings, name) for name in _SETTINGS_SHOWN if hasattr(settings, name)}


async def _run(
    args: argparse.Namespace,
    sink: TextIO,
    offline: dict[str, list[str]] | None,
    provenance: dict[str, Any] | None = None,
) -> int:
    from scorecard.cases import case_by_id, load_fixture

    cases = [case_by_id(case_id) for case_id in args.cases.split(",")]
    fixtures = {case.fixture: load_fixture(case.fixture) for case in cases}
    driver = TreeDriver(
        args.entry,
        env_file=Path(args.env_file) if args.env_file else None,
        pace_s=args.pace,
        offline=offline,
        backoff_s=tuple(float(v) for v in args.backoff.split(",")),
    )
    try:
        meta = driver.start() | (provenance or {})
        meta["cases"] = {case.id: case.split for case in cases}
        sink.write(json.dumps({"type": "meta", "started": time.time()} | meta) + "\n")
        sink.flush()
        for case in cases:
            for run in range(1, args.runs + 1):
                record = await driver.decide(case, fixtures[case.fixture], run)
                sink.write(json.dumps(record) + "\n")
                sink.flush()
                print(
                    f"{case.id} run {run}/{args.runs}: {record['status']} "
                    f"{record['action']} {record['element_id']} "
                    f"({record['model_s']:.1f} s model, {record['calls']['calls']} calls)",
                    file=sys.stderr,
                    flush=True,
                )
    except ScorecardAbort as abort:
        sink.write(json.dumps({"type": "abort", "reason": str(abort)}) + "\n")
        print(f"aborted: {abort}", file=sys.stderr)
        return 2
    finally:
        await driver.close()
    sink.write(json.dumps({"type": "end", "finished": time.time()}) + "\n")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="python -m scorecard.worker")
    parser.add_argument("--src", required=True)
    parser.add_argument("--entry", choices=["_plan", "plan_step", "auto"], required=True)
    parser.add_argument("--cases", required=True)
    parser.add_argument("--runs", type=int, required=True)
    parser.add_argument("--out", required=True)
    parser.add_argument("--pace", type=float, default=PACE_S)
    parser.add_argument("--env-file", default=None)
    parser.add_argument("--offline", default=None)
    parser.add_argument("--backoff", default=",".join(f"{v:g}" for v in BACKOFF_S))
    args = parser.parse_args(argv)
    from scorecard.runner import definitions_sha256, tree_sha256

    # Fingerprints of what this process measures: the tree as imported (every module is
    # imported at the start by create_app) and the cases, scoring rules and fixtures.
    provenance = {
        "tree_sha256": tree_sha256(Path(args.src)),
        "definitions_sha256": definitions_sha256(),
    }
    import_tree(Path(args.src))
    offline = None
    if args.offline:
        offline = json.loads(Path(args.offline).read_text(encoding="utf-8"))
    with Path(args.out).open("w", encoding="utf-8") as sink:
        return asyncio.run(_run(args, sink, offline, provenance))


if __name__ == "__main__":
    sys.exit(main())
