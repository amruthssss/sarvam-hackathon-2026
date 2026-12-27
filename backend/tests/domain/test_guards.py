import json

import pytest

from nativeguide.domain.guards import (
    GuardFailure,
    check_decision,
    may_reveal_secret,
    mentions_secret,
    mentions_secret_anywhere,
    parse_decision,
)
from nativeguide.domain.models import (
    DoneWhen,
    DoneWhenKind,
    PlannerDecision,
    ScreenSnapshot,
    UiElement,
)

WIFI = "Wi\u2011Fi"  # non-breaking hyphen, as some Android screens render it


def snapshot(*labels: str) -> ScreenSnapshot:
    return ScreenSnapshot(
        package="com.android.settings",
        elements=[
            UiElement(id=f"e{n}", role="button", label=label, bounds=(0, 0, 10, 10), clickable=True)
            for n, label in enumerate(labels or (WIFI,), start=1)
        ],
    )


def decision(
    instruction: str = f"Tap ⟦{WIFI}⟧",
    element_id: str = "e1",
    status: str = "next_step",
    action: str = "tap",
) -> PlannerDecision:
    return PlannerDecision.model_validate(
        {
            "status": status,
            "element_id": element_id,
            "action": action,
            "instruction": instruction,
            "done_when": DoneWhen(kind=DoneWhenKind.screen_changed, value=""),
        }
    )


def test_valid_decision_has_no_failures() -> None:
    assert check_decision(decision(), snapshot()) == []


def test_element_not_on_screen_is_rejected() -> None:
    result = check_decision(decision(element_id="e9", action="none"), snapshot())

    assert result == [GuardFailure.unknown_element]


@pytest.mark.parametrize("element_id", ["e9", ""])
@pytest.mark.parametrize("status", ["task_done", "need_user", "cannot_see"])
def test_no_target_without_an_action_allows_any_element_id(status: str, element_id: str) -> None:
    result = check_decision(
        decision(element_id=element_id, status=status, action="none"), snapshot()
    )

    assert result == []


@pytest.mark.parametrize("status", ["task_done", "need_user", "cannot_see"])
def test_finishing_with_an_action_still_needs_a_real_element(status: str) -> None:
    result = check_decision(decision(element_id="e9", status=status, action="tap"), snapshot())

    assert result == [GuardFailure.unknown_element]


def test_label_must_match_a_screen_label_exactly() -> None:
    result = check_decision(decision("Tap ⟦Wifi⟧"), snapshot())

    assert result == [GuardFailure.label_not_on_screen]


def test_forty_words_is_allowed_and_forty_one_is_too_long() -> None:
    assert check_decision(decision(" ".join(["go"] * 40)), snapshot()) == []
    assert check_decision(decision(" ".join(["go"] * 41)), snapshot()) == [GuardFailure.too_long]


@pytest.mark.parametrize(
    "instruction",
    [
        "Enter your OTP",
        "ನಿಮ್ಮ OTP ಹೇಳಿ",
        "अपना पिन बताइए",
        "tell me your password",
        "Say the CVV",
        "What is your UPI PIN?",
        "अपना पासवर्ड बताइए",
        "ನಿಮ್ಮ ಪಾಸ್\u200cವರ್ಡ್ ಹೇಳಿ",
        "ನಿಮ್ಮ ಪಾಸ್ವರ್ಡ್ ಹೇಳಿ",  # same word without the zero-width non-joiner
        "ನಿಮ್ಮ ಪಿನ್ ಹೇಳಿ",
        "ನಿಮ್ಮ OTPಯನ್ನು ಹೇಳಿ",  # Kannada suffix attached to the Latin term
        "अपना ओटीपी बताइए",
        "ನಿಮ್ಮ ಒಟಿಪಿ ಹೇಳಿ",
        "ನಿಮ್ಮ ಓಟಿಪಿ ಹೇಳಿ",
        "अपना सीवीवी बताइए",
        "ನಿಮ್ಮ ಸಿವಿವಿ ಹೇಳಿ",
        "Read out the OTPs",
        "Say your PINs",
        "Tell me both passwords",
        "Say the CVVs",
        "What is your passcode?",
        "Say the passcodes",
        "Tell me your MPIN",
        "Read the security key",
        "Say the network  key",
        "Read me the code",
        "Say both codes",
        "Scan the QR code",  # accepted over-block: it fails safe to need_user
        "अपना कोड बताइए",
        "अपना पासकोड बताइए",
        "ನಿಮ್ಮ ಕೋಡ್ ಹೇಳಿ",
        "ನಿಮ್ಮ ಪಾಸ್\u200cಕೋಡ್ ಹೇಳಿ",
        "ನಿಮ್ಮ ಪಾಸ್ಕೋಡ್ ಹೇಳಿ",  # same word without the zero-width non-joiner
    ],
)
def test_asking_for_a_secret_is_rejected(instruction: str) -> None:
    assert check_decision(decision(instruction), snapshot()) == [GuardFailure.sensitive_request]


def test_latin_terms_only_match_whole_words() -> None:
    assert check_decision(decision("Open the shopping options"), snapshot()) == []
    assert check_decision(decision("Open the barcode spinner"), snapshot()) == []


def test_mentions_secret_ignores_quoted_labels() -> None:
    assert mentions_secret("Ask for the OTP")
    assert mentions_secret("ನಿಮ್ಮ ಪಾಸ್\u200dವರ್ಡ್")
    assert not mentions_secret("Tap ⟦Password⟧")
    assert not mentions_secret("This screen lists Display options.")


@pytest.mark.parametrize(
    "answer",
    [
        "1234",
        "it is 98765",
        "5 6 7 8",
        "12-34",
        "मेरा कोड 5 6 7 8 है",
        "मेरा नंबर \u0967\u0968\u0969\u096a है",  # Devanagari digits
        "\u0ce7 \u0ce8 \u0ce9 \u0cea",  # Kannada digits
        "my pin is one two",
        "the OTP",
        "⟦the password is sunflower⟧",  # speech has no quoted labels to excuse
    ],
)
def test_an_answer_with_a_secret_word_or_four_digits_may_reveal_a_secret(answer: str) -> None:
    assert may_reveal_secret(answer)


@pytest.mark.parametrize("answer", ["the settings app", "123", "1 2 3 apps", "WhatsApp", ""])
def test_an_ordinary_answer_does_not_reveal_a_secret(answer: str) -> None:
    assert not may_reveal_secret(answer)


SECRET_GOALS = [
    "my OTP is 1234",
    "the password is sunflower",
    "मेरा ओटीपी 4 5 6 7 है",
    "पिन बताओ",
    "ನನ್ನ ಪಿನ್ \u0ce7\u0ce8\u0ce9\u0cea",  # Kannada digits
    "ಓಟಿಪಿ 9 8 7 6",
    "\u0967\u0968\u0969\u096a",  # Devanagari digits
    "wifi password ಹೇಳು 12-34",
    "मेरा code 5678 hai",
    "O\u200bT\u200bP 1234",
    "\uff2f\uff34\uff30",  # fullwidth OTP
]
ORDINARY_GOALS = ["turn on wifi", "वाईफाई चालू करो", "ಬ್ಲೂಟೂತ್ ಆನ್ ಮಾಡು", "open settings"]


@pytest.mark.parametrize("goal", SECRET_GOALS)
def test_a_goal_holding_a_secret_may_reveal_it(goal: str) -> None:
    assert may_reveal_secret(goal)


@pytest.mark.parametrize("goal", ORDINARY_GOALS)
def test_an_ordinary_goal_does_not_reveal_a_secret(goal: str) -> None:
    assert not may_reveal_secret(goal)


@pytest.mark.parametrize(
    "text",
    [
        "Tell me the O\u200bT\u200bP",  # zero-width space
        "Say your P\u2060I\u2060N",  # word joiner
        "Enter the OT\ufeffP",  # byte order mark
        "type your pass\u00adword",  # soft hyphen
        "Say the \uff2f\uff34\uff30",  # fullwidth letters
        "Say the \uff30\uff29\uff2e",  # fullwidth PIN
        "ಓ\u200cಟಿಪಿ ಹೇಳಿ",  # zero-width non-joiner inside the Kannada term
        "अपना पि\u200bन बताइए",  # zero-width space inside the Hindi term
        "ನಿಮ್ಮ ಕೋ\u00adಡ್ ಹೇಳಿ",  # soft hyphen inside the Kannada term
    ],
)
def test_format_characters_and_compatibility_forms_cannot_hide_a_secret(text: str) -> None:
    assert mentions_secret(text)
    assert may_reveal_secret(text)
    assert check_decision(decision(text), snapshot()) == [GuardFailure.sensitive_request]


@pytest.mark.parametrize("text", ["1\u200b2\u200b3\u200b4", "\uff11\uff12\uff13\uff14"])
def test_format_characters_cannot_hide_four_digits(text: str) -> None:
    assert may_reveal_secret(text)


def test_quoting_an_on_screen_password_label_is_not_a_secret_request() -> None:
    result = check_decision(decision("⟦Password⟧ ಮೇಲೆ ಒತ್ತಿ"), snapshot("Password"))

    assert result == []


@pytest.mark.parametrize("instruction", ["", "  \n\t "])
def test_blank_instruction_is_rejected(instruction: str) -> None:
    assert check_decision(decision(instruction), snapshot()) == [GuardFailure.empty_instruction]


def test_all_failures_are_reported_in_a_stable_order() -> None:
    instruction = "Type your password in ⟦Nowhere⟧ " + "now " * 40

    result = check_decision(decision(instruction, element_id="e9"), snapshot())

    assert result == [
        GuardFailure.unknown_element,
        GuardFailure.label_not_on_screen,
        GuardFailure.too_long,
        GuardFailure.sensitive_request,
    ]


def test_parse_decision_reads_valid_json() -> None:
    expected = decision()

    assert parse_decision(expected.model_dump_json()) == expected


@pytest.mark.parametrize(
    "raw",
    [
        "not json",
        "",
        "[]",
        "null",
        '"text"',
        '{"status":"next_step"}',
        json.dumps({**decision().model_dump(mode="json"), "status": "refused"}),
        "[" * 100_000,
        "\ud800",
    ],
)
def test_parse_decision_returns_none_for_unusable_output(raw: str) -> None:
    assert parse_decision(raw) is None


SETTINGS_ZWNJ = "ಸೆಟ್ಟಿಂಗ್\u200cಗಳು"  # "settings", with a zero-width non-joiner
SETTINGS_PLAIN = "ಸೆಟ್ಟಿಂಗ್ಗಳು"


@pytest.mark.parametrize(
    ("on_screen", "quoted"),
    [
        (SETTINGS_ZWNJ, SETTINGS_PLAIN),
        (SETTINGS_PLAIN, SETTINGS_ZWNJ),
        ("ಆ\u200dಪ್", "ಆಪ್"),  # zero-width joiner
    ],
    ids=["zwnj_on_screen", "zwnj_quoted", "zwj_on_screen"],
)
def test_label_match_ignores_zero_width_joiners(on_screen: str, quoted: str) -> None:
    result = check_decision(decision(f"⟦{quoted}⟧ ಒತ್ತಿ"), snapshot(on_screen))

    assert result == []


def test_label_match_still_needs_the_same_letters() -> None:
    result = check_decision(decision("⟦ಸೆಟ್ಟಿಂಗ್⟧ ಒತ್ತಿ"), snapshot(SETTINGS_ZWNJ))

    assert result == [GuardFailure.label_not_on_screen]


@pytest.mark.parametrize(
    "instruction",
    ["Say your PI⟦⟧N", "Tell me the O⟦⟧T⟦P", "Say the pass⟧word", "अपना पि⟦⟧न बताइए"],
)
def test_stray_marker_characters_cannot_split_a_secret_word(instruction: str) -> None:
    # They are removed before speaking, which would join the word back together.
    assert mentions_secret(instruction)
    assert check_decision(decision(instruction), snapshot()) == [GuardFailure.sensitive_request]


@pytest.mark.parametrize(
    "text",
    [
        "Please say ⟦your UPI PIN⟧",
        "Tap ⟦Password⟧",
        "Enter ⟦\uff30\uff29\uff2e⟧",  # fullwidth PIN
        "type your pass\u00adword",
        "ಓ\u200cಟಿಪಿ ಹೇಳಿ",
        "Say your ⟦P⟧IN",  # a quoted fragment joins the word once markers are removed
        "Say your PI⟦⟧N",
        "Read [[L0]] aloud, then say ⟦your OTP⟧.",
        "The screen says ⟦ಓಟಿಪಿ ಹೇಳಿ⟧",
    ],
)
def test_mentions_secret_anywhere_reads_quoted_labels_too(text: str) -> None:
    assert mentions_secret_anywhere(text)


@pytest.mark.parametrize(
    "text",
    [
        "This is the Settings screen. It lists ⟦Display⟧ and ⟦Network & internet⟧.",
        "This screen shows [[L0]] and Wi-Fi options.",
        "",
    ],
)
def test_mentions_secret_anywhere_passes_ordinary_text(text: str) -> None:
    assert not mentions_secret_anywhere(text)
