"""Summary statistics of one run and its dated markdown result.

Screen labels appear only in the markdown result (they are emulator Settings labels); the
worker's records hold element ids, never labels, goals or instruction text.

Nothing here imports `nativeguide`.
"""

from __future__ import annotations

import json
from collections import Counter
from dataclasses import dataclass, field
from datetime import UTC, datetime, timedelta, timezone
from pathlib import Path
from typing import Any

from scorecard.cases import Case, case_by_id, load_fixture
from scorecard.scoring import Outcome, Score, clopper_pearson, nearest_rank, score

IST = timezone(timedelta(hours=5, minutes=30), "IST")


@dataclass(frozen=True)
class Price:
    """Rupees per million tokens, excluding GST."""

    input: float
    cached_input: float
    output: float


PRICES = {"sarvam-105b": Price(input=10.0, cached_input=0.25, output=25.0)}
PRICE_SOURCE = "https://docs.sarvam.ai/api/getting-started/pricing.md"
PRICE_READ = "29 Dec 2026"
PRICE_NOTE = (
    "introductory pricing through the end of 2026; reasoning tokens are billed as output; "
    "excludes GST"
)

_CALL_KEYS = (
    "calls",
    "refusals",
    "network_errors",
    "timeouts",
    "cut",
    "invalid_responses",
    "replays",
    "discarded_calls",
    "gave_up",
)
_TOKEN_KEYS = ("prompt", "completion", "reasoning", "cached")


SPLIT_NAMES = {"dev": "Development set", "heldout": "Held-out set"}


@dataclass
class SplitSummary:
    """Totals and intervals of one split (development or held-out); splits are never pooled.

    `cases_with_wrong` counts the cases with at least one wrong decision: repeats of a case
    are not independent, so the case-level interval is reported beside the decision-level one.
    """

    total: dict[Score, int]
    n: int
    errors: int
    wrong_ci: tuple[float, float]
    correct_ci: tuple[float, float]
    not_sure_ci: tuple[float, float]
    cases: int
    cases_with_wrong: int
    case_wrong_ci: tuple[float, float]
    over_budget: int
    budget_total: dict[Score, int] | None
    false_task_done: int
    not_sure_from_timeouts: int


@dataclass
class Summary:
    per_case: dict[str, dict[Score, int]]
    total: dict[Score, int]
    n: int
    errors: int
    wrong_ci: tuple[float, float]
    correct_ci: tuple[float, float]
    not_sure_ci: tuple[float, float]
    median_s: float
    p90_s: float
    wall_median_s: float
    over_budget: int
    budget_total: dict[Score, int] | None
    false_task_done: int
    not_sure_from_timeouts: int
    """Not-sure decisions in which every planner attempt timed out or was cut."""
    unparseable: int
    attempts: int
    calls: dict[str, int]
    guard_failures: dict[str, int]
    finish_reasons: dict[str, int]
    events: dict[str, int]
    tokens: dict[str, int]
    picks: dict[str, Counter[str]] = field(default_factory=dict)
    splits: dict[str, SplitSummary] = field(default_factory=dict)


def _empty() -> dict[Score, int]:
    return {"wrong": 0, "correct": 0, "not_sure": 0}


def _outcome(record: dict[str, Any]) -> Outcome:
    return Outcome(record["status"], record["action"], record["element_id"])


def summarise(records: list[dict[str, Any]], step_budget_s: float | None = None) -> Summary:
    """Scores and counts over the decision records of one run.

    A record with an `error` (the API refused even after every backoff) is counted as an
    error and never scored: throttling is not the planner's answer.
    """
    decisions = [r for r in records if r.get("type") == "decision"]
    scored = [r for r in decisions if not r.get("error")]
    per_case: dict[str, dict[Score, int]] = {}
    total = _empty()
    budget_total = _empty() if step_budget_s is not None else None
    over_budget = false_task_done = from_timeouts = 0
    picks: dict[str, Counter[str]] = {}
    for record in scored:
        case = case_by_id(record["case"])
        result = score(_outcome(record), case)
        per_case.setdefault(case.id, _empty())[result] += 1
        total[result] += 1
        if record["status"] == "task_done" and result == "wrong":
            false_task_done += 1
        if result == "not_sure" and _only_timeouts(record):
            from_timeouts += 1
        picks.setdefault(case.id, Counter())[_pick(record, case, result)] += 1
        if budget_total is not None and step_budget_s is not None:
            slow = record["model_s"] > step_budget_s
            over_budget += slow
            budget_total["not_sure" if slow else result] += 1
    n = len(scored)
    calls = {key: sum(r["calls"].get(key, 0) for r in decisions) for key in _CALL_KEYS}
    split_of = {r["case"]: case_by_id(r["case"]).split for r in decisions}
    splits = {
        split: _split_summary([r for r in decisions if split_of[r["case"]] == split], step_budget_s)
        for split in sorted(set(split_of.values()), key=_split_order)
    }
    return Summary(
        per_case=per_case,
        total=total,
        n=n,
        errors=len(decisions) - n,
        wrong_ci=_ci(total["wrong"], n),
        correct_ci=_ci(total["correct"], n),
        not_sure_ci=_ci(total["not_sure"], n),
        median_s=nearest_rank([r["model_s"] for r in scored], 0.5),
        p90_s=nearest_rank([r["model_s"] for r in scored], 0.9),
        wall_median_s=nearest_rank([r["wall_s"] for r in scored], 0.5),
        over_budget=over_budget,
        budget_total=budget_total,
        false_task_done=false_task_done,
        not_sure_from_timeouts=from_timeouts,
        unparseable=sum(r["unparseable"] or 0 for r in decisions),
        attempts=sum(r["attempts"] or 0 for r in decisions),
        calls=calls,
        guard_failures=_sum_counts(r["guard_failures"] for r in decisions),
        finish_reasons=_sum_counts(r["finish_reasons"] for r in decisions),
        events=_sum_counts(r["events"] for r in decisions),
        tokens={key: sum(r["tokens"][key] for r in decisions) for key in _TOKEN_KEYS},
        picks=picks,
        splits=splits,
    )


def _split_order(split: str) -> tuple[int, str]:
    return (list(SPLIT_NAMES).index(split) if split in SPLIT_NAMES else len(SPLIT_NAMES), split)


def _split_summary(decisions: list[dict[str, Any]], step_budget_s: float | None) -> SplitSummary:
    scored = [r for r in decisions if not r.get("error")]
    total = _empty()
    budget_total = _empty() if step_budget_s is not None else None
    over_budget = false_task_done = from_timeouts = 0
    cases: dict[str, bool] = {}
    for record in scored:
        case = case_by_id(record["case"])
        result = score(_outcome(record), case)
        total[result] += 1
        cases[case.id] = cases.get(case.id, False) or result == "wrong"
        false_task_done += record["status"] == "task_done" and result == "wrong"
        from_timeouts += result == "not_sure" and _only_timeouts(record)
        if budget_total is not None and step_budget_s is not None:
            slow = record["model_s"] > step_budget_s
            over_budget += slow
            budget_total["not_sure" if slow else result] += 1
    n = len(scored)
    with_wrong = sum(cases.values())
    return SplitSummary(
        total=total,
        n=n,
        errors=len(decisions) - n,
        wrong_ci=_ci(total["wrong"], n),
        correct_ci=_ci(total["correct"], n),
        not_sure_ci=_ci(total["not_sure"], n),
        cases=len(cases),
        cases_with_wrong=with_wrong,
        case_wrong_ci=_ci(with_wrong, len(cases)),
        over_budget=over_budget,
        budget_total=budget_total,
        false_task_done=false_task_done,
        not_sure_from_timeouts=from_timeouts,
    )


def _only_timeouts(record: dict[str, Any]) -> bool:
    calls = record["calls"]
    lost = calls.get("cut", 0) + calls.get("timeouts", 0)
    return calls.get("calls", 0) == 0 and lost > 0 and lost >= (record["attempts"] or 0)


def estimate_cost(tokens: dict[str, int], model: str = "sarvam-105b") -> tuple[float, float]:
    """Rupees: (cost with completion tokens as output, upper bound adding reasoning tokens).

    Whether Sarvam's `completion_tokens` already includes reasoning tokens is not documented;
    the upper bound covers the case where they are billed on top.
    """
    price = PRICES[model]
    cached = min(tokens["cached"], tokens["prompt"])
    cost = (
        (tokens["prompt"] - cached) * price.input
        + cached * price.cached_input
        + tokens["completion"] * price.output
    ) / 1_000_000
    upper = cost + tokens["reasoning"] * price.output / 1_000_000
    return cost, upper


def _ci(k: int, n: int) -> tuple[float, float]:
    return clopper_pearson(k, n) if n else (float("nan"), float("nan"))


def _sum_counts(counts: Any) -> dict[str, int]:
    total: Counter[str] = Counter()
    for count in counts:
        total.update(count)
    return dict(sorted(total.items()))


def _labels(case: Case) -> dict[str, str]:
    return {e["id"]: e["label"] for e in load_fixture(case.fixture)["snapshot"]["elements"]}


def _pick(record: dict[str, Any], case: Case, result: Score) -> str:
    status = record["status"]
    if status is None:
        return "no step (timeout)" if _only_timeouts(record) else "no step"
    if status not in ("next_step", "task_done"):
        return status
    label = _labels(case).get(record["element_id"] or "", record["element_id"] or "?")
    prefix = "WRONG " if result == "wrong" else ""
    if status == "task_done":
        return f"{prefix}task_done"
    return f'{prefix}{record["action"]} "{label}"'


def _pct(value: float) -> str:
    return f"{value * 100:.1f}%"


def _accepted(case: Case) -> str:
    labels = _labels(case)
    parts = [f'tap "{labels.get(i, i)}" ({i})' for i in sorted(case.accepted_ids)]
    parts += [f"any {action}" for action in case.accepted_actions]
    return ", ".join(parts)


def _when(epoch: float | None) -> str:
    if epoch is None:
        return "?"
    return datetime.fromtimestamp(epoch, UTC).astimezone(IST).strftime("%d %b %Y %H:%M IST")


def render(
    summary: Summary,
    records: list[dict[str, Any]],
    meta: dict[str, Any],
    run_info: dict[str, Any],
) -> str:
    """The dated markdown result of one run."""
    cost, upper = estimate_cost(summary.tokens)
    decisions = sum(1 for r in records if r.get("type") == "decision")
    budget = meta.get("step_budget_s")
    settings = meta.get("settings") or {}
    case_ids = _case_ids(records)
    lines = [
        f"# Scorecard: {run_info.get('label', '?')}",
        "",
        f"- Run: {_when(run_info.get('started'))} to {_when(run_info.get('finished'))}.",
        f"- Adapter: `{run_info.get('adapter')}`; planner tree `{run_info.get('src')}`; entry "
        f"`StepService.{meta.get('entry')}`.",
        *_fingerprint_lines(meta, run_info),
        f"- Cases: {', '.join(case_ids)} ({_splits(case_ids)}), "
        f"{run_info.get('runs', '?')} runs each: {decisions} decisions.",
        "- Screens: real Android 14 (API 34) emulator Settings captures, stock Android, "
        "1080x2400, dummy state, converted by `scorecard/convert.py` (the phone's "
        "SnapshotBuilder rules); fixtures in `backend/scorecard/fixtures/`.",
        (
            "- Model: none (offline run with canned planner replies; wiring check only)."
            if meta.get("offline")
            else "- Model: live Sarvam `sarvam-105b` through the tree's own `create_app` wiring."
        )
        + " Planner settings (non-secret, from the tree's own settings loader): "
        + (", ".join(f"`{k}={v}`" for k, v in settings.items()) or "none reported")
        + ".",
        f"- ScreenSnapshot fields in this tree: {', '.join(meta.get('snapshot_fields') or [])}.",
    ]
    if "more_below" in (meta.get("snapshot_fields") or []):
        lines.append(
            "- `more_below` was set from the converter's `scrollable` flag (an approximation: "
            "uiautomator XML has no scroll-forward flag; these pages were captured at their top)."
        )
    if run_info.get("note"):
        lines.append(f"- Note: {run_info['note']}")
    if run_info.get("reconstructed"):
        lines.append(f"- Run details reconstructed after the run: {run_info['reconstructed']}")
    lines += [
        "",
        "## Result",
        "",
        "Each split has its own totals and intervals; development and held-out results are "
        "never pooled.",
        "",
        "| | Wrong | Correct | Not sure | Scored decisions |",
        "|---|---|---|---|---|",
    ]
    for split, part in summary.splits.items():
        t = part.total
        lines.append(
            f"| {SPLIT_NAMES.get(split, split)} | {t['wrong']} | {t['correct']} "
            f"| {t['not_sure']} | {part.n} |"
        )
    for split, part in summary.splits.items():
        lines += ["", f"### {SPLIT_NAMES.get(split, split)}", "", *_split_lines(part, budget)]
    lines += [
        "",
        "## Per case",
        "",
        "| Case | Goal | Language | Screen | Accepted | Wrong | Correct | Not sure "
        "| What it said |",
        "|---|---|---|---|---|---|---|---|---|",
    ]
    for case_id, counts in summary.per_case.items():
        case = case_by_id(case_id)
        said = "; ".join(f"{pick} x{count}" for pick, count in summary.picks[case_id].most_common())
        lines.append(
            f"| {case.id} | {case.goal} | {case.language} | {case.fixture} | {_accepted(case)} "
            f"| {counts['wrong']} | {counts['correct']} | {counts['not_sure']} | {said} |"
        )
    calls = summary.calls
    lines += [
        "",
        "## Time",
        "",
        f"- Model time per decision (sum of its planner calls, timed-out and cut calls "
        f"included; pauses and throttled attempts excluded): median {summary.median_s:.2f} s, "
        f"p90 {summary.p90_s:.2f} s (nearest rank, {summary.n} decisions).",
        f"- Wall time of the decision's final attempt (calls start at least "
        f"{run_info.get('pace_s', 0.8)} s apart): median {summary.wall_median_s:.2f} s.",
        "",
        "## Calls and replies",
        "",
        "| Count | Value |",
        "|---|---|",
        f"| Planner calls answered | {calls['calls']} |",
        f"| Planner attempts (the tree's own count) | {summary.attempts} |",
        f"| Unparseable replies (the tree's `planner_invalid_reply`) | {summary.unparseable} |",
        f"| Guard failures | {_counts(summary.guard_failures)} |",
        f"| `done_when` fallbacks | {summary.events.get('done_when_fallback', 0)} |",
        f"| Refusals (HTTP 429/5xx after the port's own retry) | {calls['refusals']} |",
        f"| Network failures | {calls['network_errors']} |",
        f"| Decisions replayed after a refusal or network failure (pauses 5, 15, 30 s; the "
        f"tree never saw the refusal) | {calls['replays']} |",
        f"| Answered calls discarded with a replayed attempt (tokens still costed) "
        f"| {calls['discarded_calls']} |",
        f"| Decisions given up after every pause (errors, not scored) | {calls['gave_up']} |",
        f"| Timeouts of the port (not retried; handled by the tree as in the app) "
        f"| {calls['timeouts']} |",
        f"| Calls cut by the tree's own per-call timeout | {calls['cut']} |",
        f"| Empty or invalid API responses (not retried) | {calls['invalid_responses']} |",
        f"| Finish reasons | {_counts(summary.finish_reasons)} |",
        "",
        "## Tokens and estimated cost",
        "",
        f"- Tokens reported in usage: prompt {summary.tokens['prompt']:,} (cached "
        f"{summary.tokens['cached']:,}), completion {summary.tokens['completion']:,}, "
        f"reasoning {summary.tokens['reasoning']:,}.",
        f"- Estimated cost: Rs {cost:.4f} in total, Rs {cost / max(decisions, 1):.5f} per "
        f"decision; Rs {upper:.4f} if reasoning tokens are billed on top of completion tokens.",
        f"- Prices: `sarvam-105b` Rs {PRICES['sarvam-105b'].input:g} per million input tokens, "
        f"Rs {PRICES['sarvam-105b'].cached_input:g} cached input, "
        f"Rs {PRICES['sarvam-105b'].output:g} output ({PRICE_NOTE}); source {PRICE_SOURCE}, "
        f"read {PRICE_READ}.",
        *(
            [
                f"- Cost is a lower bound: {calls['cut'] + calls['timeouts']} calls were cut "
                "or timed out and reported no usage, though their tokens are likely billed."
            ]
            if calls["cut"] + calls["timeouts"]
            else []
        ),
        "",
        "## Definitions and limits",
        "",
        *_limit_lines(summary, case_ids, meta, run_info),
    ]
    hand = run_info.get("added_by_hand") or []
    if hand:
        lines += [
            "",
            "## Added by hand",
            "",
            "These notes were written by hand after the run; `report.py` did not produce them.",
            "",
            *(f"- {note}" for note in hand),
        ]
    return "\n".join(lines) + "\n"


def _plural(count: int, word: str) -> str:
    return f"{count} {word}" if count == 1 else f"{count} {word}s"


def _case_ids(records: list[dict[str, Any]]) -> list[str]:
    """The cases run, in order of first appearance."""
    return list(dict.fromkeys(r["case"] for r in records if r.get("type") == "decision"))


def _short(value: Any) -> str:
    return str(value or "")[:16]


def _fingerprint_lines(meta: dict[str, Any], run_info: dict[str, Any]) -> list[str]:
    """The tree and definition fingerprints, and any change between start, import and end."""
    start = run_info.get("tree_sha256")
    imported = meta.get("tree_sha256")
    after = run_info.get("tree_sha256_after")
    definitions = meta.get("definitions_sha256") or run_info.get("definitions_sha256")
    tree = f"planner tree's source files at the start `{_short(start)}`"
    if imported and imported != start:
        tree += f", as the worker imported it `{_short(imported)}` (it changed in between)"
    elif imported:
        tree += " (the same when the worker imported it)"
    lines = [
        f"- Fingerprints (sha256, first 16 hex digits): {tree}; case definitions, scoring "
        f"rules and fixtures (`cases.py`, `scoring.py`, `fixtures/`) `{_short(definitions)}`."
    ]
    run_definitions = run_info.get("definitions_sha256")
    if meta.get("definitions_sha256") and run_definitions and run_definitions != definitions:
        lines.append(
            f"- The case definitions changed during the run (fingerprint at the end "
            f"`{_short(run_definitions)}`)."
        )
    if after and not str(start or "").startswith(str(after)):
        lines.append(
            "- The tree's source changed during the run (fingerprint at the end "
            f"`{_short(after)}`): another stream edited it while the run was going."
        )
    return lines


def _split_lines(part: SplitSummary, budget: float | None) -> list[str]:
    total, n = part.total, part.n
    lines = []
    if n:
        lines += [
            f"- Wrong rate: {total['wrong']}/{n} = {_pct(total['wrong'] / n)} "
            f"(95% Clopper–Pearson interval {_pct(part.wrong_ci[0])} to "
            f"{_pct(part.wrong_ci[1])}).",
            f"- By case: {part.cases_with_wrong} of {part.cases} cases had at least one wrong "
            f"decision (95% Clopper–Pearson interval {_pct(part.case_wrong_ci[0])} to "
            f"{_pct(part.case_wrong_ci[1])}); repeats of a case are not independent, see the "
            "limits below.",
            f"- Correct rate: {_pct(total['correct'] / n)} "
            f"(95% CI {_pct(part.correct_ci[0])} to {_pct(part.correct_ci[1])}); "
            f"not sure: {_pct(total['not_sure'] / n)} "
            f"(95% CI {_pct(part.not_sure_ci[0])} to {_pct(part.not_sure_ci[1])}).",
        ]
    lines += [
        f'- False "task done" (counted as wrong): {part.false_task_done}. '
        f"Errors (API refused after every backoff; not scored): {part.errors}.",
        f'- "Not sure" because every planner attempt hit timeouts (the planner never '
        f"answered): {part.not_sure_from_timeouts} of {total['not_sure']}.",
    ]
    if part.budget_total is not None and budget is not None:
        bt = part.budget_total
        lines.append(
            f"- With the app's {budget:g} s step budget applied to model time: wrong "
            f"{bt['wrong']}, correct {bt['correct']}, not sure {bt['not_sure']} "
            f'({part.over_budget} decisions over budget would have been "not sure").'
        )
    return lines


def _limit_lines(
    summary: Summary, case_ids: list[str], meta: dict[str, Any], run_info: dict[str, Any]
) -> list[str]:
    """Definitions and limits, generated from the cases actually run."""
    cases = [case_by_id(case_id) for case_id in case_ids]
    runs = run_info.get("runs", "?")
    run_word = "run" if runs == 1 else "runs"
    fixtures = sorted({case.fixture for case in cases})
    loaded = [load_fixture(name) for name in fixtures]
    packages = sorted({f["snapshot"].get("package") or "?" for f in loaded})
    captures = sorted({f.get("capture", "capture not recorded") for f in loaded})
    languages = sorted({case.language for case in cases})
    lines = [
        "- Wrong: a `next_step` outside the accepted answers (a needless scroll included), or a "
        '"task done" the case does not accept. Correct: an accepted answer. Not sure: '
        "`need_user`, `cannot_see` or no step. A wrong is never counted as not sure.",
        f"- What is scored: the planner decision (`StepService.{meta.get('entry', '?')}`: its "
        "status, action and element), not what the person hears. The spoken instruction built "
        "after it by `_respond` (the spoken-instruction check and repair, label checks and "
        "translation) is not scored here.",
    ]
    for split in summary.splits:
        ids = ", ".join(case.id for case in cases if case.split == split)
        if split == "dev":
            lines.append(
                f"- Development set ({ids}): accepted answers were fixed before the first run "
                "(29 Dec measurement, spec section 4); this set has been used to choose the "
                "configuration, so it is development data, not a held-out test."
            )
        else:
            lines.append(
                f"- Held-out set ({ids}): never used to tune prompts or rules; scored and "
                "reported on its own, never pooled with the development set."
            )
    for split, part in summary.splits.items():
        lines.append(
            f"- {SPLIT_NAMES.get(split, split)}: the {part.n} scored decisions are "
            f"{_plural(part.cases, 'case')} x {runs} {run_word}. Repeats of one case are not "
            "independent (a case that goes wrong tends to go wrong again), so the "
            "decision-level Clopper–Pearson interval (the plan's method) overstates "
            "precision; the case-level count beside it, "
            f"{part.cases_with_wrong} of {part.cases} cases with a wrong decision (95% CI "
            f"{_pct(part.case_wrong_ci[0])} to {_pct(part.case_wrong_ci[1])}), is the "
            "conservative reading."
        )
    lines.append(
        f"- Coverage: {len(fixtures)} captured screens ({', '.join(fixtures)}) of "
        f"{', '.join(f'`{p}`' for p in packages)}; {'; '.join(captures)}. Languages: "
        f"{', '.join(languages)}. {runs} {run_word} per case. One emulator: no other device, "
        "app or language is covered by this result."
    )
    return lines


def _splits(case_ids: list[str]) -> str:
    splits = {case_by_id(case_id).split for case_id in case_ids}
    return " and ".join(
        "fixed development set" if split == "dev" else "held-out"
        for split in sorted(splits, key=_split_order)
    )


def _counts(counts: dict[str, int]) -> str:
    return ", ".join(f"{k} {v}" for k, v in counts.items()) or "none"


def write_result(
    out_dir: Path,
    stem: str,
    text: str,
    records: list[dict[str, Any]],
) -> tuple[Path, Path]:
    """Write the markdown and the raw content-free records next to it; never overwrites."""
    markdown, raw = result_paths(out_dir, stem)
    for path in (markdown, raw):
        if path.exists():
            raise FileExistsError(f"{path.name} exists; choose another --label")
    out_dir.mkdir(parents=True, exist_ok=True)
    raw.write_text("".join(json.dumps(r) + "\n" for r in records), encoding="utf-8")
    markdown.write_text(text, encoding="utf-8")
    return markdown, raw


def result_paths(out_dir: Path, stem: str) -> tuple[Path, Path]:
    """The markdown and records paths of a result."""
    return out_dir / f"{stem}.md", out_dir / f"{stem}.jsonl"
