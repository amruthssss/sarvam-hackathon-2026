"""Checks that reject a planner decision before it is spoken to the user."""

import re
from enum import StrEnum

from nativeguide.domain.labels import extract_labels, mask_labels, word_count
from nativeguide.domain.models import PlannerDecision, ScreenSnapshot

MAX_INSTRUCTION_WORDS = 40

# re.ASCII makes an Indic letter count as a boundary, so "OTPಯನ್ನು" still matches.
_LATIN_SECRETS = re.compile(r"\b(?:otp|pin|password|cvv|upi pin)\b", re.IGNORECASE | re.ASCII)
_INDIC_SECRETS = ("पासवर्ड", "पिन", "ಪಾಸ್ವರ್ಡ್", "ಪಿನ್", "ओटीपी", "ಒಟಿಪಿ", "ಓಟಿಪಿ", "सीवीवी", "ಸಿವಿವಿ")
# Zero-width (non-)joiners are optional in Indic spelling, so they are ignored.
_JOINERS = str.maketrans("", "", "\u200c\u200d")


class GuardFailure(StrEnum):
    unknown_element = "unknown_element"
    label_not_on_screen = "label_not_on_screen"
    too_long = "too_long"
    sensitive_request = "sensitive_request"
    empty_instruction = "empty_instruction"


def _mentions_secret(instruction: str) -> bool:
    # Quoted on-screen labels are masked: "tap ⟦Password⟧" points at a field, it asks for nothing.
    text = mask_labels(instruction)[0].translate(_JOINERS)
    return bool(_LATIN_SECRETS.search(text)) or any(term in text for term in _INDIC_SECRETS)


def check_decision(decision: PlannerDecision, snapshot: ScreenSnapshot) -> list[GuardFailure]:
    """Return every failed guard, in GuardFailure declaration order."""
    instruction = decision.instruction
    no_target = (
        decision.status in ("task_done", "need_user", "cannot_see") and decision.action == "none"
    )
    failed = {
        GuardFailure.unknown_element: (
            not no_target and snapshot.element(decision.element_id) is None
        ),
        GuardFailure.label_not_on_screen: not set(extract_labels(instruction)) <= snapshot.labels(),
        GuardFailure.too_long: word_count(instruction) > MAX_INSTRUCTION_WORDS,
        GuardFailure.sensitive_request: _mentions_secret(instruction),
        GuardFailure.empty_instruction: word_count(instruction) == 0,
    }
    return [failure for failure, is_failed in failed.items() if is_failed]


def parse_decision(raw: str) -> PlannerDecision | None:
    """Read the planner's JSON reply; None if it is not a valid decision."""
    try:
        return PlannerDecision.model_validate_json(raw)
    except ValueError:  # covers pydantic's ValidationError and unencodable text
        return None
