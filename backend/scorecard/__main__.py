"""`uv run python -m scorecard --adapter legacy|current --runs 4 --label <label>` (from backend/).

Runs the cases on the chosen planner tree in a worker process, prints the per-case and
per-split counts (case ids and numbers only, never labels or goals) and writes the dated
result, `docs/scorecard/<date>-<label>.md`, with the content-free records beside it
(`.jsonl`). An existing result is never overwritten: the run refuses before any API call.

`python -m scorecard --rerender docs/scorecard/<stem>.jsonl` renders the markdown again from
its records (which it never rewrites) with the current renderer.
"""

from __future__ import annotations

import argparse
import json
import sys
import tempfile
import time
from datetime import datetime
from pathlib import Path

from scorecard.cases import CASES
from scorecard.report import (
    IST,
    SPLIT_NAMES,
    Summary,
    estimate_cost,
    render,
    result_paths,
    summarise,
    write_result,
)
from scorecard.runner import (
    BACKEND,
    BASELINE_SRC,
    LIVE_SRC,
    Adapter,
    CurrentAdapter,
    LegacyAdapter,
    definitions_sha256,
    redact_path,
    run_worker,
    tree_sha256,
)
from scorecard.worker import PACE_S

OUT_DIR = BACKEND.parent / "docs" / "scorecard"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="python -m scorecard")
    parser.add_argument("--adapter", choices=["legacy", "current"], default=None)
    parser.add_argument("--src", type=Path, default=None, help="planner tree's source folder")
    parser.add_argument("--entry", choices=["auto", "_plan", "plan_step"], default="auto")
    parser.add_argument("--runs", type=int, default=4)
    parser.add_argument("--cases", default=",".join(c.id for c in CASES))
    parser.add_argument("--label", default=None, help="result file label; default: adapter")
    parser.add_argument("--note", default=None, help="a note for the result header")
    parser.add_argument("--out-dir", type=Path, default=OUT_DIR)
    parser.add_argument("--pace", type=float, default=PACE_S)
    parser.add_argument("--offline", type=Path, default=None, help="canned replies (no API)")
    parser.add_argument("--backoff", default=None, help="replay pauses in s, e.g. 5,15,30")
    parser.add_argument("--rerender", type=Path, default=None, help="records (.jsonl) to render")
    args = parser.parse_args(argv)
    if args.rerender is not None:
        return rerender(args.rerender)
    if args.adapter is None:
        parser.error("--adapter is required (or --rerender)")

    adapter: Adapter
    if args.adapter == "legacy":
        adapter = LegacyAdapter(args.src or BASELINE_SRC)
    else:
        adapter = CurrentAdapter(args.src or LIVE_SRC, entry=args.entry)
    case_ids = [c.strip() for c in args.cases.split(",") if c.strip()]
    label = args.label or adapter.name
    started = time.time()
    stem = f"{datetime.fromtimestamp(started, IST):%Y-%m-%d}-{label}"
    existing = [path for path in result_paths(args.out_dir, stem) if path.exists()]
    if existing:
        print(
            f"scorecard: {existing[0].name} exists; results are never overwritten. "
            "Choose another --label.",
            file=sys.stderr,
        )
        return 1
    sha_before = tree_sha256(adapter.src_path)
    with tempfile.TemporaryDirectory() as scratch:
        code, records = run_worker(
            adapter,
            case_ids,
            args.runs,
            Path(scratch) / "records.jsonl",
            args.pace,
            offline=args.offline,
            backoff=args.backoff,
        )
    finished = time.time()
    meta = next((r for r in records if r.get("type") == "meta"), None)
    aborted = next((r for r in records if r.get("type") == "abort"), None)
    if meta is None or code != 0 or aborted is not None:
        reason = aborted["reason"] if aborted else f"worker exit code {code}"
        print(f"scorecard: run failed ({reason}); no result written", file=sys.stderr)
        return 1

    summary = summarise(records, step_budget_s=meta.get("step_budget_s"))
    run_info = {
        "label": label,
        "adapter": adapter.name,
        "src": redact_path(adapter.src_path),
        "tree_sha256": sha_before,
        "tree_sha256_after": tree_sha256(adapter.src_path),
        "definitions_sha256": definitions_sha256(),
        "runs": args.runs,
        "pace_s": args.pace,
        "started": started,
        "finished": finished,
        "note": args.note,
    }
    records.append({"type": "run"} | run_info)
    text = render(summary, records, meta, run_info)
    try:
        markdown, raw = write_result(args.out_dir, stem, text, records)
    except FileExistsError as exists:
        print(f"scorecard: {exists}; no result written", file=sys.stderr)
        return 1
    print_summary(summary)
    print(f"wrote {redact_path(markdown)} and {raw.name}")
    return 0


def print_summary(summary: Summary) -> None:
    """Per-case and per-split counts: case ids and numbers only."""
    for case_id, counts in summary.per_case.items():
        print(
            f"{case_id}: wrong {counts['wrong']}, correct {counts['correct']}, "
            f"not sure {counts['not_sure']}"
        )
    for split, part in summary.splits.items():
        total, n = part.total, part.n
        low, high = part.wrong_ci
        case_low, case_high = part.case_wrong_ci
        print(
            f"TOTAL {SPLIT_NAMES.get(split, split)}: wrong {total['wrong']}/{n} (95% CI "
            f"{low:.3f}-{high:.3f}), correct {total['correct']}, not sure {total['not_sure']}, "
            f"errors {part.errors}; cases with a wrong decision {part.cases_with_wrong}/"
            f"{part.cases} (95% CI {case_low:.3f}-{case_high:.3f})"
        )
    cost, _ = estimate_cost(summary.tokens)
    print(
        f"RUN: median {summary.median_s:.2f} s, p90 {summary.p90_s:.2f} s; unparseable "
        f"{summary.unparseable}; refusals {summary.calls['refusals']}; calls "
        f"{summary.calls['calls']}; est. Rs {cost:.4f}"
    )


def rerender(raw: Path) -> int:
    """Render `<stem>.md` again from `<stem>.jsonl`; the records are never rewritten."""
    records = [
        json.loads(line) for line in raw.read_text(encoding="utf-8").splitlines() if line.strip()
    ]
    meta = next((r for r in records if r.get("type") == "meta"), None)
    run = next((r for r in records if r.get("type") == "run"), None)
    if meta is None or run is None:
        missing = "meta record" if meta is None else "run record"
        print(f"scorecard: {raw.name} has no {missing}; nothing rendered", file=sys.stderr)
        return 1
    run_info = {key: value for key, value in run.items() if key != "type"}
    summary = summarise(records, step_budget_s=meta.get("step_budget_s"))
    markdown = raw.with_suffix(".md")
    markdown.write_text(render(summary, records, meta, run_info), encoding="utf-8")
    print_summary(summary)
    print(f"rendered {redact_path(markdown)} from {raw.name}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
