"""Checks that reject a planner decision before it is spoken to the user."""

import re
import unicodedata
from collections.abc import Iterable
from enum import StrEnum

from pydantic import ValidationError

from nativeguide.domain.labels import extract_labels, mask_labels, word_count
from nativeguide.domain.models import PlannerDecision, ScreenSnapshot

MAX_INSTRUCTION_WORDS = 40

# The only reply locations a repair note may name: any other is a key the model made up.
_REPLY_FIELDS = (
    "status",
    "element_id",
    "action",
    "instruction",
    "done_when",
    "done_when.kind",
    "done_when.value",
)
_UNEXPECTED_FIELD = "unexpected field"
# Pydantic error types that mean the reply could not be read as JSON at all.
_NOT_JSON = {"json_invalid", "string_unicode"}

# Strong terms name nothing but a secret. Weak ones also have harmless meanings ("pin this
# chat", "QR code"), so a spoken goal only counts them next to digits (goal_reveals_secret).
_STRONG_LATIN_TERMS = (
    r"otps?",
    r"mpins?",
    r"upi\s+pin",
    r"passwords?",
    r"passcodes?",
    r"cvvs?",
    r"security\s+key",
    r"network\s+key",
)
_WEAK_LATIN_TERMS = (r"pins?", r"codes?")
# Matched after the same normalisation as the text (see _normalised).
_STRONG_INDIC_TERMS = (
    "पासवर्ड",
    "ಪಾಸ್ವರ್ಡ್",
    "ओटीपी",
    "ಒಟಿಪಿ",
    "ಓಟಿಪಿ",
    "सीवीवी",
    "ಸಿವಿವಿ",
    "पासकोड",
    "ಪಾಸ್ಕೋಡ್",
)
_WEAK_INDIC_TERMS = ("पिन", "ಪಿನ್", "कोड", "ಕೋಡ್")


def _latin(terms: tuple[str, ...]) -> re.Pattern[str]:
    # re.ASCII makes an Indic letter count as a boundary, so "OTPಯನ್ನು" still matches.
    return re.compile(rf"\b(?:{'|'.join(terms)})\b", re.IGNORECASE | re.ASCII)


# "code" also blocks harmless phrases such as "QR code"; in planner and explanation text that
# fails safe to need_user.
_LATIN_SECRETS = _latin(_STRONG_LATIN_TERMS + _WEAK_LATIN_TERMS)
_STRONG_LATIN_SECRETS = _latin(_STRONG_LATIN_TERMS)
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


_STRONG_INDIC_SECRETS = tuple(_normalised(term) for term in _STRONG_INDIC_TERMS)
_INDIC_SECRETS = _STRONG_INDIC_SECRETS + tuple(_normalised(t) for t in _WEAK_INDIC_TERMS)

# Words that give a value after a strong term: "my password is ...", "OTP: ...".
_LATIN_CUE = re.compile(r"\b(?:is|was|are)\b|[=:]", re.IGNORECASE | re.ASCII)
_INDIC_CUES = ("हैं", "है", "था", "ಆಗಿದೆ", "ಇದೆ", "ಅಂದರೆ")
# Whole words only: preceded by a space and followed by a space, punctuation or the end.
_INDIC_CUE = re.compile(
    rf"(?<!\S)(?:{'|'.join(_normalised(cue) for cue in _INDIC_CUES)})(?=[\s.,!?।॥]|$)"
)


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


def goal_reveals_secret(goal: str) -> bool:
    """True if a spoken goal appears to give a secret, not just to mention one.

    That is: (a) any secret term together with four or more digits in a row, or (b) a strong
    secret term followed by a disclosure cue ("is", "was", "are", "=", ":", है, हैं, था, ಇದೆ,
    ಆಗಿದೆ, ಅಂದರೆ). Digits alone, a weak term alone ("pin this chat") or a strong term alone
    ("change my password") pass.
    """
    normalised = _normalised(goal)
    unmarked = normalised.replace("⟦", "").replace("⟧", "")
    return any(_gives_secret(form) for form in (normalised, unmarked))


def _gives_secret(text: str) -> bool:
    if _DIGIT_RUN.search(text) and _names_secret(text):
        return True
    strong_ends = [match.end() for match in _STRONG_LATIN_SECRETS.finditer(text)]
    strong_ends += [text.find(term) + len(term) for term in _STRONG_INDIC_SECRETS if term in text]
    if not strong_ends:
        return False
    after = text[min(strong_ends) :]
    return bool(_LATIN_CUE.search(after) or _INDIC_CUE.search(after))


def may_reveal_secret(answer: str) -> bool:
    """True if spoken words name a secret anywhere or hold four or more digits in a row."""
    return mentions_secret_anywhere(answer) or bool(_DIGIT_RUN.search(_normalised(answer)))


def _joinerless(labels: Iterable[str]) -> set[str]:
    return {label.translate(_JOINERS) for label in labels}


def unmatched_labels(
    instruction: str, snapshot: ScreenSnapshot, extra_labels: frozenset[str] = frozenset()
) -> list[str]:
    """The ⟦labels⟧ of `instruction` that are neither on the screen nor in `extra_labels`, in
    order, without duplicates.

    Zero-width (non-)joiners are optional in Indic spelling, so labels match without them.
    """
    known = _joinerless([*snapshot.labels(), *extra_labels])
    unmatched: dict[str, str] = {}
    for label in extract_labels(instruction):
        key = label.translate(_JOINERS)
        if key not in known:
            unmatched.setdefault(key, label)
    return list(unmatched.values())


def check_decision(
    decision: PlannerDecision,
    snapshot: ScreenSnapshot,
    extra_labels: frozenset[str] = frozenset(),
) -> list[GuardFailure]:
    """Return every failed guard, in GuardFailure declaration order.

    `extra_labels` may be quoted although they are not on the screen (a recap's earlier labels).
    """
    instruction = decision.instruction
    no_target = (
        decision.status in ("task_done", "need_user", "cannot_see") and decision.action == "none"
    )
    failed = {
        GuardFailure.unknown_element: (
            not no_target and snapshot.element(decision.element_id) is None
        ),
        GuardFailure.label_not_on_screen: bool(
            unmatched_labels(instruction, snapshot, extra_labels)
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


def invalid_reply_fields(raw: str) -> list[str]:
    """Which schema fields made a reply invalid; [] if it is not JSON at all.

    Only known paths are returned, in schema order: a key the model made up is never echoed.
    """
    try:
        PlannerDecision.model_validate_json(raw, extra="forbid")
    except ValidationError as exc:
        errors = exc.errors()
        if any(error["type"] in _NOT_JSON and not error["loc"] for error in errors):
            return []
        paths = {".".join(str(part) for part in error["loc"]) for error in errors}
        fields = [field for field in _REPLY_FIELDS if field in paths]
        return fields + [_UNEXPECTED_FIELD] if paths - set(_REPLY_FIELDS) else fields
    return []
