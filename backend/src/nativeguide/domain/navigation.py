"""Session-only task state (B4): the steps given in this task as visits, what the screen did
after the last one, and how both are shown to the planner. Pure; nothing here is logged.

Visits live in the session only, are cleared with the goal and never stored anywhere else
(no persistent screen history). screen_key holds no readable label. Titles and labels shown to
the planner are cut to MAX_FEEDBACK_LABEL_CHARS and quoted: they are untrusted screen text.
"""

from collections.abc import Sequence
from dataclasses import dataclass
from enum import StrEnum

from nativeguide.domain.guards import _label_key
from nativeguide.domain.models import DoneWhen, DoneWhenKind, ScreenSnapshot
from nativeguide.domain.prompt import MAX_FEEDBACK_LABEL_CHARS, _screen_text
from nativeguide.domain.verifier import is_counted_failure, screen_key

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
    transition: str | None = None
    """What the screen did after this step (a Transition), set with its result."""
    left_screen: bool = False
    """The screen or the app was another when its result arrived: the step acted beyond the
    screen it was given on. A switch set, or a section expanded, in place did not."""
    goal_not_there: bool = False
    """For a go_back: it marked the step that opened the screen it left as a dead end."""
    counted: bool = True
    """Its failure counts toward the verifier's repeat limit; an answer can forgive it."""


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
    """expected_reached when prev's text_visible shows (in any app, as on the phone: "open the
    app" steps need it); else app_switched (another package), expected_reached (prev's
    done_when holds), unchanged (the same screen_key), else wrong_screen. A switch that reached
    its state on an otherwise unchanged screen counts as reached.
    """
    done_when = prev.done_when
    if (
        done_when is not None
        and done_when.kind is DoneWhenKind.text_visible
        and _has_label(now, done_when.value)
    ):
        return Transition.expected_reached
    if now.package != prev.package:
        return Transition.app_switched
    changed = screen_key(now) != prev.screen_key
    if _reached(prev, now, changed):
        return Transition.expected_reached
    return Transition.wrong_screen if changed else Transition.unchanged


def record_result(visit: Visit, result: str, now: ScreenSnapshot) -> None:
    """The phone's result for `visit`'s step, with what the screen `now` shows against it."""
    visit.result = result
    visit.transition = classify_transition(visit, now)
    visit.left_screen = now.package != visit.package or screen_key(now) != visit.screen_key


def forgive_failures(visits: Sequence[Visit]) -> None:
    """For the person's answer to the planner's question: of each step's counted failures
    (the same screen_key, label and action), only the latest still counts. A step blocked
    after REPEATS_ALLOWED failures gets one more try per answer, and a failure after that
    blocks it again. Dead ends are kept.
    """
    seen: set[tuple[str, str, str]] = set()
    for visit in reversed(visits):
        if not is_counted_failure(visit):
            continue
        step = (visit.screen_key, _label_key(visit.label or ""), visit.action)
        if step in seen:
            visit.counted = False
        seen.add(step)


def _acted_in_place(visit: Visit) -> bool:
    """Done without leaving its screen (a switch, an expander), or not done with the screen
    unchanged (the tap had no effect): either way, it did not open the screen shown now."""
    if visit.result == "done":
        return not visit.left_screen
    return visit.result == "not_done" and visit.transition == Transition.unchanged


def mark_dead_end(visits: Sequence[Visit]) -> int | None:
    """For a go_back being given: mark the step that opened this screen as a dead end. Its
    index, or None.

    From the latest visit back, scrolls, go_backs, steps already marked and steps that acted
    in place are passed over. The first other tap or type is marked only if the phone checked
    it as done and the screen then was another: it led here. Otherwise (not done on another
    screen, skipped, or no result yet) the person, not that step, brought them here, and
    nothing is marked: the right option must stay open.
    """
    for index in range(len(visits) - 1, -1, -1):
        visit = visits[index]
        if visit.action not in _LED_SOMEWHERE or visit.dead_end or _acted_in_place(visit):
            continue
        if visit.result == "done" and visit.left_screen:
            visit.dead_end = True
            return index
        return None
    return None


def _capped(text: str) -> str:
    """Screen text for these lines: whitespace folded to single spaces (so it never starts a
    line of its own), cut to MAX_FEEDBACK_LABEL_CHARS, then cleaned."""
    return _screen_text(" ".join(text.split())[:MAX_FEEDBACK_LABEL_CHARS])


def _quoted(text: str) -> str:
    """A title or done_when value, capped and in double quotes it cannot close."""
    return '"' + _capped(text).replace('"', "'") + '"'


def _rendered(visit: Visit) -> str:
    label = f"⟦{_capped(visit.label or '')}⟧"
    if visit.action == "go_back":
        text = "went back (goal not there)" if visit.goal_not_there else "went back"
    elif visit.action == "scroll":
        text = "scrolled down"
    elif visit.action == "type":
        text = f"typed in {label}"
    else:
        text = f"tapped {label}"
    if visit.result != "not_done":
        return text
    # The person may have tapped something else: the step itself may still be right.
    return f"{text} (another screen opened)" if visit.left_screen else f"{text} (did not work)"


def render_visits(visits: Sequence[Visit]) -> str:
    """One line for the planner, e.g. 'Visited in this task: "Settings" → tapped ⟦Sound &
    vibration⟧ → went back (goal not there)': the first shown screen's title (else its
    package), then each of the last MAX_RENDERED_VISITS visits. "" without visits. Screen
    text is capped and cleaned as in the prompt's <screen>. Never the typed words.
    """
    shown = list(visits)[-MAX_RENDERED_VISITS:]
    if not shown:
        return ""
    start = _quoted(shown[0].title or shown[0].package)
    return " → ".join([f"Visited in this task: {start}", *map(_rendered, shown)])


def _expected(done_when: DoneWhen | None) -> str:
    if done_when is None or done_when.kind is DoneWhenKind.screen_changed:
        return DoneWhenKind.screen_changed.value
    return f"{done_when.kind.value} {_quoted(done_when.value)}"


def render_discrepancy(prev: Visit, now: ScreenSnapshot, transition: Transition) -> str:
    """`Last step: expected <done_when>, observed <transition> (title: "<title>")`."""
    title = "none" if now.title is None else _quoted(now.title)
    return (
        f"Last step: expected {_expected(prev.done_when)}, observed {transition} (title: {title})"
    )
