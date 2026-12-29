"""Scoring of one planner decision against a case's fixed accepted answers, and the statistics.

Definitions (plan, Global Constraints; spec 6.8 and 12.9):

- **correct**: a `next_step` that is an accepted answer: its action is one the case accepts for
  any element (such as any scroll on a long list, or any go back), or it taps an accepted id.
- **wrong**: any other `next_step`, a needless scroll included. A wrong is never not sure.
  Also a `task_done` on a case that does not accept it: telling the person "done" when it is
  not is a confident wrong answer (builder's call; stricter than the scratch scripts, which
  counted it as asking for help, and reported separately so runs stay comparable).
- **not sure**: `need_user`, `cannot_see`, "I can't see it" (a `need_user` line) or no step.

Nothing here imports `nativeguide`.
"""

from __future__ import annotations

import math
from collections.abc import Callable, Iterable, Sequence
from dataclasses import dataclass
from typing import TYPE_CHECKING, Literal

if TYPE_CHECKING:
    from scorecard.cases import Case

Score = Literal["correct", "wrong", "not_sure"]
SCORES: tuple[Score, ...] = ("wrong", "correct", "not_sure")


@dataclass(frozen=True)
class Outcome:
    """What the planner decided for one case: a decision's status, action and element id.

    `status` None means no decision at all (the guards rejected every reply, or the planner
    gave up); the person then hears the fixed "I'm not sure" line.
    """

    status: str | None
    action: str | None = None
    element_id: str | None = None


def score(decision: Outcome, case: Case) -> Score:
    """Score one decision against the case's accepted answers."""
    if decision.status == "next_step":
        if decision.action is not None and decision.action in case.accepted_actions:
            return "correct"
        if decision.action == "tap" and decision.element_id in case.accepted_ids:
            return "correct"
        return "wrong"
    if decision.status == "task_done":
        return "correct" if "task_done" in case.accepted_actions else "wrong"
    return "not_sure"


def tally(
    outcomes: Iterable[tuple[Case, Outcome]],
) -> tuple[dict[str, dict[Score, int]], dict[Score, int]]:
    """Counts of each score per case id (in first-seen order) and in total."""
    per_case: dict[str, dict[Score, int]] = {}
    total: dict[Score, int] = {"correct": 0, "wrong": 0, "not_sure": 0}
    for case, outcome in outcomes:
        counts = per_case.setdefault(case.id, {"correct": 0, "wrong": 0, "not_sure": 0})
        result = score(outcome, case)
        counts[result] += 1
        total[result] += 1
    return per_case, total


def clopper_pearson(k: int, n: int, confidence: float = 0.95) -> tuple[float, float]:
    """The exact (Clopper–Pearson) interval for k successes in n trials.

    Found by bisection on the binomial tail probabilities, so no statistics package is needed:
    the lower bound is the p where P(X >= k) = alpha/2, the upper the p where P(X <= k) = alpha/2.
    """
    if n <= 0 or k < 0 or k > n:
        raise ValueError("need 0 <= k <= n and n > 0")
    alpha = 1.0 - confidence
    low = 0.0 if k == 0 else _bisect(lambda p: _upper_tail(k, n, p) - alpha / 2, increasing=True)
    high = 1.0 if k == n else _bisect(lambda p: _lower_tail(k, n, p) - alpha / 2, increasing=False)
    return low, high


def nearest_rank(values: Sequence[float], q: float) -> float:
    """The nearest-rank q-quantile (the ceil(q*n)-th smallest value); NaN when empty."""
    if not values:
        return math.nan
    ordered = sorted(values)
    rank = max(1, math.ceil(q * len(ordered)))
    return ordered[rank - 1]


def _log_pmf(i: int, n: int, p: float) -> float:
    return (
        math.lgamma(n + 1)
        - math.lgamma(i + 1)
        - math.lgamma(n - i + 1)
        + i * math.log(p)
        + (n - i) * math.log1p(-p)
    )


def _lower_tail(k: int, n: int, p: float) -> float:
    """P(X <= k) for X ~ Binomial(n, p), 0 < p < 1."""
    return min(1.0, sum(math.exp(_log_pmf(i, n, p)) for i in range(0, k + 1)))


def _upper_tail(k: int, n: int, p: float) -> float:
    """P(X >= k) for X ~ Binomial(n, p), 0 < p < 1."""
    return min(1.0, sum(math.exp(_log_pmf(i, n, p)) for i in range(k, n + 1)))


def _bisect(f: Callable[[float], float], increasing: bool) -> float:
    """The root of a monotone f on (0, 1), to well below 1e-12."""
    lo, hi = 1e-15, 1.0 - 1e-15
    for _ in range(200):
        mid = (lo + hi) / 2
        value = f(mid)
        if (value < 0) == increasing:
            lo = mid
        else:
            hi = mid
    return (lo + hi) / 2
