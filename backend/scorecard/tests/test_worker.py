# ruff: noqa: S101
import asyncio
import logging
import subprocess
import sys
import time
from pathlib import Path
from types import SimpleNamespace

import pytest

from scorecard.worker import (
    LogTally,
    PacedPort,
    ScorecardAbort,
    Throttled,
    TreeDriver,
    planner_parallel_from_env,
    with_planner_parallel,
)

BACKEND = Path(__file__).resolve().parents[2]


class FakeError(Exception):
    pass


class FakeTimeout(FakeError):
    pass


class Inner:
    """A port whose chat raises the queued errors, then answers "ok"."""

    def __init__(self, *errors: Exception) -> None:
        self.errors = list(errors)
        self.calls: list[dict[str, object]] = []

    async def chat(self, messages: object, json_schema: object, **kwargs: object) -> str:
        self.calls.append(kwargs)
        if self.errors:
            raise self.errors.pop(0)
        return "ok"

    async def translate(self, text: str, target: str) -> str:
        return f"translated:{target}"


class Clock:
    """Each reading advances 0.5 s, so a call measures as 0.5 s; sleeps advance it too."""

    def __init__(self) -> None:
        self.now = 0.0
        self.sleeps: list[float] = []

    def __call__(self) -> float:
        self.now += 0.5
        return self.now

    async def sleep(self, seconds: float) -> None:
        self.sleeps.append(seconds)
        self.now += seconds


def paced(inner: Inner, clock: Clock) -> PacedPort:
    return PacedPort(
        inner,
        error_type=FakeError,
        timeout_type=FakeTimeout,
        pace_s=0.8,
        sleep=clock.sleep,
        clock=clock,
    )


async def test_calls_start_at_least_pace_apart_and_are_timed() -> None:
    class FastClock(Clock):
        def __call__(self) -> float:
            self.now += 0.2  # a call measures as 0.2 s
            return self.now

    clock = FastClock()
    port = paced(Inner(), clock)
    stats = port.begin()
    assert await port.chat([], None) == "ok"
    assert await port.chat([], None, model="sarvam-105b") == "ok"
    # The first call waits for nothing. The second would start 0.4 s after the first started,
    # so it waits 0.4 s more: never the whole 0.8 s after the first ended (inside a tree's
    # per-call timeout a wait eats the call's own time).
    assert clock.sleeps == [pytest.approx(0.4)]
    assert stats.calls == 2
    assert stats.call_s == [pytest.approx(0.2), pytest.approx(0.2)]


async def test_slow_calls_need_no_pause() -> None:
    class SlowClock(Clock):
        def __call__(self) -> float:
            self.now += 2.0  # every call takes 2 s
            return self.now

    clock = SlowClock()
    port = paced(Inner(), clock)
    port.begin()
    await port.chat([], None)
    await port.chat([], None)
    assert clock.sleeps == []


async def test_keyword_arguments_pass_through() -> None:
    inner = Inner()
    port = paced(inner, Clock())
    port.begin()
    await port.chat([], None, model="sarvam-105b-conversations")
    assert inner.calls == [{"model": "sarvam-105b-conversations"}]


@pytest.mark.parametrize("message", ["chat: HTTP 429", "chat: HTTP 503", "chat: request failed"])
async def test_refusal_or_network_failure_throttles_the_whole_decision(message: str) -> None:
    # Never retried inside the call, where the tree's own per-call timeout would count the wait:
    # the driver replays the whole decision after a backoff instead.
    clock = Clock()
    port = paced(Inner(FakeError(message)), clock)
    stats = port.begin()
    with pytest.raises(Throttled):
        await port.chat([], None)
    assert clock.sleeps == []
    assert stats.refusals + stats.network_errors == 1
    assert stats.call_s == []  # a refused call's time is not the planner's


async def test_timeout_passes_through_and_its_time_counts() -> None:
    # The app itself gives up after a planner timeout; the scorecard must see what it sees.
    port = paced(Inner(FakeTimeout("chat: timed out")), Clock())
    stats = port.begin()
    with pytest.raises(FakeTimeout):
        await port.chat([], None)
    assert stats.timeouts == 1
    assert stats.call_s == [0.5]


async def test_call_cut_by_the_trees_timeout_counts_its_time() -> None:
    port = paced(Inner(asyncio.CancelledError()), Clock())
    stats = port.begin()
    with pytest.raises(asyncio.CancelledError):
        await port.chat([], None)
    assert stats.cut == 1
    assert stats.call_s == [0.5]


async def test_invalid_response_passes_through_unretried() -> None:
    port = paced(Inner(FakeError("chat: missing or empty field in response")), Clock())
    stats = port.begin()
    with pytest.raises(FakeError):
        await port.chat([], None)
    assert stats.invalid_responses == 1
    assert stats.call_s == [0.5]


@pytest.mark.parametrize("status", ["401", "402", "403"])
async def test_auth_or_credit_failure_aborts_the_run(status: str) -> None:
    port = paced(Inner(FakeError(f"chat: HTTP {status}")), Clock())
    port.begin()
    with pytest.raises(ScorecardAbort):
        await port.chat([], None)


async def test_other_methods_delegate() -> None:
    port = paced(Inner(), Clock())
    assert await port.translate("x", "hi-IN") == "translated:hi-IN"


def _record(name: str, msg: str, *args: object) -> logging.LogRecord:
    return logging.LogRecord(name, logging.INFO, __file__, 1, msg, args, None)


def test_log_tally_counts_events_tokens_and_guard_failures() -> None:
    tally = LogTally()
    counts = tally.begin()
    tally.emit(_record("nativeguide.services.steps", "planner_invalid_reply"))
    tally.emit(
        _record(
            "nativeguide.services.steps",
            "guard_failure failures=%s",
            "label_not_on_screen,target_not_tappable",
        )
    )
    tally.emit(
        _record(
            "nativeguide.sarvam.http",
            "sarvam_usage name=chat finish_reason=%s prompt_tokens=%s completion_tokens=%s "
            "reasoning_tokens=%s cached_tokens=%s",
            "stop",
            1200,
            80,
            "none",
            1024,
        )
    )
    assert counts.events == {"planner_invalid_reply": 1, "guard_failure": 1, "sarvam_usage": 1}
    assert counts.guard_failures == {"label_not_on_screen": 1, "target_not_tappable": 1}
    assert counts.tokens == {"prompt": 1200, "completion": 80, "reasoning": 0, "cached": 1024}
    assert counts.finish_reasons == {"stop": 1}


def test_log_tally_never_keeps_free_text() -> None:
    tally = LogTally()
    counts = tally.begin()
    tally.emit(_record("nativeguide.services.steps", "Tap Display now"))
    tally.emit(_record("nativeguide.services.steps", "guard_failure failures=%s", "Tap ⟦X⟧"))
    assert counts.events == {"other": 1, "guard_failure": 1}
    assert counts.guard_failures == {"other": 1}


def test_tree_imported_from_the_given_source_only(tmp_path: Path) -> None:
    fake = tmp_path / "src" / "nativeguide"
    fake.mkdir(parents=True)
    (fake / "__init__.py").write_text("MARKER = 'frozen copy'\n", encoding="utf-8")
    code = (
        "import sys; from pathlib import Path; from scorecard.worker import import_tree; "
        "m = import_tree(Path(sys.argv[1])); print(m.MARKER)"
    )
    done = subprocess.run(  # noqa: S603 - our own interpreter and code
        [sys.executable, "-c", code, str(tmp_path / "src")],
        cwd=BACKEND,
        capture_output=True,
        text=True,
        check=False,
    )
    assert done.returncode == 0, done.stderr
    assert done.stdout.strip() == "frozen copy"


def test_tree_import_refuses_a_second_tree(tmp_path: Path) -> None:
    code = (
        "import sys; from pathlib import Path; import nativeguide; "
        "from scorecard.worker import import_tree; import_tree(Path(sys.argv[1]))"
    )
    done = subprocess.run(  # noqa: S603 - our own interpreter and code
        [sys.executable, "-c", code, str(tmp_path)],
        cwd=BACKEND,
        capture_output=True,
        text=True,
        check=False,
    )
    assert done.returncode != 0
    assert "already imported" in done.stderr


def _driver_with(plan) -> TreeDriver:
    """A driver around a fake StepService whose `_plan` is `plan` (no tree imported)."""
    driver = TreeDriver("_plan", env_file=None)
    driver.entry = "_plan"
    driver._models = SimpleNamespace(StepRequest=lambda **kw: SimpleNamespace(**kw))
    driver._sessions = SimpleNamespace(Session=lambda **kw: SimpleNamespace(**kw))
    driver._steps = SimpleNamespace(_Turn=lambda: SimpleNamespace(planner_attempts=0))
    driver._service = SimpleNamespace(_plan=plan, _clock=time.monotonic, _step_budget_s=0.05)
    driver.tally.begin()
    return driver


CASE = SimpleNamespace(id="C2", goal="g", history=[])


def test_planner_with_a_deadline_gets_the_step_budget() -> None:
    seen = {}

    async def plan(goal, session, req, turn, deadline):
        seen["left"] = deadline - time.monotonic()
        turn.planner_attempts = 1
        return "decision"

    driver = _driver_with(plan)
    decision, attempts, _ = asyncio.run(driver._ask(CASE, "screen", "en-IN", 1))
    assert (decision, attempts) == ("decision", 1)
    assert 0 < seen["left"] <= 0.05


def test_step_budget_running_out_is_no_step_as_in_the_app() -> None:
    async def plan(goal, session, req, turn, deadline):
        turn.planner_attempts = 1
        await asyncio.sleep(1.0)
        return "late decision"

    driver = _driver_with(plan)
    decision, attempts, _ = asyncio.run(driver._ask(CASE, "screen", "en-IN", 1))
    assert decision is None
    assert attempts == 1
    assert driver.tally.counts.events["step_budget_exceeded"] == 1


def test_planner_without_a_deadline_is_called_the_old_way() -> None:
    async def plan(goal, session, req, turn):
        turn.planner_attempts = 2
        return "decision"

    driver = _driver_with(plan)
    assert asyncio.run(driver._ask(CASE, "screen", "en-IN", 1)) == ("decision", 2, None)


# --- PAR: the scorecard runs one planner call per attempt unless asked ---------------


def test_planner_parallel_is_one_unless_the_environment_asks(monkeypatch) -> None:
    monkeypatch.delenv("SCORECARD_PLANNER_PARALLEL", raising=False)
    assert planner_parallel_from_env() == 1
    monkeypatch.setenv("SCORECARD_PLANNER_PARALLEL", "2")
    assert planner_parallel_from_env() == 2


@pytest.mark.parametrize("value", ["0", "4", "two", "1.5"])
def test_a_bad_planner_parallel_aborts_the_run(monkeypatch, value: str) -> None:
    monkeypatch.setenv("SCORECARD_PLANNER_PARALLEL", value)
    with pytest.raises(ScorecardAbort, match="SCORECARD_PLANNER_PARALLEL"):
        planner_parallel_from_env()


def test_the_scorecards_value_replaces_the_trees_setting_only_where_it_has_one() -> None:
    assert with_planner_parallel({"planner_parallel": 2, "x": 1}, 1) == {
        "planner_parallel": 1,
        "x": 1,
    }
    assert with_planner_parallel({"x": 1}, 2) == {"x": 1}  # an older tree keeps its own path
