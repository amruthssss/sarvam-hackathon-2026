"""Removes text that may hold a one-time code from a snapshot, before anything reads it.

The second line of defence behind the phone's OtpFilter, with the same rule;
`shared/contract/examples/otp-cases.json` pins both.

For matching only, invisible format characters (Cf) are removed and digits of any script are
read as ASCII digits; a kept label is unchanged. A group is a maximal run of digits. Groups
joined by a run of 1 or 2 separators (space-like, hyphen-like, punctuation or line break) form a
chain. Text holds a code when a group, or consecutive groups of a chain, have 4 to 8 digits in all.
Years, dates, prices, version and build numbers, IP and phone numbers may be dropped too (accepted).

An element whose label holds a code is dropped, whatever its role, and a title that holds one is
removed. A run of non-clickable text elements of 1 to 3 digits each is dropped when it has 4 or
more digits in all. Unlike the phone, an element whose state holds a code is dropped too.
"""

import re
import unicodedata
from itertools import groupby

from nativeguide.domain.models import ScreenSnapshot, UiElement

_MIN_CODE_DIGITS = 4
_MAX_CODE_DIGITS = 8
_MAX_SPLIT_PART_DIGITS = 3

# U+0020, U+00A0, U+202F, U+002D, U+2010, U+2011, U+2012, U+2013, U+2212, U+002E, U+002F,
# U+002C, U+005F, U+000A, U+000D, U+0009, U+2009 and U+2014, as in OtpFilter.
_SEPARATOR = (
    r"[\u0020\u00a0\u202f\u002d\u2010\u2011\u2012\u2013\u2212"
    r"\u002e\u002f\u002c\u005f\u000a\u000d\u0009\u2009\u2014]"
)
_CHAIN = re.compile(rf"[0-9]+(?:{_SEPARATOR}{{1,2}}[0-9]+)*")
_DIGITS = re.compile(r"[0-9]+")


def has_code(text: str) -> bool:
    """Whether `text` holds a group or chain of 4 to 8 digits."""
    return any(
        _holds_code([len(group) for group in _DIGITS.findall(chain)])
        for chain in _CHAIN.findall(_normalise(text))
    )


def scrub_snapshot(snapshot: ScreenSnapshot) -> ScreenSnapshot:
    """`snapshot` without the text that may hold a code. Kept elements are unchanged.

    Idempotent: dropping an element can join two short digit runs into one, so the rule is
    applied again until nothing more is dropped. Scrubbing a scrubbed snapshot changes nothing.
    """
    while True:
        scrubbed = _scrubbed_once(snapshot)
        if scrubbed == snapshot:
            return scrubbed
        snapshot = scrubbed


def _scrubbed_once(snapshot: ScreenSnapshot) -> ScreenSnapshot:
    elements: list[UiElement] = []
    for is_part, group in groupby(snapshot.elements, key=lambda e: _split_digits(e) > 0):
        run = list(group)
        if is_part and sum(map(_split_digits, run)) >= _MIN_CODE_DIGITS:
            continue
        elements += [e for e in run if not (has_code(e.label) or has_code(e.state or ""))]
    title = snapshot.title
    if title is not None and has_code(title):
        title = None
    return snapshot.model_copy(update={"title": title, "elements": elements})


def _split_digits(element: UiElement) -> int:
    """The digit count of a non-clickable text that is only 1 to 3 digits, else 0."""
    if element.role != "text" or element.clickable:
        return 0
    label = _normalise(element.label).strip()
    return len(label) if len(label) <= _MAX_SPLIT_PART_DIGITS and _DIGITS.fullmatch(label) else 0


def _normalise(text: str) -> str:
    """Without format characters, and with every decimal digit, of any script, as ASCII."""
    chars: list[str] = []
    for ch in text:
        category = unicodedata.category(ch)
        if category == "Nd":
            chars.append(str(unicodedata.decimal(ch)))
        elif category != "Cf":
            chars.append(ch)
    return "".join(chars)


def _holds_code(groups: list[int]) -> bool:
    """Whether some consecutive groups of a chain, possibly one, have 4 to 8 digits in all."""
    for first in range(len(groups)):
        total = 0
        for size in groups[first:]:
            total += size
            if total > _MAX_CODE_DIGITS:
                break
            if total >= _MIN_CODE_DIGITS:
                return True
    return False
