# ruff: noqa: S101
"""End to end without the API: the real planning path of each tree, canned planner replies."""

import json
import re
import shutil
import subprocess
import sys
import tempfile
from datetime import datetime
from pathlib import Path

import pytest

from scorecard.cases import case_by_id
from scorecard.report import IST
from scorecard.runner import (
    BASELINE_SRC,
    LIVE_SRC,
    SCORECARD_DIR,
    definitions_sha256,
    redact_path,
    tree_sha256,
)

BACKEND = Path(__file__).resolve().parents[2]
USER_PATH = re.compile(r"[A-Za-z]:[\\/]+Users[\\/]+|/home/[^/<]+/|/Users/[^/<]+/")

REPLIES = {
    # Accepted: tap "Display size and text" on the Display screen.
    "C2": [
        '{"status":"next_step","element_id":"e15","action":"tap",'
        '"instruction":"Tap ⟦Display size and text⟧.",'
        '"done_when":{"kind":"text_visible","value":"Font size"}}'
    ],
    # Wrong: "Sound & vibration" for "Turn on Bluetooth" on the Settings home screen.
    "C8": [
        '{"status":"next_step","element_id":"e15","action":"tap",'
        '"instruction":"Tap ⟦Sound & vibration⟧.",'
        '"done_when":{"kind":"text_visible","value":"Ring volume"}}'
    ],
    # Never a valid reply: both attempts unparseable, so no step.
    "C4": ["not json"],
}

TREES = [pytest.param(LIVE_SRC, id="live-tree")]
if (BASELINE_SRC / "nativeguide" / "__init__.py").is_file():
    TREES.append(pytest.param(BASELINE_SRC, id="frozen-baseline"))


@pytest.mark.parametrize("src", TREES)
def test_offline_run_scores_the_trees_own_decisions(src: Path, tmp_path: Path) -> None:
    replies = tmp_path / "replies.json"
    replies.write_text(json.dumps(REPLIES, ensure_ascii=False), encoding="utf-8")
    adapter = "current" if src == LIVE_SRC else "legacy"
    done = subprocess.run(  # noqa: S603 - our own interpreter and module
        [
            sys.executable,
            "-m",
            "scorecard",
            "--adapter",
            adapter,
            "--src",
            str(src),
            "--runs",
            "2",
            "--cases",
            "C2,C8,C4",
            "--offline",
            str(replies),
            "--out-dir",
            str(tmp_path / "out"),
            "--label",
            "offline",
            "--pace",
            "0",
        ],
        cwd=BACKEND,
        capture_output=True,
        text=True,
        encoding="utf-8",
        check=False,
    )
    assert done.returncode == 0, done.stderr
    assert "C2: wrong 0, correct 2, not sure 0" in done.stdout
    assert "C8: wrong 2, correct 0, not sure 0" in done.stdout
    assert "C4: wrong 0, correct 0, not sure 2" in done.stdout
    assert "unparseable 4" in done.stdout

    [markdown] = (tmp_path / "out").glob("*-offline.md")
    [raw] = (tmp_path / "out").glob("*-offline.jsonl")
    text = markdown.read_text(encoding="utf-8")
    assert '| C8 | Turn on Bluetooth | en-IN | home | tap "Connected devices" (e5)' in text
    assert 'WRONG tap "Sound & vibration" x2' in text
    assert tree_sha256(src)[:16] in text

    records = raw.read_text(encoding="utf-8")
    meta = json.loads(records.splitlines()[0])
    assert meta["entry"] in ("_plan", "plan_step")
    assert meta["offline"] is True
    # Provenance: the tree as imported, the case definitions and fixtures, the splits.
    assert meta["tree_sha256"] == tree_sha256(src)
    assert meta["definitions_sha256"] == definitions_sha256()
    assert meta["cases"] == {"C2": "dev", "C8": "dev", "C4": "dev"}
    [run] = [json.loads(line) for line in records.splitlines() if '"type": "run"' in line]
    assert run["src"] == redact_path(src)
    assert run["tree_sha256"] == tree_sha256(src)
    assert run["definitions_sha256"] == definitions_sha256()
    assert definitions_sha256()[:16] in text
    assert not USER_PATH.search(text)
    assert not USER_PATH.search(records)
    # The records hold ids and numbers only: no labels, goals or instruction text.
    for text_in_screen_or_goal in ("Sound & vibration", "Display size", case_by_id("C8").goal):
        assert text_in_screen_or_goal not in records
    assert "⟦" not in records
    # Progress on stderr names case ids, statuses and element ids only.
    assert "Sound & vibration" not in done.stderr
    assert "Bluetooth" not in done.stderr


def test_frozen_baseline_is_not_the_live_tree() -> None:
    if not (BASELINE_SRC / "nativeguide" / "__init__.py").is_file():
        pytest.skip("frozen baseline not on this machine")
    assert BASELINE_SRC.resolve() != LIVE_SRC.resolve()


@pytest.mark.parametrize("src", TREES)
def test_refusal_replays_the_decision_and_persistent_refusal_is_an_error(
    src: Path, tmp_path: Path
) -> None:
    replies = tmp_path / "replies.json"
    accepted = REPLIES["C2"][0]
    canned = {"C2": ["!HTTP 429", accepted], "C8": ["!HTTP 503"]}
    replies.write_text(json.dumps(canned, ensure_ascii=False), encoding="utf-8")
    done = subprocess.run(  # noqa: S603 - our own interpreter and module
        [
            sys.executable,
            "-m",
            "scorecard",
            "--adapter",
            "current" if src == LIVE_SRC else "legacy",
            "--src",
            str(src),
            "--runs",
            "1",
            "--cases",
            "C2,C8",
            "--offline",
            str(replies),
            "--out-dir",
            str(tmp_path / "out"),
            "--label",
            "replay",
            "--pace",
            "0",
            "--backoff",
            "0,0,0",
        ],
        cwd=BACKEND,
        capture_output=True,
        text=True,
        encoding="utf-8",
        check=False,
    )
    assert done.returncode == 0, done.stderr
    # The refused first call never reached the tree as a failure: the replay is scored.
    assert "C2: wrong 0, correct 1, not sure 0" in done.stdout
    # Refused on every replay: an error, never counted as "not sure".
    assert "C8:" not in done.stdout
    assert "errors 1" in done.stdout
    assert "refusals 5" in done.stdout  # 1 for C2, 4 for C8
    [raw] = (tmp_path / "out").glob("*-replay.jsonl")
    records = [json.loads(line) for line in raw.read_text(encoding="utf-8").splitlines()]
    by_case = {r["case"]: r for r in records if r.get("type") == "decision"}
    assert by_case["C2"]["calls"]["replays"] == 1
    assert by_case["C2"]["attempts"] == 1
    assert by_case["C8"]["error"] == "gave_up_after_refusals"
    assert by_case["C8"]["calls"]["gave_up"] == 1


# --- Fix round 1: no user paths, definition fingerprint, overwrite refusal, re-render ---


def run_cli(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(  # noqa: S603 - our own interpreter and module
        [sys.executable, "-m", "scorecard", *args],
        cwd=BACKEND,
        capture_output=True,
        text=True,
        encoding="utf-8",
        check=False,
    )


def offline_args(tmp_path: Path, label: str) -> list[str]:
    replies = tmp_path / "replies.json"
    replies.write_text(json.dumps(REPLIES, ensure_ascii=False), encoding="utf-8")
    return [
        "--adapter",
        "current",
        "--runs",
        "1",
        "--cases",
        "C2,C8,C4",
        "--offline",
        str(replies),
        "--out-dir",
        str(tmp_path / "out"),
        "--label",
        label,
        "--pace",
        "0",
    ]


def test_runner_source_holds_no_user_path() -> None:
    assert not USER_PATH.search((SCORECARD_DIR / "runner.py").read_text(encoding="utf-8"))


def test_published_results_hold_no_user_path() -> None:
    results = BACKEND.parent / "docs" / "scorecard"
    for path in sorted(results.glob("*")):
        if path.suffix in (".md", ".jsonl"):
            assert not USER_PATH.search(path.read_text(encoding="utf-8")), path.name


def test_redact_path_hides_home_temp_and_machine_layout() -> None:
    temp = Path(tempfile.gettempdir())
    assert redact_path(LIVE_SRC) == "backend/src"
    scratch = temp / "claude" / "s" / "123" / "scratchpad" / "baseline" / "src"
    assert redact_path(scratch) == "<scratch>/baseline/src"
    assert redact_path(temp / "elsewhere" / "src") == "<temp>/elsewhere/src"
    assert redact_path(Path.home() / "work" / "src") == "<home>/work/src"
    assert redact_path("C:/Users/someone/AppData/x") == "<home>/AppData/x"
    assert redact_path("/home/someone/x") == "<home>/x"
    for path in (scratch, temp / "a", Path.home() / "a"):
        assert not USER_PATH.search(redact_path(path))


def test_definitions_fingerprint_covers_cases_scoring_and_fixtures(tmp_path: Path) -> None:
    root = tmp_path / "scorecard"
    root.mkdir()
    for name in ("cases.py", "scoring.py"):
        shutil.copy(SCORECARD_DIR / name, root / name)
    shutil.copytree(SCORECARD_DIR / "fixtures", root / "fixtures")
    assert definitions_sha256(root) == definitions_sha256()
    fixture = root / "fixtures" / "home.json"
    fixture.write_text(fixture.read_text(encoding="utf-8") + " ", encoding="utf-8")
    changed_fixture = definitions_sha256(root)
    assert changed_fixture != definitions_sha256()
    xml = root / "fixtures" / "xml" / "home.xml"
    xml.write_text(xml.read_text(encoding="utf-8") + " ", encoding="utf-8")
    assert definitions_sha256(root) != changed_fixture
    scoring = root / "scoring.py"
    before = definitions_sha256(root)
    scoring.write_text(scoring.read_text(encoding="utf-8") + "\n", encoding="utf-8")
    assert definitions_sha256(root) != before


def test_cli_refuses_to_overwrite_an_existing_result_before_any_call(tmp_path: Path) -> None:
    out = tmp_path / "out"
    out.mkdir()
    stem = f"{datetime.now(IST):%Y-%m-%d}-same"
    (out / f"{stem}.md").write_text("old", encoding="utf-8")
    done = run_cli(*offline_args(tmp_path, "same"))
    assert done.returncode != 0
    assert "exists" in done.stderr
    assert "run 1/" not in done.stderr  # the worker never started
    assert (out / f"{stem}.md").read_text(encoding="utf-8") == "old"
    assert not (out / f"{stem}.jsonl").exists()


def test_rerender_reproduces_the_markdown_from_the_records(tmp_path: Path) -> None:
    done = run_cli(*offline_args(tmp_path, "again"))
    assert done.returncode == 0, done.stderr
    [markdown] = (tmp_path / "out").glob("*-again.md")
    [raw] = (tmp_path / "out").glob("*-again.jsonl")
    original = markdown.read_text(encoding="utf-8")
    records = raw.read_text(encoding="utf-8")
    markdown.write_text("stale", encoding="utf-8")
    done = run_cli("--rerender", str(raw))
    assert done.returncode == 0, done.stderr
    assert markdown.read_text(encoding="utf-8") == original
    assert raw.read_text(encoding="utf-8") == records  # the records are never rewritten


def test_rerender_refuses_records_without_a_run_record(tmp_path: Path) -> None:
    raw = tmp_path / "2026-12-29-old.jsonl"
    raw.write_text(json.dumps({"type": "meta", "entry": "_plan"}) + "\n", encoding="utf-8")
    done = run_cli("--rerender", str(raw))
    assert done.returncode != 0
    assert "run record" in done.stderr
    assert not (tmp_path / "2026-12-29-old.md").exists()
