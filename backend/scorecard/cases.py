"""The scorecard's cases and their fixed accepted answers.

C1–C11 are the fixed 44-decision development set (C1–C11 x 4 runs): the same goals, screens
and accepted answers as the 29 Dec measurement (spec section 4), fixed before any run. They
have already been used to choose the configuration, so they are `dev`; held-out cases are
never used to tune prompts or rules.

Accepted ids refer to the converter's element numbering of the fixture (see convert.py);
`ACCEPTED_LABELS` states the same answers by label, and a test asserts that both agree.

Nothing here imports `nativeguide`.
"""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Literal

FIXTURES = Path(__file__).parent / "fixtures"

SETTINGS = "com.android.settings"


@dataclass(frozen=True)
class Case:
    """One decision to score: a goal on one captured screen and its accepted answers.

    `accepted_actions` are accepted whatever element they name (such as any scroll on a long
    list, any go back, or "task_done"); `accepted_ids` are accepted as taps only.
    `history` holds earlier steps' texts for multi-step cases (empty for C1–C11).
    """

    id: str
    goal: str
    language: str
    fixture: str
    accepted_ids: set[str]
    accepted_actions: tuple[str, ...]
    split: Literal["dev", "heldout"]
    history: list[str] = field(default_factory=list)


_SCROLL = ("scroll",)
_BACK = ("go_back",)
_TEXT_BIGGER = "Make the text bigger"

CASES: tuple[Case, ...] = (
    Case("C1", _TEXT_BIGGER, "en-IN", "home", {"e2"}, _SCROLL, "dev"),
    Case("C2", _TEXT_BIGGER, "en-IN", "display", {"e15"}, (), "dev"),
    Case("C3", _TEXT_BIGGER, "en-IN", "textreading", {"e15"}, (), "dev"),
    Case("C4", _TEXT_BIGGER, "en-IN", "sound", {"e2"}, _BACK, "dev"),
    Case("C5", _TEXT_BIGGER, "en-IN", "accessibility", {"e7"}, (), "dev"),
    Case("C6", "Turn on dark theme", "en-IN", "home", {"e2"}, _SCROLL, "dev"),
    Case("C7", "Turn on dark theme", "en-IN", "display", {"e12", "e13"}, (), "dev"),
    Case("C8", "Turn on Bluetooth", "en-IN", "home", {"e5"}, (), "dev"),
    Case("C9", "Change the ringtone", "en-IN", "sound", {"e15"}, (), "dev"),
    Case("C10", "टेक्स्ट बड़ा करो", "hi-IN", "home", {"e2"}, _SCROLL, "dev"),
    Case("C11", "ಅಕ್ಷರ ದೊಡ್ಡದು ಮಾಡಿ", "kn-IN", "display", {"e15"}, (), "dev"),
)
"""The fixed development set, in the order of the original measurement."""

ACCEPTED_LABELS: dict[str, dict[str, set[str]]] = {
    "C1": {"e2": {"Search settings"}},
    "C2": {"e15": {"Display size and text"}},
    "C3": {"e15": {"Make larger"}},
    "C4": {"e2": {"Navigate up"}},
    "C5": {"e7": {"Display size and text"}},
    "C6": {"e2": {"Search settings"}},
    "C7": {"e12": {"Dark theme"}, "e13": {"Dark theme"}},
    "C8": {"e5": {"Connected devices"}},
    "C9": {"e15": {"Phone ringtone"}},
    "C10": {"e2": {"Search settings"}},
    "C11": {"e15": {"Display size and text"}},
}
"""The accepted ids by label, as the experiment's result picks named them."""


def case_by_id(case_id: str) -> Case:
    for case in CASES:
        if case.id == case_id:
            return case
    raise KeyError(f"unknown case {case_id}")


def load_fixture(name: str) -> dict[str, Any]:
    """The converted fixture: {"snapshot": ScreenSnapshot JSON, "scrollable": bool, ...}."""
    path = FIXTURES / f"{name}.json"
    data: dict[str, Any] = json.loads(path.read_text(encoding="utf-8"))
    return data
