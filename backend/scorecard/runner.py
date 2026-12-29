"""Runner adapters: which planner tree to measure, run in a fresh worker process.

- `LegacyAdapter(src_path)`: the frozen baseline copy (code before 29 Dec's changes), driven
  through `StepService._plan`.
- `CurrentAdapter()`: the live tree in backend/src, driven through `StepService.plan_step`
  when the tree has it (Task B4), else `_plan` the same way as the legacy adapter. Switching
  is automatic; `entry="plan_step"` insists on it.

Each run starts `python -m scorecard.worker` with the tree's source folder first on sys.path,
so the baseline and the live tree never share an interpreter. Nothing here imports
`nativeguide`.
"""

from __future__ import annotations

import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
from dataclasses import dataclass
from pathlib import Path
from typing import Any

SCORECARD_DIR = Path(__file__).resolve().parent
BACKEND = SCORECARD_DIR.parent
REPO = BACKEND.parent
LIVE_SRC = BACKEND / "src"
ENV_FILE = BACKEND / ".env"
"""Handed to the tree's own settings loader; never opened by the scorecard."""
_SCRATCH_BASELINE = ("claude", "s", "810861207873", "scratchpad", "baseline", "src")
BASELINE_SRC = Path(
    os.environ.get("SCORECARD_BASELINE_SRC") or Path(tempfile.gettempdir(), *_SCRATCH_BASELINE)
)
"""The frozen baseline (HEAD 07e79f1 plus the uncommitted keyterms and target_not_tappable
fixes of 28 Dec). It lives in a scratch folder under the system temp folder: set
SCORECARD_BASELINE_SRC if it moves."""

_OTHER_HOME = re.compile(r"^(?:[A-Za-z]:)?/(?:Users|home)/[^/]+")


@dataclass
class Adapter:
    name: str
    src_path: Path
    entry: str


class LegacyAdapter(Adapter):
    def __init__(self, src_path: Path = BASELINE_SRC) -> None:
        super().__init__(name="legacy", src_path=Path(src_path), entry="_plan")


class CurrentAdapter(Adapter):
    def __init__(self, src_path: Path = LIVE_SRC, entry: str = "auto") -> None:
        super().__init__(name="current", src_path=Path(src_path), entry=entry)


def tree_sha256(src: Path) -> str:
    """A fingerprint of the tree's source: its .py and .txt files, by relative path."""
    digest = hashlib.sha256()
    package = src / "nativeguide"
    for path in sorted(package.rglob("*")):
        if path.suffix in (".py", ".txt") and "__pycache__" not in path.parts:
            digest.update(path.relative_to(src).as_posix().encode())
            digest.update(b"\0")
            digest.update(path.read_bytes())
            digest.update(b"\0")
    return digest.hexdigest()


def definitions_sha256(root: Path = SCORECARD_DIR) -> str:
    """A fingerprint of what decides a score: cases.py, scoring.py and every fixture file.

    Accepted answers live in cases.py, the scoring rules in scoring.py and the screens in
    fixtures/*.json (converted from fixtures/xml/*.xml); a change to any of them after a run
    shows up as a different fingerprint.
    """
    files = [root / "cases.py", root / "scoring.py"]
    files += sorted((root / "fixtures").glob("*.json"))
    files += sorted((root / "fixtures" / "xml").glob("*.xml"))
    digest = hashlib.sha256()
    for path in files:
        digest.update(path.relative_to(root).as_posix().encode())
        digest.update(b"\0")
        digest.update(path.read_bytes())
        digest.update(b"\0")
    return digest.hexdigest()


def redact_path(path: Path | str) -> str:
    """A path fit for a published result: no user name, no machine layout.

    The repository's own folders become repo-relative (`backend/src`); a scratch folder
    becomes `<scratch>/...`, the rest of the temp folder `<temp>/...` and the home folder
    `<home>/...`. Any other `/Users/<name>` or `/home/<name>` prefix becomes `<home>`.
    """
    text = Path(path).as_posix()
    resolved = Path(text).resolve(strict=False)
    temp = Path(tempfile.gettempdir()).resolve(strict=False)
    if resolved.is_relative_to(temp):
        parts = resolved.relative_to(temp).parts
        if "scratchpad" in parts:
            rest = parts[parts.index("scratchpad") + 1 :]
            return "/".join(("<scratch>", *rest))
        return "/".join(("<temp>", *parts))
    if resolved.is_relative_to(REPO.resolve()):
        return resolved.relative_to(REPO.resolve()).as_posix()
    home = Path.home().resolve(strict=False)
    if resolved.is_relative_to(home):
        return "/".join(("<home>", *resolved.relative_to(home).parts))
    return _OTHER_HOME.sub("<home>", text)


def run_worker(
    adapter: Adapter,
    case_ids: list[str],
    runs: int,
    out_file: Path,
    pace_s: float,
    offline: Path | None = None,
    env_file: Path = ENV_FILE,
    backoff: str | None = None,
) -> tuple[int, list[dict[str, Any]]]:
    """Run the cases in a fresh worker process; (exit code, the records it wrote)."""
    if not (adapter.src_path / "nativeguide" / "__init__.py").is_file():
        raise FileNotFoundError(f"no nativeguide package under {adapter.src_path}")
    command = [
        sys.executable,
        "-m",
        "scorecard.worker",
        "--src",
        str(adapter.src_path),
        "--entry",
        adapter.entry,
        "--cases",
        ",".join(case_ids),
        "--runs",
        str(runs),
        "--out",
        str(out_file),
        "--pace",
        str(pace_s),
    ]
    command += ["--offline", str(offline)] if offline else ["--env-file", str(env_file)]
    if backoff:
        command += ["--backoff", backoff]
    done = subprocess.run(command, cwd=BACKEND, check=False)  # noqa: S603 - own interpreter
    records = []
    if out_file.is_file():
        text = out_file.read_text(encoding="utf-8")
        records = [json.loads(line) for line in text.splitlines() if line.strip()]
    return done.returncode, records
