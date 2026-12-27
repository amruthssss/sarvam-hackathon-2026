"""Checks that reject a planner decision before it is spoken to the user."""

import re
import unicodedata
from collections.abc import Iterable
from enum import StrEnum

from nativeguide.domain.labels import extract_labels, mask_labels, word_count
from nativeguide.domain.models import PlannerDecision, ScreenSnapshot

MAX_INSTRUCTION_WORDS = 40

# re.ASCII makes an Indic letter count as a boundary, so "OTPಯನ್ನು" still matches.
# "code" also blocks harmless phrases such as "QR code"; that fails safe to need_user.
_LATIN_SECRETS = re.compile(
    r"\b(?:otps?|pins?|mpins?|passwords?|passcodes?|cvvs?|codes?|security\s+key|network\s+key)\b",
    re.IGNORECASE | re.ASCII,
)
# Matched after the same normalisation as the text (see _normalised).
_INDIC_TERMS = (
    "पासवर्ड",
    "पिन",
    "ಪಾಸ್ವರ್ಡ್",
    "ಪಿನ್",
    "ओटीपी",
    "ಒಟಿಪಿ",
    "ಓಟಿಪಿ",
    "सीवीवी",
    "ಸಿವಿವಿ",
    "कोड",
    "पासकोड",
    "ಕೋಡ್",
    "ಪಾಸ್ಕೋಡ್",
)
# Zero-width (non-)joiners are optional in Indic spelling, so labels match without them.
_JOINERS = str.maketrans("", "", "\u200c\u200d")
# Four digits in a row, in any script, optionally separated by a space or hyphen: "5 6 7 8".
_DIGIT_RUN = re.compile(r"\d(?:[\s-]?\d){3}")


class GuardFailure(StrEnum):
    unknown_element = "unknown_element"
    label_not_on_screen = "label_not_on_screen"
    too_long = "too_long"
    sensitive_request = "sensitive_request"
    empty_instruction = "empty_instruction"


def _normalised(text: str) -> str:
    """NFKC without format characters (category Cf: zero-width spaces and joiners, word
    joiners, soft hyphens, byte order marks), so a fullwidth "OTP", or one split by a
    zero-width space, reads as "OTP".
    """
    folded = unicodedata.normalize("NFKC", text)
    return "".join(char for char in folded if unicodedata.category(char) != "Cf")


_INDIC_SECRETS = tuple(_normalised(term) for term in _INDIC_TERMS)


def _names_secret(normalised: str) -> bool:
    """Checked as it is and without marker characters, which are removed before speaking and
    so could otherwise split a word: "PI⟦⟧N" is spoken as "PIN".
    """
    unmarked = normalised.replace("⟦", "").replace("⟧", "")
    return any(
        _LATIN_SECRETS.search(form) or any(term in form for term in _INDIC_SECRETS)
        for form in (normalised, unmarked)
    )


def mentions_secret(text: str) -> bool:
    """True if `text` names a secret such as an OTP, PIN, password or code.

    Quoted on-screen labels are masked: "tap ⟦Password⟧" points at a field, it asks for nothing.
    Only for text whose quoted labels are checked against the screen, as planner steps are.
    """
    return _names_secret(mask_labels(_normalised(text))[0])


def mentions_secret_anywhere(text: str) -> bool:
    """True if `text` names a secret anywhere, inside quoted labels too.

    For text whose quoted labels are not checked against the screen, such as an explanation:
    there, "say ⟦your UPI PIN⟧" asks for a secret like any other wording.
    """
    return _names_secret(_normalised(text))


def may_reveal_secret(answer: str) -> bool:
    """True if spoken words name a secret anywhere or hold four or more digits in a row."""
    return mentions_secret_anywhere(answer) or bool(_DIGIT_RUN.search(_normalised(answer)))


def _joinerless(labels: Iterable[str]) -> set[str]:
    return {label.translate(_JOINERS) for label in labels}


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
        # Zero-width (non-)joiners are optional in Indic spelling, so labels match without them.
        GuardFailure.label_not_on_screen: not (
            _joinerless(extract_labels(instruction)) <= _joinerless(snapshot.labels())
        ),
        GuardFailure.too_long: word_count(instruction) > MAX_INSTRUCTION_WORDS,
        GuardFailure.sensitive_request: mentions_secret(instruction),
        GuardFailure.empty_instruction: word_count(instruction) == 0,
    }
    return [failure for failure, is_failed in failed.items() if is_failed]


def parse_decision(raw: str) -> PlannerDecision | None:
    """Read the planner's JSON reply; None if it is not a valid decision."""
    try:
        return PlannerDecision.model_validate_json(raw)
    except ValueError:  # covers pydantic's ValidationError and unencodable text
        return None
