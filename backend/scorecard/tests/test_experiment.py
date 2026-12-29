# ruff: noqa: S101
"""Comparison of settings variants (the cutoff experiment)."""

import json
from pathlib import Path

import pytest

from scorecard.experiment import compare, render_comparison, write_comparison


def decision(case: str, status, element=None, model_s=5.0, wall_s=6.0, events=None, finish=None):
    return {
        "type": "decision",
        "case": case,
        "base_case": case.split("-")[0],
        "language": "en-IN",
        "run": 1,
        "status": status,
        "action": "tap" if element else None,
        "element_id": element,
        "error": None,
        "model_s": model_s,
        "wall_s": wall_s,
        "attempts": 1,
        "unparseable": 0,
        "calls": {"calls": 1, "call_s": [model_s]},
        "events": events or {},
        "guard_failures": {},
        "finish_reasons": finish or {"stop": 1},
        "tokens": {"prompt": 1000, "completion": 2000, "reasoning": 1900, "cached": 900},
    }


def variant(*decisions, max_tokens=4096):
    meta = {"type": "meta", "settings": {"planner_max_tokens": max_tokens}, "entry": "_plan"}
    run = {
        "type": "run",
        "label": f"v{max_tokens}",
        "overrides": {"planner_max_tokens": str(max_tokens)},
        "tree_sha256": "a" * 64,
        "tree_sha256_after": "a" * 64,
        "usage": {"measure.identify_language_chars": 1000},
        "started": 1.0,
        "finished": 2.0,
    }
    return [meta, *decisions, run]


CUTOFF = {"C3-ta", "C9-en"}


def test_compare_counts_scores_time_and_running_out_per_variant() -> None:
    records = variant(
        decision(
            "C3-ta", None, model_s=18.0, events={"planner_retry_skipped": 1}, finish={"length": 1}
        ),
        decision("C9-en", "next_step", "e15", model_s=10.0),
        decision("C2-ml", "next_step", "e3", model_s=4.0),  # wrong: not Display size and text
        decision("C7-bn", "next_step", "e12", model_s=2.0, wall_s=30.0),
    )
    row = compare(records, CUTOFF)
    assert row.total == {"wrong": 1, "correct": 2, "not_sure": 1}
    assert row.cutoff == {"wrong": 0, "correct": 1, "not_sure": 1}
    assert row.control == {"wrong": 1, "correct": 1, "not_sure": 0}
    assert row.median_s == 4.0
    assert row.p90_s == 18.0
    assert row.ran_out == 1
    assert row.over_budget_wall == 1
    assert row.length == 1
    assert len(row.wrong) == 1
    assert "C2-ml" in row.wrong[0]
    assert row.cost > 0


def test_a_variant_with_a_wrong_answer_never_wins() -> None:
    safe = variant(
        decision("C3-ta", None, events={"planner_retry_skipped": 1}),
        decision("C9-en", "next_step", "e15"),
    )
    risky = variant(
        decision("C3-ta", "next_step", "e3"),  # wrong
        decision("C9-en", "next_step", "e15"),
        max_tokens=8192,
    )
    text = render_comparison({"a": safe, "c": risky}, CUTOFF, title="t")
    assert "| a |" in text
    assert "| c |" in text
    assert "Recommendation: a" in text


def test_most_correct_without_wrong_wins_and_ties_keep_the_current() -> None:
    current = variant(decision("C3-ta", None), decision("C9-en", "next_step", "e15"))
    better = variant(
        decision("C3-ta", "next_step", "e15"),
        decision("C9-en", "next_step", "e15"),
        max_tokens=6144,
    )
    assert "Recommendation: b" in render_comparison({"a": current, "b": better}, CUTOFF, "t")
    same = variant(decision("C3-ta", None), decision("C9-en", "next_step", "e15"), max_tokens=6144)
    assert "Recommendation: a" in render_comparison({"a": current, "b": same}, CUTOFF, "t")


def test_write_comparison_refuses_to_overwrite(tmp_path: Path) -> None:
    out = tmp_path / "x.md"
    write_comparison(out, "first")
    with pytest.raises(FileExistsError):
        write_comparison(out, "second")
    assert out.read_text(encoding="utf-8") == "first"
    assert json  # imported for the CLI test below


def test_cli_compares_variant_records(tmp_path: Path) -> None:
    import subprocess
    import sys

    paths = []
    for name, records in (
        ("a", variant(decision("C3-ta", None), decision("C9-en", "next_step", "e15"))),
        (
            "b",
            variant(
                decision("C3-ta", "next_step", "e15"),
                decision("C9-en", "next_step", "e15"),
                max_tokens=6144,
            ),
        ),
    ):
        path = tmp_path / f"{name}.jsonl"
        path.write_text("".join(json.dumps(r) + "\n" for r in records), encoding="utf-8")
        paths.append(f"{name}={path}")
    out = tmp_path / "cmp.md"
    backend = Path(__file__).resolve().parents[2]
    done = subprocess.run(  # noqa: S603 - our own interpreter and module
        [
            sys.executable,
            "-m",
            "scorecard.experiment",
            "--out",
            str(out),
            "--cutoff",
            ",".join(sorted(CUTOFF)),
            "--title",
            "t",
            *paths,
        ],
        cwd=backend,
        capture_output=True,
        text=True,
        encoding="utf-8",
        check=False,
    )
    assert done.returncode == 0, done.stderr
    assert "Recommendation: b" in out.read_text(encoding="utf-8")
