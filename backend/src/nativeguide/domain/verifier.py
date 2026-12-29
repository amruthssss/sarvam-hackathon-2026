"""The deterministic verifier (B3): checks a guarded planner decision against the screen, the
goal and the visits of this task before it is said. Pure functions; nothing here is logged.

check_decision asks whether a step can be said; verify_step asks whether it is supported:
a scroll needs a list that scrolls, typing needs a text field and words the person gave, every
quoted label must be the target's own, and a step that led to a dead end, or had no effect twice,
on this screen is not given again.
"""

import hashlib
import json
import re
import unicodedata
from collections.abc import Sequence
from typing import Protocol

from nativeguide.domain.guards import (
    _EMAIL,
    _MONEY,
    _PHONE,
    _STRONG_INDIC_TERMS,
    _URL,
    _WEAK_INDIC_TERMS,
    GuardFailure,
    _label_key,
    mentions_secret_anywhere,
    unmatched_quotes,
)
from nativeguide.domain.labels import _MARKER, extract_labels
from nativeguide.domain.models import PlannerDecision, ScreenSnapshot, UiElement
from nativeguide.domain.scrub import has_code

MAX_TYPE_TEXT_CHARS = 100
"""text_to_type is 1 to this many characters (code points), as the phone's TypeCheck counts."""
SCREEN_KEY_LABELS = 12
"""screen_key reads the package, the title and this many labels of interactive elements."""
REPEATS_ALLOWED = 1
"""A step that failed (not_done, the screen unchanged or another one) may be given this many
more times on its screen: the person may not have tapped yet when the phone's 45 s check gave
up, or tapped something else. A second failure means need_user: it may be a real dead end."""
_FAILED_TRANSITIONS = frozenset({"unchanged", "wrong_screen", "app_switched"})
"""A not_done after which the screen was one of these counts toward REPEATS_ALLOWED; one the
server saw reach its screen (expected_reached) does not: the phone and the server disagree."""

# The phone's TypeCheck.isSensitive, typing round 3 (task-A4-report.md "Fix round 3"), the
# same four patterns both sides, read on the same normalised text (_sensitive_normalised).
# LATIN: long keywords match anywhere ("newpassword", "cardholder", "verification"); short
# ones at the end of a word, with an optional plural: "mpin", "pins" and "enter code" count,
# "shopping", "company" and "codec" do not.
_SENSITIVE_LATIN = re.compile(
    r"password|passcode|one-time|account|amount|aadhaar|aadhar|verif|security|card|"
    r"expiry|expiration|"
    r"mm\s*/\s*yy|valid\s*thr(?:u|ough)|"
    r"bank|secret|passphrase|passport|date\s*of\s*birth|customer[\s_-]*id|"
    r"(?:otp|pin|cvv|cvc|upi|vpa|ifsc|pan|ssn|code)s?(?![a-z])"
)
# What may sit between spelled-out letters ("O.T.P", "C V V", "D-O-B"), as the phone's SEP
# [\s\p{Z}\p{Pd}.\u00B7\u0970]*: Python's \s already holds every \p{Z} character, and the
# \p{Pd} dashes are listed (Unicode 15).
_DASHES = (
    "\u002d\u058a\u05be\u1400\u1806\u2010\u2011\u2012\u2013\u2014\u2015\u2e17\u2e1a\u2e3a"
    "\u2e3b\u2e40\u2e5d\u301c\u3030\u30a0\ufe31\ufe32\ufe58\ufe63\uff0d\U00010ead"
)
_SEP = f"[\\s{re.escape(_DASHES)}.\u00b7\u0970]*"
# The phone's LATIN_SPELLED: OTP, CVV, CVC, PIN, UPI and DOB as whole words, letter by letter
# or not, with an optional plural.
_SENSITIVE_SPELLED = re.compile(
    "(?<![a-z])(?:"
    + "|".join(_SEP.join(word) for word in ("otp", "cvv", "cvc", "pin", "upi", "dob"))
    + f")(?:{_SEP}s)?(?![a-z])"
)
# Never typed: a newline can make some apps press Send.
_LINE_BREAKS = frozenset("\u2028\u2029")
# Never typed: the words are added to the spoken line, which holds no marker (review round 4).
_MARKERS = frozenset("\u27e6\u27e7")
_JOINERS = frozenset("\u200c\u200d")
# Devanagari to Sinhala: the Indic letters a joiner may sit between in words to type.
_INDIC_FIRST, _INDIC_LAST = 0x0900, 0x0DFF
# A final Kannada virama or Devanagari halant, which inflection replaces with a vowel sign.
_FINAL_VIRAMAS = "\u0ccd\u094d"
# A run of digits, through single spaces or hyphens: "560 001" is one number.
_NUMBER = re.compile(r"[0-9]+(?:[\s-][0-9]+)*")
_DIGIT_RUN = re.compile(r"[0-9]+")
# Four or more digits, joined or separated only by spaces or dashes (and the minus sign): a
# code the person may have been told to read out is never offered for typing (review B5 I1).
_CODE_RUN = re.compile(f"[0-9](?:[\\s{re.escape(_DASHES)}\u2212]*[0-9]){{3,}}")
_SEPARATORS = re.compile(r"[\s-]")


class VisitView(Protocol):
    """What the verifier reads of one earlier step of this task (B4's Visit)."""

    screen_key: str
    label: str | None
    action: str
    result: str | None
    dead_end: bool
    transition: str | None
    """What the screen did after it (a navigation.Transition value), with its result."""
    counted: bool
    """False once the person's answer to the planner's question forgave its failure."""


def is_counted_failure(visit: VisitView) -> bool:
    """A failure that counts toward REPEATS_ALLOWED: not_done with a failed transition, not
    forgiven by an answer."""
    return visit.counted and visit.result == "not_done" and visit.transition in _FAILED_TRANSITIONS


def _sensitive_normalised(text: str) -> str:
    """As the phone's TypeCheck.normalise: every invisible format character (Cf, joiners
    included) removed, then NFKC, then lower case, so "O\u200bTP" reads as "otp"."""
    visible = "".join(char for char in text if unicodedata.category(char) != "Cf")
    return unicodedata.normalize("NFKC", visible).lower()


# The phone's INDIC, in its order: the goal filter's terms (guards.py), then the typing
# review's card, account, amount, Aadhaar, UPI, expiry and verification words (round 2) and the
# inflected forms खाते, खातों and ರಕಮ (round 3). Matched anywhere, normalised, without a final
# virama or halant ("ಕಾರ್ಡ" matches "ಕಾರ್ಡ್" and "ಕಾರ್ಡಿನ"). Some have harmless senses too (आधार
# and ಆಧಾರ also mean "basis"): such a field is refused, and the person types.
_SENSITIVE_INDIC_TERMS = (
    *_STRONG_INDIC_TERMS,
    *_WEAK_INDIC_TERMS,
    *("कार्ड", "ಕಾರ್ಡ್", "खाता", "खाते", "खातों", "ಖಾತೆ", "राशि", "ರಕಂ", "ರಕಮ", "ಮೊತ್ತ"),
    *("आधार", "ಆಧಾರ್", "यूपीआई", "ಯುಪಿಐ", "समाप्ति", "ಮುಕ್ತಾಯ", "सत्यापन", "ಪರಿಶೀಲನ"),
)
_SENSITIVE_INDIC = tuple(
    _sensitive_normalised(term).rstrip(_FINAL_VIRAMAS) for term in _SENSITIVE_INDIC_TERMS
)
# The phone's INDIC_SPELLED: OTP, CVV and UPI in Devanagari and Kannada, letter by letter with
# SEP between, anywhere ("ओ.टी.पी", "ಯು.ಪಿ.ಐ").
_SENSITIVE_INDIC_SPELLED = re.compile(
    "|".join(
        _SEP.join(re.escape(_sensitive_normalised(letter)) for letter in letters)
        for letters in (
            ("ओ", "टी", "पी"),
            ("ಒ", "ಟಿ", "ಪಿ"),
            ("ಓ", "ಟಿ", "ಪಿ"),
            ("सी", "वी", "वी"),
            ("ಸಿ", "ವಿ", "ವಿ"),
            ("यू", "पी", "आई"),
            ("ಯು", "ಪಿ", "ಐ"),
        )
    )
)


def is_sensitive_field(label: str) -> bool:
    """True if a field's label names a secret, as on the phone (TypeCheck.isSensitive). An
    edit field's label is its hint there (SnapshotBuilder.editableLabel), so this reads the
    hint too.
    """
    text = _sensitive_normalised(label)
    return (
        bool(_SENSITIVE_LATIN.search(text) or _SENSITIVE_SPELLED.search(text))
        or any(term in text for term in _SENSITIVE_INDIC)
        or bool(_SENSITIVE_INDIC_SPELLED.search(text))
    )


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


def _is_indic(text: str, index: int) -> bool:
    return 0 <= index < len(text) and _INDIC_FIRST <= ord(text[index]) <= _INDIC_LAST


def _invisible_at(text: str, index: int) -> bool:
    """An invisible format character (Cf) the card could not show: any but a ZWNJ or ZWJ
    between two Indic letters, where it only shapes them (the phone's wordsAllowed)."""
    char = text[index]
    if unicodedata.category(char) != "Cf":
        return False
    return not (char in _JOINERS and _is_indic(text, index - 1) and _is_indic(text, index + 1))


def unsafe_type_text(text: str, goal_texts: Sequence[str]) -> bool:
    """True if words offered for typing are blank or over MAX_TYPE_TEXT_CHARS, name a secret,
    hold a control character or line break (U+2028, U+2029), hold an invisible format
    character other than a joiner between two Indic letters, hold a label marker (⟦ or ⟧),
    hold a run of 4 or more digits (also a chain the scrub reads as a code: "4, 8, 2, 9, 1,
    3"), a web address, an email address, a phone number or a money amount (Guard A's
    patterns), or hold a number the goal does not.

    Digits of any script are read as ASCII digits. A number must be one of the goal's whole
    numbers ("56" is not part of "560"), so typed digits always come from the person. The
    words are also said (review B5 I2), so they keep to what the guide may say.
    """
    if not text.strip() or len(text) > MAX_TYPE_TEXT_CHARS:
        return True
    if mentions_secret_anywhere(text) or any(
        unicodedata.category(char) == "Cc"
        or char in _LINE_BREAKS
        or char in _MARKERS
        or _invisible_at(text, index)
        for index, char in enumerate(text)
    ):
        return True
    digits = _ascii_digits(text)
    if has_code(text) or any(
        pattern.search(digits) for pattern in (_CODE_RUN, _URL, _EMAIL, _PHONE, _MONEY)
    ):
        return True
    said = set().union(*(_numbers(goal) for goal in goal_texts))
    return not _numbers(text) <= said


def states_unquoted_number(instruction: str, goal_texts: Sequence[str]) -> bool:
    """True if `instruction` says a number outside its ⟦quoted⟧ screen text that is none of the
    numbers of `goal_texts` (ANS: a task_done states no number the screen or the person did not
    give). Digits of any script, superscripts too, are read as ASCII digits; each run of digits
    is one number, so "20" is not "2". An unbalanced marker quotes nothing.
    """
    said = {run for goal in goal_texts for run in _DIGIT_RUN.findall(_ascii_digits(goal))}
    outside = _ascii_digits(_MARKER.sub(" ", instruction))
    return any(run not in said for run in _DIGIT_RUN.findall(outside))


def states_unshown_number(decision: PlannerDecision, snapshot: ScreenSnapshot) -> bool:
    """True if a task_done says a number that is not inside a quote of THIS screen: a quote of
    an earlier screen's label, or of no label, counts as unquoted, and the goal's own numbers
    are not exempt (review LANG, I-1). A recap that repeats "6:00" must quote it from the
    screen ("You set ⟦Alarm 6:00⟧"), so a goal's premise is never confirmed unseen.
    """
    stale = {_joinerless(quote) for quote in unmatched_quotes(decision, snapshot)}
    told = _MARKER.sub(lambda m: m[1] if _joinerless(m[1]) in stale else m[0], decision.instruction)
    return states_unquoted_number(told, [])


def _joinerless(text: str) -> str:
    """`text` without zero-width (non-)joiners, as unmatched_labels compares quotes."""
    return "".join(char for char in text if char not in _JOINERS)


def _masked(text: str) -> str:
    """Each run of digits, of any script, as one "#": a battery level or a count may change
    while the screen stays the same."""
    return _DIGIT_RUN.sub("#", _ascii_digits(text))


def screen_key(screen: ScreenSnapshot) -> str:
    """A short key for "the same screen": the package, the title and the first
    SCREEN_KEY_LABELS non-blank labels of interactive elements (clickable, or any role but
    text), sorted, hashed, with digits masked. Summaries ("85%") are left out. It holds no
    readable label.
    """
    interactive = [
        e.label for e in screen.elements if e.label and (e.clickable or e.role != "text")
    ]
    labels = sorted(_masked(label) for label in interactive[:SCREEN_KEY_LABELS])
    title = None if screen.title is None else _masked(screen.title)
    payload = json.dumps([screen.package, title, labels], ensure_ascii=False)
    return hashlib.blake2s(payload.encode("utf-8"), digest_size=8).hexdigest()


def _quotes_only_target(instruction: str, target: UiElement) -> bool:
    """At least one label is quoted, and every quoted label is the target's own."""
    own = _label_key(target.label)
    quoted = extract_labels(instruction)
    return bool(own and quoted) and all(_label_key(label) == own for label in quoted)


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
            and not _quotes_only_target(decision.instruction, target)
        ),
    }
    own = "" if target is None else _label_key(target.label)
    if own and action != "go_back":  # a blank label is not one element
        key = screen_key(screen)
        earlier = [
            visit
            for visit in visits
            if visit.screen_key == key
            and visit.action == action
            and _label_key(visit.label or "") == own
        ]
        failures = sum(is_counted_failure(visit) for visit in earlier)
        failed[GuardFailure.repeated_without_progress] = failures > REPEATS_ALLOWED
        failed[GuardFailure.dead_end_revisit] = any(visit.dead_end for visit in earlier)
    return [failure for failure, is_failed in failed.items() if is_failed]
