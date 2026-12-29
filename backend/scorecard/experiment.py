"""Compare settings variants run on the same cases (first use: the reasoning cutoff experiment).

`uv run python -m scorecard.experiment --out docs/scorecard/<date>-<name>.md --cutoff C3-ta,...
--title "..." a=<variant a records .jsonl> b=<...> ...` (from backend/).

Each variant is a complete multilingual result (its own .md and .jsonl, run with
`python -m scorecard.multilingual --cases ... --planner-only --override ...`). This renders
one comparison. The recommendation follows the scorecard's rule that a wrong answer is far
worse than "not sure": fewest wrong first, then most correct, then the variant listed first
(the current setting). Nothing here imports `nativeguide`.
"""

from __future__ import annotations

import argparse
import json
import sys
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

from scorecard.cases import case_by_id
from scorecard.multilingual import estimate_text_cost
from scorecard.report import _pick, _short, estimate_cost
from scorecard.scoring import Outcome, Score, nearest_rank, score

RAN_OUT_EVENTS = (
    "step_budget_exceeded",
    "planner_retry_skipped",
    "planner_call_timed_out",
    "language_repair_skipped",
    "language_repair_timed_out",
)
"""Events that mean the step's time ran short (the tree logs planner_retry_skipped only when
too little time is left)."""


@dataclass
class VariantRow:
    label: str
    settings: dict[str, Any]
    overrides: dict[str, str]
    total: dict[Score, int]
    cutoff: dict[Score, int]
    control: dict[Score, int]
    median_s: float
    p90_s: float
    wall_median_s: float
    wall_p90_s: float
    ran_out: int
    over_budget_wall: int
    length: int
    wrong: list[str]
    cost: float
    cost_upper: float
    tree: str
    tree_changed: bool
    per_case: dict[str, dict[Score, int]] = field(default_factory=dict)


def _empty() -> dict[Score, int]:
    return {"wrong": 0, "correct": 0, "not_sure": 0}


def compare(records: list[dict[str, Any]], cutoff_ids: set[str]) -> VariantRow:
    """One variant's scores, times, time-outs, `length` replies, wrong answers and cost."""
    meta = next((r for r in records if r.get("type") == "meta"), {})
    run = next((r for r in records if r.get("type") == "run"), {})
    budget = float(meta.get("step_budget_s") or 28.0)
    decisions = [r for r in records if r.get("type") == "decision" and not r.get("error")]
    total, cutoff, control = _empty(), _empty(), _empty()
    per_case: dict[str, dict[Score, int]] = {}
    wrong = []
    tokens = {"prompt": 0, "completion": 0, "reasoning": 0, "cached": 0}
    for record in decisions:
        base = case_by_id(record["base_case"])
        result = score(Outcome(record["status"], record["action"], record["element_id"]), base)
        total[result] += 1
        (cutoff if record["case"] in cutoff_ids else control)[result] += 1
        per_case.setdefault(record["case"], _empty())[result] += 1
        if result == "wrong":
            wrong.append(f"{record['case']} run {record['run']}: {_pick(record, base, result)}")
        for key in tokens:
            tokens[key] += record["tokens"][key]
    cost, upper = estimate_cost(tokens)
    text_cost = sum(estimate_text_cost(run.get("usage") or {}).values())
    model = [r["model_s"] for r in decisions]
    wall = [r["wall_s"] for r in decisions]
    start, after = run.get("tree_sha256"), run.get("tree_sha256_after")
    return VariantRow(
        label=str(run.get("label", "?")),
        settings=dict(meta.get("settings") or {}),
        overrides=dict(run.get("overrides") or {}),
        total=total,
        cutoff=cutoff,
        control=control,
        median_s=nearest_rank(model, 0.5),
        p90_s=nearest_rank(model, 0.9),
        wall_median_s=nearest_rank(wall, 0.5),
        wall_p90_s=nearest_rank(wall, 0.9),
        ran_out=sum(any(r["events"].get(e) for e in RAN_OUT_EVENTS) for r in decisions),
        over_budget_wall=sum(r["wall_s"] > budget for r in decisions),
        length=sum(r["finish_reasons"].get("length", 0) for r in decisions),
        wrong=wrong,
        cost=cost + text_cost,
        cost_upper=upper + text_cost,
        tree=_short(start),
        tree_changed=bool(after) and not str(start or "").startswith(str(after)),
        per_case=per_case,
    )


def recommend(rows: dict[str, VariantRow]) -> str:
    """Fewest wrong, then most correct, then the first listed (the current setting)."""
    order = list(rows)
    return min(
        order, key=lambda k: (rows[k].total["wrong"], -rows[k].total["correct"], order.index(k))
    )


def _counts(c: dict[Score, int]) -> str:
    return f"{c['correct']}/{c['wrong']}/{c['not_sure']}"


def render_comparison(
    variants: dict[str, list[dict[str, Any]]],
    cutoff_ids: set[str],
    title: str,
    notes: list[str] | None = None,
    sources: dict[str, str] | None = None,
) -> str:
    rows = {name: compare(records, cutoff_ids) for name, records in variants.items()}
    best = recommend(rows)
    first = next(iter(rows))
    lines = [f"# {title}", ""]
    lines += [f"- {note}" for note in notes or []]
    lines += [
        f"- Cutoff set (cases that hit the reasoning cutoff before): "
        f"{', '.join(sorted(cutoff_ids))}. Control set: the other cases run.",
        "",
        "## Variants",
        "",
        "| Variant | Settings changed | Correct | Wrong | Not sure | Cutoff set c/w/n "
        "| Control set c/w/n | Model s median / p90 | Wall s median / p90 | Time ran short "
        "| Wall > step budget | `length` replies | Est. Rs (upper) |",
        "|---|---|---|---|---|---|---|---|---|---|---|---|---|",
    ]
    for name, row in rows.items():
        changed = ", ".join(f"`{k}={v}`" for k, v in row.overrides.items()) or "none (current)"
        t = row.total
        lines.append(
            f"| {name} | {changed} | {t['correct']} | {t['wrong']} | {t['not_sure']} "
            f"| {_counts(row.cutoff)} | {_counts(row.control)} "
            f"| {row.median_s:.2f} / {row.p90_s:.2f} | {row.wall_median_s:.2f} / "
            f"{row.wall_p90_s:.2f} | {row.ran_out} | {row.over_budget_wall} | {row.length} "
            f"| {row.cost:.2f} ({row.cost_upper:.2f}) |"
        )
    total_cost = sum(row.cost_upper for row in rows.values())
    lines += [
        "",
        f"- Estimated cost of all variants: Rs {total_cost:.2f} (upper bound: reasoning tokens "
        "billed on top of completion; calls cut by a timeout report no usage and are not "
        "counted).",
        "",
        "## Wrong answers",
        "",
    ]
    any_wrong = False
    for name, row in rows.items():
        for item in row.wrong:
            lines.append(f"- {name}: {item}")
            any_wrong = True
    if not any_wrong:
        lines.append("- None in any variant.")
    case_ids = sorted({case for row in rows.values() for case in row.per_case})
    lines += [
        "",
        "## Per case (correct/wrong/not sure)",
        "",
        "| Case | Set | " + " | ".join(rows) + " |",
        "|---|---|" + "---|" * len(rows),
    ]
    for case in case_ids:
        cells = [_counts(row.per_case.get(case, _empty())) for row in rows.values()]
        kind = "cutoff" if case in cutoff_ids else "control"
        lines.append(f"| {case} | {kind} | " + " | ".join(cells) + " |")
    lines += ["", "## Runs", ""]
    for name, row in rows.items():
        settings = ", ".join(f"`{k}={v}`" for k, v in row.settings.items())
        source = (sources or {}).get(name, "")
        changed = " (the tree changed during this run)" if row.tree_changed else ""
        lines.append(
            f"- {name}: `{row.label}` {source}; tree `{row.tree}`{changed}; planner settings "
            f"used: {settings}."
        )
    reason = (
        "it keeps the current setting: no other variant has fewer wrong answers and more "
        "correct ones"
        if best == first
        else f"no more wrong answers than any other variant and the most correct "
        f"({rows[best].total['correct']} against {rows[first].total['correct']} for {first})"
    )
    lines += [
        "",
        "## Recommendation",
        "",
        f"Recommendation: {best}: {reason}. Rule: fewest wrong first (a wrong answer is far worse "
        'than "not sure"), then most correct, then the current setting.',
        "",
        "## Definitions and limits",
        "",
        "- Wrong, correct, not sure: as in the scorecard (the planner decision against the base "
        "case's accepted answers). Model time: the decision's planner calls. Wall time: the "
        "whole decision, including the spoken-instruction path.",
        f"- Time ran short: a decision with any of {', '.join(f'`{e}`' for e in RAN_OUT_EVENTS)}"
        ". Wall > step budget: wall time over the 28 s step budget.",
        "- Few runs per case: differences of one or two decisions are within run-to-run noise. "
        "Repeats are not independent. Inputs are synthetic; native-speaker review pending.",
    ]
    return "\n".join(lines) + "\n"


def write_comparison(path: Path, text: str) -> None:
    """Write the comparison; never overwrites."""
    if path.exists():
        raise FileExistsError(f"{path.name} exists; choose another --out")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="python -m scorecard.experiment")
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--cutoff", required=True, help="case ids of the cutoff set")
    parser.add_argument("--title", required=True)
    parser.add_argument("--note", action="append", default=[])
    parser.add_argument("variants", nargs="+", help="name=records.jsonl, current setting first")
    args = parser.parse_args(argv)
    variants, sources = {}, {}
    for item in args.variants:
        name, _, path = item.partition("=")
        records_path = Path(path)
        variants[name] = [
            json.loads(line)
            for line in records_path.read_text(encoding="utf-8").splitlines()
            if line.strip()
        ]
        sources[name] = f"(`{records_path.name}`)"
    cutoff = {case.strip() for case in args.cutoff.split(",") if case.strip()}
    text = render_comparison(variants, cutoff, args.title, args.note, sources)
    try:
        write_comparison(args.out, text)
    except FileExistsError as exists:
        print(f"experiment: {exists}", file=sys.stderr)
        return 1
    rows = {name: compare(records, cutoff) for name, records in variants.items()}
    for name, row in rows.items():
        t = row.total
        print(
            f"{name}: correct {t['correct']}, wrong {t['wrong']}, not sure {t['not_sure']}; "
            f"median {row.median_s:.2f} s, p90 {row.p90_s:.2f} s; time ran short {row.ran_out}; "
            f"length {row.length}; Rs {row.cost_upper:.2f}"
        )
    print(f"recommendation: {recommend(rows)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
