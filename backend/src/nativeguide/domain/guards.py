"""Checks that reject a planner decision before it is spoken to the user."""

import json
import re
import unicodedata
from collections.abc import Iterable
from enum import StrEnum

from pydantic import ValidationError

from nativeguide.domain.labels import extract_labels, mask_labels, word_count
from nativeguide.domain.models import DoneWhenKind, PlannerDecision, ScreenSnapshot

MAX_INSTRUCTION_WORDS = 40
MAX_LABEL_CODE_POINTS = 300
"""The contract's label limit, as the phone's Labels.MAX_LABEL_CODE_POINTS."""

# The only reply locations a repair note may name: any other is a key the model made up.
_REPLY_FIELDS = (
    "status",
    "element_id",
    "action",
    "instruction",
    "done_when",
    "done_when.kind",
    "done_when.value",
    "text_to_type",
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
    target_not_tappable = "target_not_tappable"
    label_not_on_screen = "label_not_on_screen"
    too_long = "too_long"
    sensitive_request = "sensitive_request"
    empty_instruction = "empty_instruction"
    done_when_already_true = "done_when_already_true"
    unquoted_url = "unquoted_url"
    unquoted_email = "unquoted_email"
    unquoted_phone_number = "unquoted_phone_number"
    unquoted_money = "unquoted_money"
    # The verifier (verifier.py, B3), after every guard above.
    scroll_without_more = "scroll_without_more"
    type_target_not_edit = "type_target_not_edit"
    unsafe_type_text = "unsafe_type_text"
    sensitive_field = "sensitive_field"
    repeated_without_progress = "repeated_without_progress"
    dead_end_revisit = "dead_end_revisit"
    label_not_target = "label_not_target"


# Guard A (Proposal 3) reads the text the user would hear outside the quoted ⟦labels⟧ (see
# _speech_text), where every digit is ASCII. re.ASCII keeps \b, \s and case folding to ASCII,
# so an Indic letter next to a match counts as a boundary: "x.comಗೆ".
_URL_TLDS = "com in org net io co app link ly me xyz info gov edu".split()
# A scheme, "www.", or a letter or digit, a dot and a common TLD as a whole word ("x.com" in
# "pay.x.com/refund"): the same texts as a whole dotted domain, read in linear time.
_URL = re.compile(
    rf"https?://|(?<![a-z0-9])www\.|[a-z0-9]\.(?:{'|'.join(_URL_TLDS)})\b",
    re.IGNORECASE | re.ASCII,
)
# local-part @ domain . tld, with any TLD of two or more letters.
_EMAIL = re.compile(r"(?<=[^\s@])@[^\s@]+\.[a-z]{2,}", re.IGNORECASE | re.ASCII)
# Seven or more digits, with at most one separator between two of them: a space, a dot, a
# parenthesis or a hyphen (any Unicode hyphen or dash, and the minus sign, as screens render
# them). An optional leading "+".
_PHONE_SEPARATORS = " .()-\u2010\u2011\u2012\u2013\u2014\u2015\u2212"
_PHONE = re.compile(rf"\+?[0-9](?:[{re.escape(_PHONE_SEPARATORS)}]?[0-9]){{6,}}")
# A currency sign, or Rs, Rs. or INR as a whole word in any case, next to a number on either
# side, with at most one space between.
_CURRENCY_SIGN = "[₹$€£¥]"
_MONEY = re.compile(
    rf"(?:{_CURRENCY_SIGN}|(?<![a-z])(?:rs\.?|inr)(?![a-z]))\s?[0-9]"
    rf"|[0-9]\s?(?:{_CURRENCY_SIGN}|(?:rs|inr)(?![a-z]))",
    re.IGNORECASE | re.ASCII,
)


def _normalised(text: str) -> str:
    """NFKC without format characters (category Cf: zero-width spaces and joiners, word
    joiners, soft hyphens, byte order marks), so a fullwidth "OTP", or one split by a
    zero-width space, reads as "OTP".
    """
    folded = unicodedata.normalize("NFKC", text)
    return "".join(char for char in folded if unicodedata.category(char) != "Cf")


def _ascii_digits(text: str) -> str:
    """Every decimal digit (category Nd), of any script, as its ASCII digit."""
    return "".join(
        str(unicodedata.decimal(char)) if unicodedata.category(char) == "Nd" else char
        for char in text
    )


def _speech_text(instruction: str) -> str:
    """`instruction` as Guard A reads it: _normalised, digits as ASCII, each ⟦label⟧ as a
    [[L<n>]] placeholder, then without stray marker characters and with whitespace runs
    collapsed, as speech has them (steps._clean).

    A label's text is on the screen (label_not_on_screen checks it), so it is not read. Its
    placeholder still stands between the text around it, as the label does when spoken:
    "2026 ⟦Year⟧ 12" is not one chain of digits.
    """
    masked = mask_labels(_ascii_digits(_normalised(instruction)))[0]
    return " ".join(masked.replace("⟦", "").replace("⟧", "").split())


def _speech_failures(instruction: str) -> dict[GuardFailure, bool]:
    """Guard A: a web address, email, phone number or money amount the user would hear
    outside the quoted labels. An email's domain does not count as a web address too.
    """
    text = _speech_text(instruction)
    return {
        GuardFailure.unquoted_url: bool(_URL.search(_EMAIL.sub(" ", text))),
        GuardFailure.unquoted_email: bool(_EMAIL.search(text)),
        GuardFailure.unquoted_phone_number: bool(_PHONE.search(text)),
        GuardFailure.unquoted_money: bool(_MONEY.search(text)),
    }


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


def _label_key(text: str) -> str:
    """`text` as the phone's Labels.matches compares it: NFC, whitespace runs collapsed as
    str.split() does (U+0085 included), trimmed, cut to MAX_LABEL_CODE_POINTS code points, then
    without zero-width (non-)joiners. A blank label has the key "".
    """
    collapsed = " ".join(unicodedata.normalize("NFC", text).split())
    return collapsed[:MAX_LABEL_CODE_POINTS].rstrip().translate(_JOINERS)


def done_when_already_true(decision: PlannerDecision, snapshot: ScreenSnapshot) -> bool:
    """True if a next_step's done_when already holds on `snapshot`, before the user acts.

    Such a check proves nothing about the step, and the phone never counts it as done (CD-17):
    a text_visible value already on the screen, an element_gone value already absent (a blank
    value for either), or a toggle_state the target element already has (trimmed, any case).
    A missing target or state is not already true, and screen_changed never is. Labels match
    as on the phone (_label_key). Other statuses are not checked.
    """
    if decision.status != "next_step":
        return False
    kind, value = decision.done_when.kind, decision.done_when.value
    if kind is DoneWhenKind.screen_changed:
        return False
    if kind is DoneWhenKind.toggle_state:
        target = snapshot.element(decision.element_id)
        state = None if target is None else target.state
        return state is not None and state.strip().casefold() == value.strip().casefold()
    key = _label_key(value)
    shown = bool(key) and any(_label_key(label) == key for label in snapshot.labels())
    if kind is DoneWhenKind.element_gone:
        return not shown
    return not key or shown  # text_visible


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
        GuardFailure.target_not_tappable: _untappable_target(decision, snapshot),
        GuardFailure.label_not_on_screen: bool(
            unmatched_labels(instruction, snapshot, extra_labels)
        ),
        GuardFailure.too_long: word_count(instruction) > MAX_INSTRUCTION_WORDS,
        GuardFailure.sensitive_request: mentions_secret(instruction),
        GuardFailure.empty_instruction: word_count(instruction) == 0,
        GuardFailure.done_when_already_true: done_when_already_true(decision, snapshot),
        **_speech_failures(instruction),
    }
    return [failure for failure, is_failed in failed.items() if is_failed]


# Roles the phone gives to something the user can act on even when the node itself is not
# clickable: a switch inside a clickable row, a text field.
_ACTIONABLE_ROLES = frozenset({"button", "list_item", "switch", "edit"})


def _untappable_target(decision: PlannerDecision, snapshot: ScreenSnapshot) -> bool:
    """A next_step tap aimed at plain text that is not clickable, such as a heading or the name
    of a slider: the tap does nothing, so the step could never complete (live run, 28 Dec 2026).
    An unknown target is left to unknown_element.
    """
    if decision.status != "next_step" or decision.action != "tap":
        return False
    target = snapshot.element(decision.element_id)
    return target is not None and not target.clickable and target.role not in _ACTIONABLE_ROLES


def label_element_mismatches(decision: PlannerDecision, snapshot: ScreenSnapshot) -> int:
    """Guard B, log-only (Proposal 3): how many ⟦labels⟧ quoted by a next_step are not its
    target's own label, each quote counted. 0 for other statuses or a missing target.

    Labels match as on the phone (_label_key). Known false positives, counted all the same: a
    heading quoted beside the target, and a child's text that its parent's label folds in
    ("Wi-Fi" for a row labelled "Wi-Fi, Connected").
    """
    if decision.status != "next_step":
        return 0
    target = snapshot.element(decision.element_id)
    if target is None:
        return 0
    own = _label_key(target.label)
    return sum(1 for label in extract_labels(decision.instruction) if _label_key(label) != own)


_DECODER = json.JSONDecoder()
_DECISION_KEYS = frozenset(PlannerDecision.model_fields)
"""A decoded object with any of these keys is a decision, valid or not."""


def _unique_keys(pairs: list[tuple[str, object]]) -> dict[str, object]:
    """An object hook that refuses a key written twice: with the last value winning, a reply
    with "element_id":"e1" and then "e7" was read as e7 (review, 29 Dec)."""
    keys = [key for key, _ in pairs]
    if len(set(keys)) < len(keys):
        raise ValueError("a key is repeated")
    return dict(pairs)


_STRICT_DECODER = json.JSONDecoder(object_pairs_hook=_unique_keys)


def _closing_brace(text: str, start: int) -> int:
    """The index of the "}" that closes the "{" at `start`, outside JSON strings; -1 if it is
    never closed."""
    depth, in_string, escaped = 0, False, False
    for index in range(start, len(text)):
        char = text[index]
        if in_string:
            if escaped:
                escaped = False
            elif char == "\\":
                escaped = True
            elif char == '"':
                in_string = False
        elif char == '"':
            in_string = True
        elif char == "{":
            depth += 1
        elif char == "}":
            depth -= 1
            if depth == 0:
                return index
    return -1


def _top_level_objects(raw: str) -> list[tuple[int, int, object]]:
    """Each JSON object at the top level of `raw`, as (start, end, value), in order.

    A "{" that starts no JSON object is skipped to its closing brace, so an object nested in
    it is never found; if it never closes (a cut-off reply), nothing after it counts.
    """
    found: list[tuple[int, int, object]] = []
    index = raw.find("{")
    while index >= 0:
        try:
            value, end = _DECODER.raw_decode(raw, index)
        except (ValueError, RecursionError):
            end = _closing_brace(raw, index) + 1
            if end == 0:
                break
        else:
            found.append((index, end, value))
        index = raw.find("{", end)
    return found


def extract_json_object(raw: str) -> str:
    """The one decision in a reply that may wrap it in prose or a code fence.

    Every top-level JSON object is read. If exactly one has a decision key, that object is
    returned (parse_decision then checks it). If two or more do, `raw` is returned unchanged,
    which never parses: a draft followed by a correction, or two decisions in an array, gives
    no step, so the call is retried (review, 29 Dec). If none does, the outermost "{...}" as it
    stands; `raw` unchanged if there is no "{" before a "}". A reasoning reply has no
    response_format to keep it bare (29 Dec).
    """
    start = raw.find("{")
    end = raw.rfind("}")
    if start < 0 or end < start:
        return raw
    decisions = [
        raw[first:last]
        for first, last, value in _top_level_objects(raw)
        if isinstance(value, dict) and _DECISION_KEYS & value.keys()
    ]
    if len(decisions) == 1:
        return decisions[0]
    return raw if decisions else raw[start : end + 1]


def _canonical_reply(raw: str) -> str | None:
    """`raw` as one JSON value, re-encoded, or None if it is not exactly one JSON value or any
    object in it repeats a key.

    A done_when of kind screen_changed with no value gets value "". The contract allows an
    empty value for that kind, and leaving it out was the most common unparseable reasoning
    reply (29 Dec). Every other kind still needs one.
    """
    try:
        reply = _STRICT_DECODER.decode(raw)
        if isinstance(reply, dict):
            done_when = reply.get("done_when")
            if (
                isinstance(done_when, dict)
                and done_when.get("kind") == DoneWhenKind.screen_changed.value
                and "value" not in done_when
            ):
                reply = {**reply, "done_when": {**done_when, "value": ""}}
        return json.dumps(reply)
    except (ValueError, RecursionError):
        return None


def parse_decision(raw: str) -> PlannerDecision | None:
    """Read the planner's JSON reply; None if it is not a valid decision.

    A reply that repeats a key, in any object, is not valid. A done_when of kind
    screen_changed may leave out its value, which then reads as "".
    """
    text = _canonical_reply(raw)
    if text is None:
        return None
    try:
        return PlannerDecision.model_validate_json(text)
    except ValueError:  # covers pydantic's ValidationError and unencodable text
        return None


def invalid_reply_fields(raw: str) -> list[str]:
    """Which schema fields made a reply invalid; [] if it is not JSON at all.

    Only known paths are returned, in schema order: a key the model made up is never echoed.
    The reply is read as parse_decision reads it: a repeated key gives [].
    """
    text = _canonical_reply(raw)
    if text is None:
        return []
    try:
        PlannerDecision.model_validate_json(text, extra="forbid")
    except ValidationError as exc:
        errors = exc.errors()
        if any(error["type"] in _NOT_JSON and not error["loc"] for error in errors):
            return []
        paths = {".".join(str(part) for part in error["loc"]) for error in errors}
        fields = [field for field in _REPLY_FIELDS if field in paths]
        return fields + [_UNEXPECTED_FIELD] if paths - set(_REPLY_FIELDS) else fields
    return []
