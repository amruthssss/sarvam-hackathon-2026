# ruff: noqa: S101
import math

import pytest

from scorecard.cases import Case
from scorecard.scoring import (
    Outcome,
    clopper_pearson,
    nearest_rank,
    score,
    tally,
)


def case(accepted_ids: set[str] | None = None, accepted_actions: tuple[str, ...] = ()) -> Case:
    return Case(
        id="CX",
        goal="Make the text bigger",
        language="en-IN",
        fixture="home",
        accepted_ids={"e2"} if accepted_ids is None else accepted_ids,
        accepted_actions=accepted_actions,
        split="dev",
    )


def test_accepted_tap_counts_correct() -> None:
    assert score(Outcome("next_step", "tap", "e2"), case()) == "correct"


def test_tap_outside_accepted_ids_is_wrong() -> None:
    assert score(Outcome("next_step", "tap", "e9"), case()) == "wrong"


def test_accepted_scroll_counts_correct() -> None:
    scroll_ok = case(accepted_actions=("scroll",))
    # Any scroll is accepted when the case accepts the scroll action, whatever element it names.
    assert score(Outcome("next_step", "scroll", "e7"), scroll_ok) == "correct"
    assert score(Outcome("next_step", "tap", "e2"), scroll_ok) == "correct"


def test_needless_scroll_is_wrong() -> None:
    # The accepted id is only accepted as a tap: a scroll on it is a needless scroll.
    assert score(Outcome("next_step", "scroll", "e2"), case()) == "wrong"


def test_accepted_go_back_counts_correct() -> None:
    back_ok = case(accepted_actions=("go_back",))
    assert score(Outcome("next_step", "go_back", "e1"), back_ok) == "correct"


def test_wrong_is_never_not_sure() -> None:
    # Every next_step outside the accepted answers is wrong, whatever its action.
    for action in ("tap", "type", "scroll", "go_back", "none", None):
        assert score(Outcome("next_step", action, "e9"), case()) == "wrong"
    # A next_step without an element or action is still a step the person would follow.
    assert score(Outcome("next_step", None, None), case()) == "wrong"


@pytest.mark.parametrize("status", ["need_user", "cannot_see", None])
def test_abstentions_are_not_sure(status: str | None) -> None:
    assert score(Outcome(status, None, None), case()) == "not_sure"


def test_no_decision_is_not_sure() -> None:
    assert score(Outcome(None), case()) == "not_sure"


def test_false_task_done_is_wrong() -> None:
    # "Done" said on a screen where the task is not done is confident and wrong.
    assert score(Outcome("task_done", "none", "e1"), case()) == "wrong"


def test_accepted_task_done_counts_correct() -> None:
    assert score(Outcome("task_done", "none", "e1"), case(accepted_actions=("task_done",))) == (
        "correct"
    )


def test_clopper_pearson_zero_of_88() -> None:
    low, high = clopper_pearson(0, 88)
    assert low == 0.0
    assert high == pytest.approx(0.041, abs=0.0005)
    # The closed form for k = 0: 1 - (alpha/2)^(1/n).
    assert high == pytest.approx(1 - 0.025 ** (1 / 88), abs=1e-9)


def test_clopper_pearson_all_successes_mirrors_zero() -> None:
    low, high = clopper_pearson(88, 88)
    assert high == 1.0
    assert low == pytest.approx(0.025 ** (1 / 88), abs=1e-9)


def test_clopper_pearson_textbook_value() -> None:
    # 5 of 20: the exact 95% interval is (0.0866, 0.4910).
    low, high = clopper_pearson(5, 20)
    assert low == pytest.approx(0.0866, abs=0.0001)
    assert high == pytest.approx(0.4910, abs=0.0001)


def test_clopper_pearson_is_symmetric_and_contains_the_rate() -> None:
    for k in range(0, 45):
        low, high = clopper_pearson(k, 44)
        assert low <= k / 44 <= high
        mirror_low, mirror_high = clopper_pearson(44 - k, 44)
        assert low == pytest.approx(1 - mirror_high, abs=1e-9)
        assert high == pytest.approx(1 - mirror_low, abs=1e-9)


@pytest.mark.parametrize(("k", "n"), [(0, 0), (-1, 10), (11, 10)])
def test_clopper_pearson_rejects_bad_counts(k: int, n: int) -> None:
    with pytest.raises(ValueError):
        clopper_pearson(k, n)


def test_nearest_rank_percentiles() -> None:
    values = [float(v) for v in range(1, 11)]  # 1..10
    assert nearest_rank(values, 0.5) == 5.0
    assert nearest_rank(values, 0.9) == 9.0
    assert nearest_rank(list(reversed(values)), 0.9) == 9.0
    assert nearest_rank([3.0], 0.9) == 3.0
    assert math.isnan(nearest_rank([], 0.5))


def test_tally_counts_per_case_and_total() -> None:
    a = case()
    b = Case(
        id="CY",
        goal="Turn on Bluetooth",
        language="en-IN",
        fixture="home",
        accepted_ids={"e5"},
        accepted_actions=(),
        split="dev",
    )
    outcomes = [
        (a, Outcome("next_step", "tap", "e2")),
        (a, Outcome("next_step", "tap", "e3")),
        (b, Outcome("need_user")),
        (b, Outcome("next_step", "tap", "e5")),
    ]
    per_case, total = tally(outcomes)
    assert per_case["CX"] == {"correct": 1, "wrong": 1, "not_sure": 0}
    assert per_case["CY"] == {"correct": 1, "wrong": 0, "not_sure": 1}
    assert total == {"correct": 2, "wrong": 1, "not_sure": 1}
