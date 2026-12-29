"""The deterministic verifier (B3): checks a guarded planner decision against the screen, the
goal and the visits of this task before it is said. Pure functions; nothing here is logged.

check_decision asks whether a step can be said; verify_step asks whether it is supported:
a scroll needs a list that scrolls, typing needs a text field and words the person gave, a
quoted label must be the target's own, and a step that already failed or led to a dead end on
this screen is not given again.
"""

import hashlib
import json
import re
import unicodedata
from collections.abc import Sequence
from typing import Protocol

from nativeguide.domain.guards import (
    _STRONG_INDIC_TERMS,
    _WEAK_INDIC_TERMS,
    GuardFailure,
    _label_key,
    mentions_secret_anywhere,
)
from nativeguide.domain.labels import extract_labels
from nativeguide.domain.models import PlannerDecision, ScreenSnapshot, UiElement

SCREEN_KEY_LABELS = 12
"""screen_key reads the package, the title and this many non-blank labels, first on screen."""

# The phone's TypeCheck.isSensitive (Global Constraints, with the typing review's additions of
# 29 Dec), the same text both sides. Long keywords match anywhere ("newpassword",
# "cardholder", "verification"); short ones at the end of a word, with an optional plural:
# "mpin", "pins" and "enter code" count, "shopping", "company" and "codec" do not.
_SENSITIVE_LATIN = re.compile(
    r"password|passcode|one-time|account|amount|aadhaar|aadhar|verif|security|card|"
    r"expiry|expiration|mm/yy|"
    r"(?:otp|pin|cvv|cvc|upi|vpa|ifsc|pan|ssn|code)s?(?![a-z])"
)
# Never typed: a newline can make some apps press Send.
_LINE_BREAKS = frozenset("\u2028\u2029")
_JOINERS = str.maketrans("", "", "\u200c\u200d")
# A run of digits, through single spaces or hyphens: "560 001" is one number.
_NUMBER = re.compile(r"[0-9]+(?:[\s-][0-9]+)*")
_SEPARATORS = re.compile(r"[\s-]")


class VisitView(Protocol):
    """What the verifier reads of one earlier step of this task (B4's Visit)."""

    screen_key: str
    label: str | None
    action: str
    result: str | None
    dead_end: bool


def _sensitive_normalised(text: str) -> str:
    return unicodedata.normalize("NFKC", text).lower().translate(_JOINERS)


_SENSITIVE_INDIC = tuple(
    _sensitive_normalised(term) for term in _STRONG_INDIC_TERMS + _WEAK_INDIC_TERMS
)


def is_sensitive_field(label: str) -> bool:
    """True if a field's label names a secret, as on the phone. An edit field's label is its
    hint there (SnapshotBuilder.editableLabel), so this reads the hint too.
    """
    text = _sensitive_normalised(label)
    return bool(_SENSITIVE_LATIN.search(text)) or any(term in text for term in _SENSITIVE_INDIC)


def _ascii_digits(text: str) -> str:
    """NFKC, then every character with a digit value, of any script, as its ASCII digit."""
    folded = unicodedata.normalize("NFKC", text)
    return "".join(
        str(digit) if (digit := unicodedata.digit(char, None)) is not None else char
        for char in folded
    )


def _numbers(text: str) -> set[str]:
    """The numbers in `text` as ASCII digits, separators removed."""
    return {_SEPARATORS.sub("", match) for match in _NUMBER.findall(_ascii_digits(text))}


def unsafe_type_text(text: str, goal_texts: Sequence[str]) -> bool:
    """True if words offered for typing name a secret, hold a control character or line
    break (U+2028, U+2029), or hold a number the goal does not.

    A number must be one of the goal's whole numbers ("560" is not part of "560001"), compared
    as ASCII digits whatever the script, so typed digits always come from the person.
    """
    if mentions_secret_anywhere(text) or any(
        unicodedata.category(char) == "Cc" or char in _LINE_BREAKS for char in text
    ):
        return True
    said = set().union(*(_numbers(goal) for goal in goal_texts))
    return not _numbers(text) <= said


def screen_key(screen: ScreenSnapshot) -> str:
    """A short key for "the same screen": the package, the title and the first
    SCREEN_KEY_LABELS non-blank labels, sorted, hashed. It holds no readable label.
    """
    labels = sorted([e.label for e in screen.elements if e.label][:SCREEN_KEY_LABELS])
    payload = json.dumps([screen.package, screen.title, labels], ensure_ascii=False)
    return hashlib.blake2s(payload.encode("utf-8"), digest_size=8).hexdigest()


def _quotes_target(instruction: str, target: UiElement) -> bool:
    own = _label_key(target.label)
    return any(_label_key(label) == own for label in extract_labels(instruction))


def verify_step(
    decision: PlannerDecision,
    screen: ScreenSnapshot,
    goal_texts: Sequence[str],
    visits: Sequence[VisitView],
) -> list[GuardFailure]:
    """Every verifier failure of a next_step, in GuardFailure declaration order; [] for any
    other status. A missing target is left to check_decision's unknown_element.

    `goal_texts` are the person's own words (the goal and any answer); `visits` are the
    earlier steps of this task. Labels compare as on the phone.
    """
    if decision.status != "next_step":
        return []
    action = decision.action
    target = screen.element(decision.element_id)
    text = decision.text_to_type if action == "type" else None
    failed = {
        GuardFailure.scroll_without_more: action == "scroll" and not screen.more_below,
        GuardFailure.type_target_not_edit: (
            action == "type" and target is not None and target.role != "edit"
        ),
        GuardFailure.unsafe_type_text: text is not None and unsafe_type_text(text, goal_texts),
        GuardFailure.sensitive_field: (
            text is not None and target is not None and is_sensitive_field(target.label)
        ),
        GuardFailure.repeated_without_progress: False,
        GuardFailure.dead_end_revisit: False,
        GuardFailure.label_not_target: (
            action in ("tap", "type")
            and target is not None
            and not _quotes_target(decision.instruction, target)
        ),
    }
    if target is not None and action != "go_back":
        key, own = screen_key(screen), _label_key(target.label)
        earlier = [
            visit
            for visit in visits
            if visit.screen_key == key
            and visit.label is not None
            and _label_key(visit.label) == own
        ]
        failed[GuardFailure.repeated_without_progress] = any(
            visit.result == "not_done" for visit in earlier
        )
        failed[GuardFailure.dead_end_revisit] = any(visit.dead_end for visit in earlier)
    return [failure for failure, is_failed in failed.items() if is_failed]
