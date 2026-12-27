"""Screen policy: what may be done with a screen, decided before any model call."""

from enum import StrEnum
from importlib import resources

from nativeguide.domain.models import ScreenSnapshot


class ScreenAction(StrEnum):
    refuse = "refuse"
    user_input = "user_input"
    cannot_see = "cannot_see"
    plan = "plan"


def classify_screen(snapshot: ScreenSnapshot, denylist: frozenset[str]) -> ScreenAction:
    """Checks run in order of precedence: a deny-listed app is refused whatever it shows."""
    if snapshot.package in denylist:
        return ScreenAction.refuse
    if snapshot.has_focused_password:
        return ScreenAction.user_input
    if not snapshot.elements:
        return ScreenAction.cannot_see
    return ScreenAction.plan


def load_denylist() -> frozenset[str]:
    """Read the packaged denylist.txt: one package per line, `#` starts a comment."""
    text = resources.files(__package__).joinpath("denylist.txt").read_text(encoding="utf-8")
    entries = (line.partition("#")[0].strip() for line in text.splitlines())
    return frozenset(entry for entry in entries if entry)
