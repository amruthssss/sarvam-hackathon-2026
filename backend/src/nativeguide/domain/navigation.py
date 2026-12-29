"""Session-only task state (B4): the steps given in this task as visits, what the screen did
after the last one, and how both are shown to the planner. Pure; nothing here is logged.

Visits live in the session only, are cleared with the goal and never stored anywhere else
(no persistent screen history). screen_key holds no readable label.
"""

from collections.abc import Sequence
from dataclasses import dataclass
from enum import StrEnum

from nativeguide.domain.guards import _label_key
from nativeguide.domain.models import DoneWhen, DoneWhenKind, ScreenSnapshot
from nativeguide.domain.prompt import _screen_text
from nativeguide.domain.verifier import screen_key

MAX_RENDERED_VISITS = 8
"""The planner sees at most this many visits, the most recent."""

_LED_SOMEWHERE = ("tap", "type")
"""Actions that can open another screen; a go_back leaves the one the latest of them opened."""


@dataclass
class Visit:
    """One next_step of this task, on the screen it was planned on. Satisfies VisitView."""

    screen_key: str
    title: str | None
    package: str
    label: str | None
    """The target's label, as on screen."""
    action: str
    done_when: DoneWhen | None
    result: str | None = None
    """The phone's result for this step (done, not_done or skipped), once it arrives."""
    dead_end: bool = False
    """A later go_back left the screen this step opened: the goal was not there."""
    step_id: str | None = None
    """The step it was given in, so a step the phone never showed can be taken back."""


class Transition(StrEnum):
    """What the screen now shows, against the last visit."""

    expected_reached = "expected_reached"
    unchanged = "unchanged"
    wrong_screen = "wrong_screen"
    app_switched = "app_switched"


def _has_label(screen: ScreenSnapshot, value: str) -> bool:
    key = _label_key(value)
    return bool(key) and any(_label_key(label) == key for label in screen.labels())


def _reached(prev: Visit, now: ScreenSnapshot, changed: bool) -> bool:
    """The visit's done_when holds on `now`, as the phone checks it."""
    done_when = prev.done_when
    if done_when is None or done_when.kind is DoneWhenKind.screen_changed:
        return changed
    if done_when.kind is DoneWhenKind.text_visible:
        return _has_label(now, done_when.value)
    if done_when.kind is DoneWhenKind.element_gone:
        return not _has_label(now, done_when.value)
    own = _label_key(prev.label or "")
    wanted = done_when.value.strip().casefold()
    return any(
        _label_key(e.label) == own and (e.state or "").strip().casefold() == wanted
        for e in now.elements
    )


def classify_transition(prev: Visit, now: ScreenSnapshot) -> Transition:
    """app_switched (another package), expected_reached (prev's done_when holds), unchanged
    (the same screen_key), else wrong_screen. A switch that reached its state on an otherwise
    unchanged screen counts as reached.
    """
    if now.package != prev.package:
        return Transition.app_switched
    changed = screen_key(now) != prev.screen_key
    if _reached(prev, now, changed):
        return Transition.expected_reached
    return Transition.wrong_screen if changed else Transition.unchanged


def mark_dead_end(visits: Sequence[Visit]) -> int | None:
    """For a go_back being given: mark the visit that led to this screen as a dead end, the
    latest tap or type not already marked. Its index, or None if there is none.
    """
    for index in range(len(visits) - 1, -1, -1):
        visit = visits[index]
        if visit.action in _LED_SOMEWHERE and not visit.dead_end:
            visit.dead_end = True
            return index
    return None


def _rendered(visit: Visit) -> str:
    label = f"⟦{_screen_text(visit.label or '')}⟧"
    if visit.action == "go_back":
        text = "went back (goal not there)"
    elif visit.action == "scroll":
        text = "scrolled down"
    elif visit.action == "type":
        text = f"typed in {label}"
    else:
        text = f"tapped {label}"
    return f"{text} (did not work)" if visit.result == "not_done" else text


def render_visits(visits: Sequence[Visit]) -> str:
    """One line for the planner, e.g. "Visited in this task: Settings → tapped ⟦Sound &
    vibration⟧ → went back (goal not there)": the first shown screen's title (else its
    package), then each of the last MAX_RENDERED_VISITS visits. "" without visits. Screen
    text is cleaned as in the prompt's <screen>. Never the typed words.
    """
    shown = list(visits)[-MAX_RENDERED_VISITS:]
    if not shown:
        return ""
    start = _screen_text(shown[0].title or shown[0].package)
    return " → ".join([f"Visited in this task: {start}", *map(_rendered, shown)])


def _expected(done_when: DoneWhen | None) -> str:
    if done_when is None or done_when.kind is DoneWhenKind.screen_changed:
        return DoneWhenKind.screen_changed.value
    return f'{done_when.kind.value} "{_screen_text(done_when.value)}"'


def render_discrepancy(prev: Visit, now: ScreenSnapshot, transition: Transition) -> str:
    """`Last step: expected <done_when>, observed <transition> (title: <title>)`."""
    title = "none" if now.title is None else _screen_text(now.title)
    return (
        f"Last step: expected {_expected(prev.done_when)}, observed {transition} (title: {title})"
    )
