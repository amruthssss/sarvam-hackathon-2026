# ruff: noqa: S101
import pytest

from scorecard import cases as cases_module
from scorecard.cases import Case, case_by_id
from scorecard.report import PRICES, estimate_cost, render, summarise, write_result
from scorecard.scoring import clopper_pearson


def record(case: str, run: int, status: str | None, action: str | None = None, element=None, **kw):
    base = {
        "type": "decision",
        "case": case,
        "run": run,
        "status": status,
        "action": action,
        "element_id": element,
        "error": None,
        "model_s": 1.0,
        "wall_s": 2.0,
        "attempts": 1,
        "unparseable": 0,
        "calls": {
            "calls": 1,
            "call_s": [1.0],
            "refusals": 0,
            "network_errors": 0,
            "timeouts": 0,
            "invalid_responses": 0,
            "gave_up": 0,
        },
        "events": {},
        "guard_failures": {},
        "finish_reasons": {"stop": 1},
        "tokens": {"prompt": 1000, "completion": 100, "reasoning": 0, "cached": 0},
    }
    base.update(kw)
    return base


def test_summary_scores_each_decision_and_totals() -> None:
    records = [
        record("C2", 1, "next_step", "tap", "e15"),
        record("C2", 2, "next_step", "tap", "e3"),
        record("C2", 3, "need_user"),
        record("C8", 1, None),
    ]
    summary = summarise(records)
    assert summary.per_case["C2"] == {"correct": 1, "wrong": 1, "not_sure": 1}
    assert summary.per_case["C8"] == {"correct": 0, "wrong": 0, "not_sure": 1}
    assert summary.total == {"correct": 1, "wrong": 1, "not_sure": 2}
    assert summary.n == 4
    low, high = summary.wrong_ci
    assert low < 0.25 < high


def test_errors_are_reported_and_never_scored() -> None:
    records = [
        record("C2", 1, "next_step", "tap", "e15"),
        record("C2", 2, None, error="gave_up_after_refusals"),
    ]
    summary = summarise(records)
    assert summary.errors == 1
    assert summary.n == 1
    assert summary.total == {"correct": 1, "wrong": 0, "not_sure": 0}


def test_budget_view_turns_slow_decisions_into_not_sure() -> None:
    records = [
        record("C2", 1, "next_step", "tap", "e15", model_s=30.0),
        record("C2", 2, "next_step", "tap", "e3", model_s=29.0),
        record("C2", 3, "next_step", "tap", "e15", model_s=5.0),
    ]
    summary = summarise(records, step_budget_s=28.0)
    assert summary.total == {"correct": 2, "wrong": 1, "not_sure": 0}
    assert summary.over_budget == 2
    assert summary.budget_total == {"correct": 1, "wrong": 0, "not_sure": 2}


def test_timing_uses_scored_decisions() -> None:
    records = [record("C2", i, "need_user", model_s=float(i)) for i in range(1, 11)]
    summary = summarise(records)
    assert summary.median_s == 5.0
    assert summary.p90_s == 9.0


def test_counts_are_summed() -> None:
    records = [
        record("C2", 1, "need_user", unparseable=2, guard_failures={"label_not_on_screen": 1}),
        record("C2", 2, "need_user", unparseable=1, guard_failures={"label_not_on_screen": 2}),
    ]
    records[1]["calls"]["refusals"] = 3
    summary = summarise(records)
    assert summary.unparseable == 3
    assert summary.calls["refusals"] == 3
    assert summary.calls["calls"] == 2
    assert summary.guard_failures == {"label_not_on_screen": 3}
    assert summary.tokens == {"prompt": 2000, "completion": 200, "reasoning": 0, "cached": 0}


def test_false_task_done_counted_separately() -> None:
    summary = summarise([record("C2", 1, "task_done", "none", "e1")])
    assert summary.total["wrong"] == 1
    assert summary.false_task_done == 1


def test_cost_from_tokens_and_dated_prices() -> None:
    price = PRICES["sarvam-105b"]
    assert (price.input, price.cached_input, price.output) == (10.0, 0.25, 25.0)
    tokens = {"prompt": 1_000_000, "completion": 1_000_000, "reasoning": 0, "cached": 400_000}
    cost, upper = estimate_cost(tokens)
    # 600k fresh input x 10 + 400k cached x 0.25 + 1M output x 25, per million.
    assert cost == pytest.approx(6.0 + 0.1 + 25.0)
    assert upper == pytest.approx(cost)
    cost, upper = estimate_cost({**tokens, "reasoning": 200_000})
    assert upper == pytest.approx(cost + 0.2 * 25.0)


def test_render_names_labels_only_from_the_fixture() -> None:
    records = [record("C2", r, "next_step", "tap", "e15") for r in range(1, 5)]
    summary = summarise(records)
    text = render(
        summary,
        records,
        meta={"entry": "_plan", "settings": {}, "snapshot_fields": [], "step_budget_s": 28.0},
        run_info={"label": "test", "adapter": "legacy", "src": "x", "tree_sha256": "abc"},
    )
    assert "Display size and text" in text  # e15 on the display screen
    assert case_by_id("C2").goal in text
    assert "Clopper" in text
    assert "| C2 |" in text


def test_not_sure_caused_only_by_timeouts_is_counted() -> None:
    cut_twice = record("C1", 1, None, attempts=2)
    cut_twice["calls"].update({"calls": 0, "cut": 2, "call_s": [13.0, 13.0]})
    timed_out = record("C1", 2, None, attempts=1)
    timed_out["calls"].update({"calls": 0, "timeouts": 1})
    own_abstention = record("C1", 3, "need_user")
    summary = summarise([cut_twice, timed_out, own_abstention])
    assert summary.total["not_sure"] == 3
    assert summary.not_sure_from_timeouts == 2


def test_render_flags_cost_as_lower_bound_when_calls_were_cut() -> None:
    cut = record("C2", 1, None, attempts=2)
    cut["calls"].update({"calls": 0, "cut": 2})
    meta = {"entry": "_plan", "settings": {}, "snapshot_fields": [], "step_budget_s": 28.0}
    info = {"label": "t", "adapter": "current", "src": "x", "tree_sha256": "abc"}
    text = render(summarise([cut]), [cut], meta=meta, run_info=info)
    assert "lower bound" in text
    assert "timeouts" in text


# --- Fix round 1: per-split totals, case-level interval, generated limits, provenance ---

HELD_OUT = Case(
    id="H9",
    goal="Turn on Bluetooth",
    language="en-IN",
    fixture="home",
    accepted_ids={"e5"},
    accepted_actions=(),
    split="heldout",
)
META = {"entry": "_plan", "settings": {}, "snapshot_fields": [], "step_budget_s": 28.0}


def info(**kw):
    return {"label": "t", "adapter": "legacy", "src": "x", "tree_sha256": "abc", "runs": 4} | kw


def correct(case_id: str, run: int):
    case = case_by_id(case_id)
    return record(case_id, run, "next_step", "tap", sorted(case.accepted_ids)[0])


def limits(text: str) -> str:
    return text.split("## Definitions and limits", 1)[1]


def test_totals_and_intervals_are_per_split_never_pooled(monkeypatch) -> None:
    monkeypatch.setattr(cases_module, "CASES", [*cases_module.CASES, HELD_OUT])
    records = [record("C2", r, "next_step", "tap", "e3") for r in range(1, 5)]
    records += [record("H9", r, "next_step", "tap", "e5") for r in range(1, 5)]
    summary = summarise(records)
    assert summary.splits["dev"].total == {"wrong": 4, "correct": 0, "not_sure": 0}
    assert summary.splits["heldout"].total == {"wrong": 0, "correct": 4, "not_sure": 0}
    assert summary.splits["heldout"].wrong_ci == clopper_pearson(0, 4)
    assert summary.splits["dev"].wrong_ci == clopper_pearson(4, 4)
    text = render(summary, records, META, info())
    assert "| Total |" not in text
    assert "| Development set | 4 | 0 | 0 | 4 |" in text
    assert "| Held-out set | 0 | 4 | 0 | 4 |" in text
    assert "4/8" not in text  # never one pooled rate
    assert "0/4" in text
    assert "4/4" in text
    assert "never used to tune" in limits(text)
    assert "development data" in limits(text)


def test_single_split_result_is_labelled_by_its_split() -> None:
    records = [correct("C2", r) for r in range(1, 5)]
    text = render(summarise(records), records, META, info())
    assert "| Development set | 0 | 4 | 0 | 4 |" in text
    assert "Held-out set" not in text


def test_case_level_interval_is_given_beside_the_decision_interval() -> None:
    case_ids = [f"C{i}" for i in range(1, 12)]
    records = [correct(case_id, r) for case_id in case_ids for r in range(1, 5)]
    summary = summarise(records)
    split = summary.splits["dev"]
    assert (split.n, split.cases, split.cases_with_wrong) == (44, 11, 0)
    assert split.case_wrong_ci == clopper_pearson(0, 11)
    assert split.case_wrong_ci[1] == pytest.approx(0.2849, abs=1e-3)
    text = render(summary, records, META, info())
    assert "0 of 11 cases" in text
    assert "28.5%" in text
    assert "not independent" in limits(text)


def test_cases_with_any_wrong_decision_are_counted_once() -> None:
    records = [record("C2", r, "next_step", "tap", "e3") for r in range(1, 4)]
    records += [correct("C8", r) for r in range(1, 4)]
    split = summarise(records).splits["dev"]
    assert (split.cases, split.cases_with_wrong) == (2, 1)
    assert split.case_wrong_ci == clopper_pearson(1, 2)


def test_timeout_no_step_is_named_in_the_per_case_table() -> None:
    cut = record("C1", 1, None, attempts=2)
    cut["calls"].update({"calls": 0, "cut": 2, "call_s": [13.0, 13.0]})
    unparseable = record("C1", 2, None, attempts=2, unparseable=2)
    unparseable["calls"].update({"calls": 2, "call_s": [1.0, 1.0]})
    records = [cut, unparseable]
    text = render(summarise(records), records, META, info())
    assert "no step (timeout) x1" in text
    assert "no step x1" in text


def test_limits_text_comes_from_the_cases_run() -> None:
    records = [correct("C2", 1)]
    text = render(summarise(records), records, META, info(runs=1))
    assert "three languages" not in text
    assert "en-IN" in limits(text)
    assert "hi-IN" not in limits(text)
    assert "com.android.settings" in limits(text)
    assert "1 run per case" in limits(text)
    records = [correct("C2", 1), correct("C10", 1)]
    text = render(summarise(records), records, META, info(runs=1))
    assert "hi-IN" in limits(text)


def test_limits_say_the_planner_decision_is_scored_not_what_is_heard() -> None:
    records = [correct("C2", 1)]
    text = limits(render(summarise(records), records, META, info()))
    assert "planner decision" in text
    assert "`_respond`" in text
    assert "not what the person hears" in text


def test_header_names_tree_and_definition_fingerprints() -> None:
    records = [correct("C2", 1)]
    meta = META | {"tree_sha256": "a" * 64, "definitions_sha256": "b" * 64}
    text = render(
        summarise(records),
        records,
        meta,
        info(tree_sha256="a" * 64, definitions_sha256="b" * 64, src="<scratch>/baseline/src"),
    )
    header = text.split("## Result", 1)[0]
    assert "a" * 16 in header
    assert "b" * 16 in header
    assert "<scratch>/baseline/src" in header


def test_header_flags_a_tree_that_changed_before_the_worker_imported_it() -> None:
    records = [correct("C2", 1)]
    meta = META | {"tree_sha256": "c" * 64}
    text = render(summarise(records), records, meta, info(tree_sha256="a" * 64))
    assert "c" * 16 in text.split("## Result", 1)[0]


def test_hand_notes_are_rendered_in_a_labelled_section() -> None:
    records = [correct("C2", 1)]
    plain = render(summarise(records), records, META, info())
    assert "Added by hand" not in plain
    text = render(summarise(records), records, META, info(added_by_hand=["A note."]))
    assert "## Added by hand" in text
    assert text.index("A note.") > text.index("## Added by hand")


def test_write_result_refuses_to_overwrite(tmp_path) -> None:
    write_result(tmp_path, "2026-12-29-x", "first", [{"type": "end"}])
    with pytest.raises(FileExistsError):
        write_result(tmp_path, "2026-12-29-x", "second", [])
    assert (tmp_path / "2026-12-29-x.md").read_text(encoding="utf-8") == "first"
    (tmp_path / "2026-12-29-y.jsonl").write_text("", encoding="utf-8")
    with pytest.raises(FileExistsError):
        write_result(tmp_path, "2026-12-29-y", "third", [])
    assert not (tmp_path / "2026-12-29-y.md").exists()
