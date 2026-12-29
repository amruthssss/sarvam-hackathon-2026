"""The deterministic verifier (B3): checks a guarded decision against the screen, the goal and
the visits of this task, before anything is said."""

import re
from dataclasses import dataclass

import pytest

from nativeguide.domain.guards import GuardFailure
from nativeguide.domain.models import (
    DoneWhen,
    DoneWhenKind,
    PlannerDecision,
    ScreenSnapshot,
    UiElement,
)
from nativeguide.domain.verifier import VisitView, screen_key, verify_step

F = GuardFailure
LIST_BOUNDS = (0, 300, 1080, 2000)


@dataclass
class Visit:
    screen_key: str
    label: str | None
    action: str
    result: str | None = None
    dead_end: bool = False


def item(id: str, label: str, role: str = "button", clickable: bool = True) -> UiElement:
    return UiElement(id=id, role=role, label=label, bounds=(0, 300, 1080, 450), clickable=clickable)


def screen(
    *elements: UiElement, more_below: bool = False, title: str | None = "Settings"
) -> ScreenSnapshot:
    return ScreenSnapshot(
        package="com.android.settings",
        title=title,
        elements=list(elements)
        or [
            item("e1", "Display"),
            item("e7", "Sound & vibration"),
            item("e9", "Search settings", "edit"),
        ],
        more_below=more_below,
        more_below_bounds=LIST_BOUNDS if more_below else None,
    )


def step(
    instruction: str = "Tap ⟦Display⟧.",
    element_id: str = "e1",
    action: str = "tap",
    status: str = "next_step",
    text_to_type: str | None = None,
) -> PlannerDecision:
    return PlannerDecision.model_validate(
        {
            "status": status,
            "element_id": element_id,
            "action": action,
            "instruction": instruction,
            "done_when": DoneWhen(kind=DoneWhenKind.screen_changed, value=""),
            "text_to_type": text_to_type,
        }
    )


def type_step(
    text: str | None, element_id: str = "e9", label: str = "Search settings"
) -> PlannerDecision:
    return step(f"Type in ⟦{label}⟧.", element_id, "type", text_to_type=text)


def verify(
    decision: PlannerDecision,
    on: ScreenSnapshot | None = None,
    goal: str = "Make the text bigger",
    visits: list[Visit] | None = None,
) -> list[GuardFailure]:
    return verify_step(decision, on or screen(), [goal], visits or [])


# --- scroll --------------------------------------------------------------------


def test_scroll_needs_more_below() -> None:
    scroll = step("Scroll down the list.", "e1", "scroll")

    assert verify(scroll, screen(more_below=False)) == [F.scroll_without_more]
    assert verify(scroll, screen(more_below=True)) == []


# --- type ----------------------------------------------------------------------


def test_type_needs_edit_target() -> None:
    assert verify(step("Type in ⟦Display⟧.", "e1", "type")) == [F.type_target_not_edit]
    assert verify(type_step(None)) == []


def test_type_text_secret_or_digits() -> None:
    youtube = screen(item("e3", "Search YouTube", "edit"))
    search = type_step("cooking videos", "e3", "Search YouTube")

    assert verify(type_step("OTP 482913"), goal="search settings") == [F.unsafe_type_text]
    assert verify(search, youtube, goal="search cooking videos on YouTube") == []


@pytest.mark.parametrize("text", ["୫୬୦୦୦୧", "५६०००१", "560001", "5 6 0 0 0 1"])
def test_type_digits_any_script_must_come_from_goal(text: str) -> None:
    pincode = screen(item("e4", "House number", "edit"))
    typed = type_step(text, "e4", "House number")

    assert verify(typed, pincode, goal="set my pincode") == [F.unsafe_type_text]
    assert verify(typed, pincode, goal="set my pincode to 560001") == []
    assert verify(typed, pincode, goal="set my pincode to ५६०००१") == []


def test_devanagari_digits_absent_from_the_goal_are_unsafe() -> None:
    pincode = screen(item("e4", "House number", "edit"))

    assert verify(
        type_step("५६००", "e4", "House number"), pincode, goal="set my pincode to 5601"
    ) == [F.unsafe_type_text]


def test_part_of_a_number_in_the_goal_is_not_its_own_number() -> None:
    pincode = screen(item("e4", "House number", "edit"))

    assert verify(type_step("560", "e4", "House number"), pincode, goal="pincode 560001") == [
        F.unsafe_type_text
    ]
    assert verify(type_step("560001", "e4", "House number"), pincode, goal="pincode 560 001") == []


@pytest.mark.parametrize(
    "text",
    [
        "cooking\nvideos",
        "cooking videos\r",
        "cooking\u2028videos",
        "cooking\u2029videos",
        "a\tb",
        "a\x00b",
        "a\x85b",
    ],
)
def test_type_text_with_newline_is_unsafe(text: str) -> None:
    # A newline can make some apps press Send; no control character is ever typed.
    youtube = screen(item("e3", "Search YouTube", "edit"))

    assert verify(type_step(text, "e3", "Search YouTube"), youtube, goal=f"search {text}") == [
        F.unsafe_type_text
    ]


def test_a_type_step_without_text_has_nothing_to_check() -> None:
    assert verify(type_step(None, "e9"), goal="find wifi") == []


@pytest.mark.parametrize(
    "label",
    [
        "UPI ID",
        "Enter OTP",
        "Card number",
        "MPIN",
        "ಪಾಸ್ವರ್ಡ್",
        # The phone typing review's additions (29 Dec), the same on both sides.
        "Enter code",
        "Verification code",
        "Security code",
        "Cardholder name",
        "Expiry (MM/YY)",
        "Expiration date",
        "MM/YY",
        # India's postal "PIN code" is refused too: fail-safe, the person types it.
        "Pincode",
    ],
)
def test_sensitive_field_by_label_or_hint(label: str) -> None:
    # On the phone an edit field's label is its hint (SnapshotBuilder.editableLabel).
    field = screen(item("e5", label, "edit"))

    assert verify(type_step("ravi", "e5", label), field, goal="type ravi") == [F.sensitive_field]


@pytest.mark.parametrize("label", ["Shopping list", "Company name", "Search"])
def test_ordinary_fields_are_not_sensitive(label: str) -> None:
    field = screen(item("e5", label, "edit"))

    assert verify(type_step("ravi", "e5", label), field, goal="type ravi") == []


def test_sensitive_field_counts_only_when_text_is_offered() -> None:
    field = screen(item("e5", "Enter OTP", "edit"))

    assert verify(type_step(None, "e5", "Enter OTP"), field) == []


# --- visits of this task -------------------------------------------------------


def test_repeated_without_progress() -> None:
    here = screen_key(screen())
    tried = [Visit(here, "Display", "tap", result="not_done")]

    assert verify(step(), visits=tried) == [F.repeated_without_progress]
    assert verify(step(), visits=[Visit(here, "Display", "tap", result="done")]) == []
    assert verify(step(), visits=[Visit("0" * 16, "Display", "tap", result="not_done")]) == []
    assert verify(step(), visits=[Visit(here, "Sound & vibration", "tap", result="not_done")]) == []


def test_dead_end_revisit() -> None:
    here = screen_key(screen())
    sound = step("Tap ⟦Sound & vibration⟧.", "e7")

    assert verify(sound, visits=[Visit(here, "Sound & vibration", "tap", dead_end=True)]) == [
        F.dead_end_revisit
    ]
    assert verify(sound, visits=[Visit(here, "Sound & vibration", "tap", dead_end=False)]) == []
    assert verify(step(), visits=[Visit(here, "Sound & vibration", "tap", dead_end=True)]) == []


def test_go_back_is_never_blocked_by_earlier_visits() -> None:
    here = screen_key(screen())
    back = step("Tap ⟦Display⟧ to go back.", "e1", "go_back")
    visits = [Visit(here, "Display", "go_back", result="not_done", dead_end=True)]

    assert verify(back, visits=visits) == []


def test_a_test_visit_satisfies_the_visit_view() -> None:
    view: VisitView = Visit("k", None, "tap")
    assert view.label is None


# --- the quoted label belongs to the target ------------------------------------


def test_label_must_belong_to_target() -> None:
    assert verify(step("Tap ⟦Display⟧", "e7")) == [F.label_not_target]
    assert verify(step("Tap ⟦Sound & vibration⟧", "e7")) == []


def test_a_landmark_may_be_quoted_beside_the_target() -> None:
    assert verify(step("Below ⟦Display⟧, tap ⟦Sound & vibration⟧.", "e7")) == []


def test_a_type_step_quotes_its_field() -> None:
    assert verify(step("Type in ⟦Display⟧.", "e9", "type")) == [F.label_not_target]


def test_a_tap_step_that_quotes_nothing_names_no_target() -> None:
    assert verify(step("Tap the second row.", "e7")) == [F.label_not_target]


@pytest.mark.parametrize("action", ["scroll", "go_back"])
def test_scroll_and_go_back_may_quote_other_labels(action: str) -> None:
    assert verify(step("Go towards ⟦Display⟧.", "e7", action), screen(more_below=True)) == []


def test_labels_match_as_on_the_phone() -> None:
    # Zero-width joiners are optional in Indic spelling; whitespace runs collapse.
    kannada = screen(item("e2", "ಸೌಂಡ್\u200c ಮತ್ತು  ವೈಬ್ರೇಷನ್"))

    assert verify(step("⟦ಸೌಂಡ್ ಮತ್ತು ವೈಬ್ರೇಷನ್⟧ ಒತ್ತಿ.", "e2"), kannada) == []


# --- what is not checked -------------------------------------------------------


@pytest.mark.parametrize("status", ["task_done", "need_user", "cannot_see"])
def test_only_next_steps_are_verified(status: str) -> None:
    decision = step("Which app?", "", "none", status)

    assert (
        verify(decision, visits=[Visit(screen_key(screen()), "", "none", "not_done", True)]) == []
    )


def test_an_unknown_target_is_left_to_the_guards() -> None:
    assert verify(step("Tap ⟦Display⟧.", "e99")) == []
    assert verify(step("Type in ⟦Display⟧.", "e99", "type", text_to_type="OTP 1234")) == [
        F.unsafe_type_text
    ]


def test_failures_come_in_declaration_order() -> None:
    here = screen_key(screen())
    visits = [Visit(here, "Display", "type", result="not_done", dead_end=True)]
    typed = step("Type in ⟦Sound & vibration⟧.", "e1", "type", text_to_type="OTP 4821")

    result = verify(typed, visits=visits)

    assert result == [
        F.type_target_not_edit,
        F.unsafe_type_text,
        F.repeated_without_progress,
        F.dead_end_revisit,
        F.label_not_target,
    ]
    assert result == sorted(result, key=list(GuardFailure).index)


# --- screen_key ----------------------------------------------------------------


def test_screen_key_hides_labels() -> None:
    labels = ["Display", "Sound & vibration", "Wi-Fi", "ಬ್ಲೂಟೂತ್", "Battery"]
    shown = screen(*(item(f"e{n}", label) for n, label in enumerate(labels)), title="Settings")

    key = screen_key(shown)

    assert re.fullmatch(r"[0-9a-f]{16}", key)
    assert not any(label.casefold() in key for label in [*labels, "Settings", "android"])


def test_screen_key_is_the_same_for_the_same_screen_in_any_order() -> None:
    first = screen(item("e1", "Display"), item("e2", "Battery"))
    again = screen(item("e9", "Battery"), item("e8", "Display"))

    assert screen_key(first) == screen_key(again)


def test_screen_key_reads_package_title_and_the_first_twelve_labels() -> None:
    labels = [f"Row {n}" for n in range(14)]
    base = screen(*(item(f"e{n}", label) for n, label in enumerate(labels)))
    past_twelve = screen(
        *(item(f"e{n}", label) for n, label in enumerate(labels[:12] + ["X", "Y"]))
    )
    other_title = screen(*base.elements, title="Display")
    other_row = screen(*(item(f"e{n}", label) for n, label in enumerate(["Other", *labels[1:]])))
    other_app = base.model_copy(update={"package": "com.google.android.youtube"})

    assert screen_key(past_twelve) == screen_key(base)
    assert len({screen_key(s) for s in (base, other_title, other_row, other_app)}) == 4


def test_screen_key_skips_blank_labels() -> None:
    with_icons = screen(item("e0", ""), item("e1", "Display"), item("e2", ""))

    assert screen_key(with_icons) == screen_key(screen(item("e1", "Display")))
