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
from nativeguide.domain.verifier import (
    VisitView,
    is_sensitive_field,
    screen_key,
    states_unquoted_number,
    unsafe_type_text,
    verify_step,
)

F = GuardFailure
LIST_BOUNDS = (0, 300, 1080, 2000)


@dataclass
class Visit:
    screen_key: str
    label: str | None
    action: str
    result: str | None = None
    dead_end: bool = False
    transition: str | None = None
    counted: bool = True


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


@pytest.mark.parametrize("text", ["୧୨୩", "१२३", "123", "1 23"])
def test_type_digits_any_script_must_come_from_goal(text: str) -> None:
    flat = screen(item("e4", "House number", "edit"))
    typed = type_step(text, "e4", "House number")

    assert verify(typed, flat, goal="set my house number") == [F.unsafe_type_text]
    assert verify(typed, flat, goal="set my house number to 123") == []
    assert verify(typed, flat, goal="set my house number to १२३") == []


def test_devanagari_digits_absent_from_the_goal_are_unsafe() -> None:
    flat = screen(item("e4", "House number", "edit"))

    assert verify(type_step("५६०", "e4", "House number"), flat, goal="house number 561") == [
        F.unsafe_type_text
    ]


def test_part_of_a_number_in_the_goal_is_not_its_own_number() -> None:
    flat = screen(item("e4", "House number", "edit"))

    assert verify(type_step("56", "e4", "House number"), flat, goal="house number 560") == [
        F.unsafe_type_text
    ]
    assert verify(type_step("560", "e4", "House number"), flat, goal="house number 5 60") == []


SEPARATED_CODES = ["4, 8, 2, 9, 1, 3", "482.913", "482,913", "48/29/13", "48_29_13", "4.8.2.9.1.3"]


# Review B5 I1 (29 Dec), overriding plan B3's test that typed a 6-digit pincode from the goal:
# a run of 4 or more digits may be a code the person was told to read out, so it is never
# offered. The step stays and the person types it (TYPE_YOURSELF).
@pytest.mark.parametrize(
    "text",
    [
        "୫୬୦୦୦୧",
        "५६०००१",
        "560001",
        "5 6 0 0 0 1",
        "560-001",
        "56\u201300\u201301",
        "1234",
        "12 34",
        "zz 48 21",
        # Review round 4, I-1: digits a person reads out one by one, as speech-to-text writes
        # them (the scrub's OtpFilter rule, scrub.has_code).
        *SEPARATED_CODES,
    ],
)
def test_four_or_more_digits_are_never_typed(text: str) -> None:
    pincode = screen(item("e4", "House number", "edit"))
    typed = type_step(text, "e4", "House number")

    assert verify(typed, pincode, goal=f"set it to {text}") == [F.unsafe_type_text]
    assert unsafe_type_text(text, [text])


@pytest.mark.parametrize("digits", ["482913", *SEPARATED_CODES])
def test_a_dictated_code_is_never_typed_into_a_field_with_no_keyword(digits: str) -> None:
    # The reviewer's case: no secret word in the goal or the label, only the digits.
    box = screen(item("e6", "Enter the 6 digit number we sent", "edit"))
    code = type_step(digits, "e6", "Enter the 6 digit number we sent")

    assert verify(code, box, goal=f"type {digits}") == [F.unsafe_type_text]


@pytest.mark.parametrize(
    ("text", "goal"),
    [
        ("cooking \u27e6videos\u27e7", "search cooking videos"),
        ("cooking \u27e6videos", "search cooking videos"),
        ("www.free-recharge.in", "open www.free-recharge.in"),
        ("youtube.com", "open youtube.com"),
    ],
    ids=["markers", "one_marker", "web_address", "domain"],
)
def test_markers_and_web_addresses_are_never_typed(text: str, goal: str) -> None:
    # Review round 4: m-2, the words are added to the spoken line, which never holds a marker
    # character; m-3, Guard A keeps web addresses out of everything the guide says.
    youtube = screen(item("e3", "Search YouTube", "edit"))

    assert verify(type_step(text, "e3", "Search YouTube"), youtube, goal=goal) == [
        F.unsafe_type_text
    ]


def test_short_numbers_apart_may_be_typed() -> None:
    flat = screen(item("e4", "Address", "edit"))
    typed = type_step("flat 123 floor 4", "e4", "Address")

    assert verify(typed, flat, goal="my address is flat 123 floor 4") == []


@pytest.mark.parametrize(
    ("text", "goal"),
    [
        ("ravi@gmail.com", "log in with ravi@gmail.com"),
        ("98.765.432.10", "call 98.765.432.10"),
        ("+91 98-765-432", "call +91 98-765-432"),
        ("Rs 500", "send Rs 500"),
        ("₹50", "pay ₹50"),
        ("₹५०", "pay ₹५०"),
        ("50 INR", "send 50 INR"),
    ],
    ids=["email", "phone_dots", "phone_dashes", "rupees", "rupee_sign", "indic_digits", "inr"],
)
def test_email_phone_and_money_are_never_typed(text: str, goal: str) -> None:
    # Review B5 I1: Guard A's email, phone and money patterns, read on the typed words too.
    youtube = screen(item("e3", "Search YouTube", "edit"))

    assert verify(type_step(text, "e3", "Search YouTube"), youtube, goal=goal) == [
        F.unsafe_type_text
    ]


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


# Fix round 1, M2: the phone's TypeCheck inputs (refusesTheBackendVerifiersWords), so the two
# lists cannot drift apart.
@pytest.mark.parametrize(
    "label",
    [
        "Bank name",
        "Net banking user ID",
        "Secret question",
        "Passphrase",
        "Passport number",
        "Date of birth",
        "DOB",
        "D.O.B",
        "Customer ID",
        "customer-id",
    ],
)
def test_bank_secret_and_identity_fields_are_sensitive(label: str) -> None:
    assert is_sensitive_field(label)


@pytest.mark.parametrize(
    "label", ["Adobe apps", "Doberman puppies", "Customer reviews", "Birthday cakes"]
)
def test_words_that_only_look_like_identity_fields_are_not_sensitive(label: str) -> None:
    assert not is_sensitive_field(label)


@pytest.mark.parametrize("label", ["Shopping list", "Company name", "Search"])
def test_ordinary_fields_are_not_sensitive(label: str) -> None:
    field = screen(item("e5", label, "edit"))

    assert verify(type_step("ravi", "e5", label), field, goal="type ravi") == []


def test_sensitive_field_counts_only_when_text_is_offered() -> None:
    field = screen(item("e5", "Enter OTP", "edit"))

    assert verify(type_step(None, "e5", "Enter OTP"), field) == []


# --- visits of this task -------------------------------------------------------


def no_effect(key: str, label: str = "Display", action: str = "tap") -> Visit:
    """A step the phone checked as not_done, after which the screen was the same."""
    return Visit(key, label, action, result="not_done", transition="unchanged")


def test_repeated_without_progress() -> None:
    here = screen_key(screen())
    tried = [no_effect(here), no_effect(here)]

    assert verify(step(), visits=tried) == [F.repeated_without_progress]
    assert verify(step(), visits=[no_effect(here), Visit(here, "Display", "tap", "done")]) == []
    assert verify(step(), visits=[no_effect("0" * 16), no_effect("0" * 16)]) == []
    other = [no_effect(here, "Sound & vibration"), no_effect(here, "Sound & vibration")]
    assert verify(step(), visits=other) == []


def test_a_step_may_be_repeated_once_on_an_unchanged_screen() -> None:
    # Fix round 1, I1: after the phone's 45 s timeout the person may simply not have tapped yet.
    here = screen_key(screen())

    assert verify(step(), visits=[no_effect(here)]) == []
    assert verify(step(), visits=[no_effect(here), no_effect(here)]) == [
        F.repeated_without_progress
    ]


@pytest.mark.parametrize("transition", ["wrong_screen", "app_switched"])
def test_a_not_done_that_left_the_screen_counts_toward_the_repeat_limit(transition: str) -> None:
    # Fix round 1, C1: one not_done on another screen may be the person tapping something
    # else, so the step may be given again. Fix round 2, N1: it may also be a real dead end
    # (the wrong row, its predicted label missing), so a second failure means need_user.
    here = screen_key(screen())
    left = Visit(here, "Display", "tap", "not_done", transition=transition)

    assert verify(step(), visits=[left]) == []
    assert verify(step(), visits=[left, left]) == [F.repeated_without_progress]
    assert verify(step(), visits=[left, no_effect(here)]) == [F.repeated_without_progress]


@pytest.mark.parametrize("transition", ["expected_reached", None])
def test_a_not_done_the_server_saw_reach_its_screen_is_no_repeat(transition: str | None) -> None:
    # The phone and the server disagree; the "Last step" line shows it to the planner.
    here = screen_key(screen())
    reached = [Visit(here, "Display", "tap", "not_done", transition=transition)] * 3

    assert verify(step(), visits=reached) == []


def test_visits_match_only_the_same_action() -> None:
    # Fix round 1, M4: a failed tap on a row does not block a scroll anchored on it.
    here = screen_key(screen(more_below=True))
    taps = [no_effect(here), no_effect(here)]
    dead_tap = [Visit(here, "Display", "tap", "done", dead_end=True)]
    scroll = step("Scroll down.", "e1", "scroll")

    assert verify(scroll, screen(more_below=True), visits=taps + dead_tap) == []
    assert verify(
        scroll, screen(more_below=True), visits=[no_effect(here, action="scroll")] * 2
    ) == [F.repeated_without_progress]


def test_blank_labels_never_match_a_visit() -> None:
    # Fix round 1, M4: one unlabelled icon is not every unlabelled icon. Fix round 2, m1: the
    # visits are scrolls, like the step, so only the blank-label rule keeps them apart.
    icons = screen(item("e1", ""), item("e2", ""))
    here = screen_key(icons)
    visits = [
        no_effect(here, "", "scroll"),
        no_effect(here, "", "scroll"),
        Visit(here, "", "scroll", "done", dead_end=True),
    ]
    scroll_on_icon = step("Scroll down.", "e2", "scroll")

    assert (
        verify(scroll_on_icon, icons.model_copy(update={"more_below": True}), visits=visits) == []
    )


def test_dead_end_revisit() -> None:
    here = screen_key(screen())
    sound = step("Tap ⟦Sound & vibration⟧.", "e7")

    assert verify(sound, visits=[Visit(here, "Sound & vibration", "tap", dead_end=True)]) == [
        F.dead_end_revisit
    ]
    typed = [Visit(here, "Sound & vibration", "type", dead_end=True)]
    assert verify(sound, visits=typed) == []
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


def test_extra_quoted_label_not_target_rejected() -> None:
    # Fix round 1, I3: every quote in a tap or type step is the target's own label; the
    # highlight makes a landmark unnecessary, and a wrong one is said beside the right one.
    assert verify(step("Tap ⟦Display⟧, just above ⟦Sound & vibration⟧.", "e7")) == [
        F.label_not_target
    ]
    assert verify(step("Tap ⟦Display⟧ or ⟦Sound & vibration⟧.", "e7")) == [F.label_not_target]
    assert verify(step("Below ⟦Display⟧, tap ⟦Sound & vibration⟧.", "e7")) == [F.label_not_target]
    assert verify(step("Tap ⟦Sound & vibration⟧, then wait.", "e7")) == []
    assert verify(step("Tap ⟦Sound & vibration⟧ (⟦Sound & vibration⟧).", "e7")) == []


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
    visits = [Visit(here, "Display", "type", "not_done", True, "unchanged")] * 2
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


def test_screen_key_stable_when_summary_changes() -> None:
    # Fix round 1, M3: the battery summary under its row changes; the screen does not.
    def settings(battery: str) -> ScreenSnapshot:
        return screen(
            item("e1", "Display"),
            item("e2", "Battery"),
            item("e3", battery, "text", clickable=False),
        )

    assert screen_key(settings("85%")) == screen_key(settings("84% - about 9 hr left"))
    assert screen_key(settings("85%")) != screen_key(screen(item("e1", "Display")))


def test_screen_key_masks_digits() -> None:
    # A counter in a button or the title ("3 new") is the same screen with another number.
    def inbox(count: str) -> ScreenSnapshot:
        return screen(item("e1", f"Unread ({count})"), item("e2", "Compose"), title=f"{count} new")

    assert screen_key(inbox("3")) == screen_key(inbox("12")) == screen_key(inbox("٣"))
    assert screen_key(inbox("3")) != screen_key(screen(item("e1", "Unread"), item("e2", "Compose")))


def test_screen_key_skips_blank_labels() -> None:
    with_icons = screen(item("e0", ""), item("e1", "Display"), item("e2", ""))

    assert screen_key(with_icons) == screen_key(screen(item("e1", "Display")))


# --- B5: 1 to 100 characters ---------------------------------------------------


def test_text_to_type_is_1_to_100_characters() -> None:
    youtube = screen(item("e3", "Search YouTube", "edit"))
    words = "a" * 99 + "😀"  # 100 code points, as the phone counts them

    def typed(text: str) -> list[GuardFailure]:
        return verify(type_step(text, "e3", "Search YouTube"), youtube, goal=f"search {text}")

    assert typed(words) == []
    assert typed(words + "b") == [F.unsafe_type_text]
    # A blank text reads as null on the model; one that got here anyway is never offered.
    blank = type_step("x", "e3", "Search YouTube").model_copy(update={"text_to_type": "  "})
    assert verify(blank, youtube) == [F.unsafe_type_text]


# --- Round 3: the phone's TypeCheckTest inputs, mirrored ------------------------------------
# Copied verbatim from android/app/src/test/kotlin/app/nativeguide/typing/TypeCheckTest.kt (the
# test named in each comment), so the phone's TypeCheck and this verifier refuse the same labels
# and the same words. Kotlin's surrogate pairs are written as one code point here.

PHONE_SENSITIVE_HINTS = [  # refusesSensitiveHint
    "Enter UPI PIN",
    "Password", "New passcode", "Enter OTP", "One-time password", "PIN", "Enter MPIN", "CVV", "CVC",
    "Card number", "Debit cards", "UPI ID", "Enter VPA", "Amount", "Account number", "IFSC code",
    "Aadhaar number", "Aadhar", "PAN", "SSN",
    "Enter code", "Verification code", "Security code", "Cardholder name", "Expiry (MM/YY)",
    "Expiration date",
    "MM / YY", "mm / yyyy", "Valid thru", "VALID THROUGH",
    "पासवर्ड डालें", "ओटीपी", "अपना पिन", "ಪಾಸ್\u200cವರ್ಡ್", "ಒಟಿಪಿ ನಮೂದಿಸಿ", "ಪಿನ್",
]  # fmt: skip
PHONE_INDIC_WORDS = [  # refusesHindiAndKannadaSecretWords
    "कार्ड", "ಕಾರ್ಡ್", "खाता", "ಖಾತೆ", "राशि", "ರಕಂ", "ಮೊತ್ತ", "आधार", "ಆಧಾರ್", "यूपीआई", "ಯುಪಿಐ",
    "समाप्ति", "ಮುಕ್ತಾಯ", "सत्यापन", "ಪರಿಶೀಲನೆ",
    "कार्ड नंबर", "ಕಾರ್ಡ್ ಸಂಖ್ಯೆ", "खाता संख्या", "ಖಾತೆ ಸಂಖ್ಯೆ", "राशि दर्ज करें", "ಮೊತ್ತ ನಮೂದಿಸಿ",
    "आधार संख्या", "ಆಧಾರ್ ಸಂಖ್ಯೆ", "यूपीआई आईडी", "ಯುಪಿಐ ಐಡಿ", "समाप्ति तिथि", "ಮುಕ್ತಾಯ ದಿನಾಂಕ",
    "ಪರಿಶೀಲನಾ ಸಂಖ್ಯೆ",
]  # fmt: skip
PHONE_SPELLED_OTP = [  # refusesOtpSpelledWithDotsOrSpaces
    "ओ.टी.पी", "ओ टी पी", "O.T.P", "o t p",
    "ओ-टी-पी", "ओ॰टी॰पी॰", "Enter O.T.P.", "O - T - P", "ಒ.ಟಿ.ಪಿ", "ಓ ಟಿ ಪಿ ನಮೂದಿಸಿ",
    "O.T.P number", "Enter O T P here", "Enter O.T.P. sent to your phone", "O-T-P received on SMS",
    "ओ.टी.पी नंबर", "6 digit O T P",
]  # fmt: skip
PHONE_NOT_SPELLED_OTP = ["Stop in", "Hot pot recipes", "Top picks", "ऐप को डाउनलोड करें"]
PHONE_SPELLED_CVV_PIN_UPI = [  # refusesCvvPinAndUpiSpelledOut
    "C V V", "C.V.V", "P.I.N", "U.P.I", "Enter C V V", "c.v.v. number", "U.P.I ID",
    "Your P I N please", "C-V-C", "सी वी वी", "ಯು.ಪಿ.ಐ ಐಡಿ",
]  # fmt: skip
PHONE_NOT_SPELLED_CVV_PIN_UPI = [
    "Stop in", "Sign up in seconds", "Spinach recipes", "Opinion polls", "Group items",
    "Hot pot recipes",
]  # fmt: skip
PHONE_INFLECTED = [  # refusesInflectedHindiAndKannadaWords
    "ಕಾರ್ಡಿನ ಸಂಖ್ಯೆ", "ಆಧಾರನ್ನು ನಮೂದಿಸಿ", "ಪಿನನ್ನು ನಮೂದಿಸಿ", "ಕೋಡನ್ನು ನಮೂದಿಸಿ",
    "ಪಾಸ್ವರ್ಡನ್ನು ನಮೂದಿಸಿ", "ಪಾಸ್ಕೋಡನ್ನು ನಮೂದಿಸಿ", "ರಕಮನ್ನು ನಮೂದಿಸಿ", "खाते का नंबर",
    "खातों की सूची",
    "ಖಾತೆಯ ಸಂಖ್ಯೆ", "ಮೊತ್ತವನ್ನು ನಮೂದಿಸಿ", "ಮುಕ್ತಾಯದ ದಿನಾಂಕ", "ಯುಪಿಐನ ಐಡಿ", "ಪರಿಶೀಲನೆಗಾಗಿ",
    "कार्डों", "राशियाँ", "आधार के अंक", "यूपीआई से", "समाप्ति की तिथि", "सत्यापन के लिए",
]  # fmt: skip
PHONE_PLAIN_FIELDS = [  # allowsPlainSearchField
    "Search YouTube", "Search", "Search shopping", "Start typing", "Company name",
    "Search or type web address", "खोजें", "YouTube पर खोजें", "ಹುಡುಕಿ",
]  # fmt: skip
PHONE_INVISIBLE_LABELS = [  # labelsAreReadWithoutInvisibleFormatting
    "O\u200bTP", "Pass\u00adword", "P\u2060IN", "C\ufeffVV", "Ca\u200erd number", "A\u2066ccount",
    "O\U000e0041TP", "ओटी\u200bपी", "ಕಾ\u00adರ್ಡ್",
]  # fmt: skip


@pytest.mark.parametrize(
    "label",
    PHONE_SENSITIVE_HINTS
    + PHONE_INDIC_WORDS
    + PHONE_SPELLED_OTP
    + PHONE_SPELLED_CVV_PIN_UPI
    + PHONE_INFLECTED
    + PHONE_INVISIBLE_LABELS
    + ["ENTER upi pin", "ಪಾಸ್\u200dವರ್ಡ್"],  # isSensitiveIgnoresCaseAndJoiners
)
def test_the_phones_sensitive_labels_are_sensitive(label: str) -> None:
    assert is_sensitive_field(label)


@pytest.mark.parametrize(
    "label",
    PHONE_NOT_SPELLED_OTP
    + PHONE_NOT_SPELLED_CVV_PIN_UPI
    + PHONE_PLAIN_FIELDS
    + ["Sea\u200brch", ""],  # labelsAreReadWithoutInvisibleFormatting, isSensitiveIgnoresCase...
)
def test_the_phones_ordinary_labels_are_not_sensitive(label: str) -> None:
    assert not is_sensitive_field(label)


def test_a_kannada_basis_is_refused_like_aadhaar() -> None:
    # The phone's accepted cost: ಆಧಾರ, like आधार, also means "basis".
    assert is_sensitive_field("ಆಧಾರದ ಮೇಲೆ")


PHONE_UNSAFE_WORDS = [
    # wordsWithALineBreakOrControlCharacterAreRefused
    "news\n", "news\r", "a\tb", "x\u2028", "y\u2029", "\u0000", "\u0085z", "", "a" * 101,
    # wordsWithInvisibleFormattingAreRefused
    "cooking\u200bvideos", "ಅಡುಗೆ\u200bವೀಡಿಯೊ", "news\u2060", "soft\u00adhyphen", "\ufeffnews",
    "\u202esoediv gnikooc", "news\u202c", "\u2066news\u2069", "\u200enews", "\u061cnews",
    "news\U000e0041\U000e007f",
    # joinerOutsideIndicLettersIsRefused
    "news\u200c", "\u200dnews", "ab\u200dcd", "ಕನ್\u200d", "\u200cಕನ್ನಡ", "ಕನ್\u200d news",
    "news \u200cಕನ್ನಡ", "അവന്\u200d പാട്ടുകൾ", "ಕ\u200c\u200dನ", "😀\u200d😀",
]  # fmt: skip
PHONE_SAFE_WORDS = [
    "cooking videos", "ಅಡುಗೆ ವೀಡಿಯೊ",  # wordsWithALineBreakOrControlCharacterAreRefused
    # wordsWithInvisibleFormattingAreRefused
    "खाना बनाने के वीडियो", "café", "😀 songs", "എന്\u200dറെ പാട്ടുകൾ", "ಕನ್\u200cನಡ ಹಾಡುಗಳು",
    # joinerOutsideIndicLettersIsRefused
    "ಕನ್\u200dನಡ", "क्\u200dष",
]  # fmt: skip


@pytest.mark.parametrize("words", PHONE_UNSAFE_WORDS)
def test_the_phones_refused_words_are_unsafe(words: str) -> None:
    # The goal holds the same words, so only the character rules can refuse them.
    assert unsafe_type_text(words, [words])


@pytest.mark.parametrize("words", PHONE_SAFE_WORDS)
def test_the_phones_allowed_words_are_safe(words: str) -> None:
    assert not unsafe_type_text(words, [words])


def test_a_forgiven_failure_does_not_count() -> None:
    # Fix round 3: an answer to the planner's question forgives earlier failures.
    here = screen_key(screen())
    forgiven = Visit(here, "Display", "tap", "not_done", transition="unchanged", counted=False)

    assert verify(step(), visits=[forgiven, no_effect(here)]) == []
    assert verify(step(), visits=[forgiven, no_effect(here), no_effect(here)]) == [
        F.repeated_without_progress
    ]
    dead = Visit(here, "Display", "tap", "done", dead_end=True, counted=False)
    assert verify(step(), visits=[dead]) == [F.dead_end_revisit]  # dead ends are kept


# --- ANS: a task_done states no number it does not quote from the screen ----------------


@pytest.mark.parametrize(
    ("instruction", "goal", "unquoted"),
    [
        ("It will be 28 degrees.", "search weather in Bengaluru", True),
        ("It will be ⟦28°C⟧.", "search weather in Bengaluru", False),
        ("It will be २८ degrees.", "search weather in Bengaluru", True),
        ("It will be ²⁸ degrees.", "search weather in Bengaluru", True),
        ("Here is the 15 day forecast.", "15 day forecast for Bengaluru", False),
        ("Here is the १५ day forecast.", "15 day forecast for Bengaluru", False),
        ("Here is the 15 day forecast.", "१५ day forecast for Bengaluru", False),
        ("Match 2 ended.", "score of match 2", False),
        ("Match 20 ended.", "score of match 2", True),
        ("You opened ⟦Display⟧.", "make the text bigger", False),
        ("See 2 ⟦15 days⟧.", "weather", True),
        ("See ⟦15 days.", "weather", True),
    ],
)
def test_a_number_outside_the_quotes_must_be_one_the_person_said(
    instruction: str, goal: str, unquoted: bool
) -> None:
    assert states_unquoted_number(instruction, [goal]) is unquoted


def test_a_number_from_the_persons_answer_counts_too() -> None:
    assert not states_unquoted_number("Alarm set for 7.", ["set an alarm", "at 7"])
