import json

import pytest

from nativeguide.domain.guards import GuardFailure, check_decision, parse_decision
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
    ],
)
def test_asking_for_a_secret_is_rejected(instruction: str) -> None:
    assert check_decision(decision(instruction), snapshot()) == [GuardFailure.sensitive_request]


def test_latin_terms_only_match_whole_words() -> None:
    assert check_decision(decision("Open the shopping options"), snapshot()) == []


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
