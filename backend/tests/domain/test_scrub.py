import json
from pathlib import Path

import pytest

from nativeguide.domain.models import ScreenSnapshot, UiElement
from nativeguide.domain.scrub import has_code, scrub_snapshot

# Shared with the phone's OtpFilterTest, so both sides apply the same rule.
CASES = json.loads(
    (
        Path(__file__).resolve().parents[3] / "shared" / "contract" / "examples" / "otp-cases.json"
    ).read_text(encoding="utf-8")
)

SEPARATORS = [" ", "\u00a0", "\u202f", "-", "\u2010", "\u2011", "\u2012", "\u2013", "\u2212"]
SEPARATORS += [".", "/", ",", "_", "\n", "\r", "\t", "\u2009", "\u2014"]

# Code-like inputs live up here and tests take them by position: a failure report shows a
# test's arguments and source lines, so neither may hold a value.
TWO_DIFFERENT = [". ", " .", "\r\n", " \u2014", ", "]
THREE = [" . ", "\r\n\t", "..."]
OTHERS = [":", ";", "|", "\\", "\u2007", "\u2002", "\u2015", "\u3002"]
SPACED_BY_FORMAT_CHARACTERS = "48 \u200b\u200b 29"
OUTSIDE_THE_BASIC_PLANE = "\U0001d7d2\U0001d7d6\U0001d7d0\U0001d7d7"  # mathematical 4 8 2 9
NOT_DECIMAL = "\u2074\u2078\u00b2\u2079"  # superscripts, category No
NON_LATIN_PARTS = ["\u096a", "\u096e", "2\u200b", "9"]
CODE = "482913"
BROKEN_RUN = (["4", "8"], "5", ["2", "9"])

FIXTURE_KEYS = {
    "_comment",
    "drop_text",
    "keep_text",
    "drop_runs",
    "keep_runs",
    "drop_text_accepted_false_positive",
}

# By key and position, so that no test id or failure message holds a value.
DROPPED = [
    (key, i)
    for key in ("drop_text", "drop_text_accepted_false_positive")
    for i in range(len(CASES[key]))
]


def grouped(between: str) -> str:
    """Two 2-digit groups: a code only if `between` joins them."""
    return f"48{between}29"


def el(
    id: str, label: str, role: str = "text", clickable: bool = False, state: str | None = None
) -> UiElement:
    return UiElement(
        id=id, role=role, label=label, state=state, bounds=(0, 0, 10, 10), clickable=clickable
    )


def snap(*elements: UiElement, title: str | None = None) -> ScreenSnapshot:
    return ScreenSnapshot(package="a.b", title=title, elements=list(elements))


def labels(*elements: UiElement) -> list[str]:
    return [e.label for e in scrub_snapshot(snap(*elements)).elements]


def texts(*values: str) -> list[UiElement]:
    return [el(f"e{i}", value) for i, value in enumerate(values)]


def test_every_fixture_key_is_known() -> None:
    # A new key must be added here, and read by a test, or this fails.
    assert set(CASES) == FIXTURE_KEYS


@pytest.mark.parametrize(("key", "index"), DROPPED)
def test_drops_every_fixture_code_in_any_role(key: str, index: int) -> None:
    label = CASES[key][index]
    # The raw string too: the model turns the no-break spaces of a label into plain ones.
    found = has_code(label)
    assert found is True, f"{key} #{index}"
    for role, clickable in (("text", False), ("button", True), ("switch", False)):
        left = len(scrub_snapshot(snap(el("e1", label, role, clickable))).elements)
        assert left == 0, f"{key} #{index} as {role}"
    blanked = scrub_snapshot(snap(title=label)).title is None
    assert blanked is True, f"{key} #{index} as title"


@pytest.mark.parametrize("index", range(len(CASES["keep_text"])))
def test_keeps_ordinary_labels(index: int) -> None:
    label = CASES["keep_text"][index]
    found = has_code(label)
    assert found is False, f"keep_text #{index}"
    element = el("e1", label)
    out = scrub_snapshot(snap(element, title=label))
    kept = out.elements == [element] and out.title == label
    assert kept is True, f"keep_text #{index}"


@pytest.mark.parametrize("index", range(len(SEPARATORS)))
def test_one_or_two_separators_join_groups(index: int) -> None:
    separator = SEPARATORS[index]
    for count, joins in ((1, True), (2, True), (3, False)):
        result = has_code(grouped(separator * count))
        assert result is joins, f"separator #{index}, {count} times"


@pytest.mark.parametrize("index", range(len(TWO_DIFFERENT)))
def test_two_different_separators_join_groups(index: int) -> None:
    result = has_code(grouped(TWO_DIFFERENT[index]))
    assert result is True, f"run #{index}"


@pytest.mark.parametrize("index", range(len(THREE)))
def test_three_separators_break_a_chain(index: int) -> None:
    result = has_code(grouped(THREE[index]))
    assert result is False, f"run #{index}"


def test_format_characters_do_not_lengthen_a_separator_run() -> None:
    result = has_code(SPACED_BY_FORMAT_CHARACTERS)
    assert result is True, "format characters"


@pytest.mark.parametrize("index", range(len(OTHERS)))
def test_nothing_else_joins_groups(index: int) -> None:
    result = has_code(grouped(OTHERS[index]))
    assert result is False, f"other #{index}"


def test_digits_outside_the_basic_plane_count() -> None:
    result = has_code(OUTSIDE_THE_BASIC_PLANE)
    assert result is True, "outside the basic plane"


def test_digits_that_are_not_decimal_are_ignored() -> None:
    result = has_code(NOT_DECIMAL)
    assert result is False, "not decimal"


def test_split_runs() -> None:
    for i, run in enumerate(CASES["drop_runs"]):
        between = labels(el("c", "Code"), *texts(*run), el("n", "Next")) == ["Code", "Next"]
        assert between is True, f"drop_runs #{i} between words"
        alone = labels(*texts(*run)) == []
        assert alone is True, f"drop_runs #{i} alone"
    for i, run in enumerate(CASES["keep_runs"]):
        kept = labels(*texts(*run)) == run
        assert kept is True, f"keep_runs #{i}"


def test_split_run_parts_are_read_like_any_other_text() -> None:
    dropped = labels(*texts(*NON_LATIN_PARTS)) == []
    assert dropped is True, "non-Latin parts"


def test_keypad_keys_are_kept() -> None:
    keys = [el(f"e{d}", str(d), role="button", clickable=True) for d in range(10)]
    kept = labels(*keys) == [str(d) for d in range(10)]
    assert kept is True, "keypad"


@pytest.mark.parametrize(("role", "clickable"), [("button", False), ("text", True)])
def test_anything_but_plain_text_breaks_a_run(role: str, clickable: bool) -> None:
    before, middle, after = BROKEN_RUN
    key = el("k", middle, role=role, clickable=clickable)
    kept = labels(*texts(*before), key, *texts(*after)) == [*before, middle, *after]
    assert kept is True, f"broken by {role}"


def test_kept_elements_are_unchanged() -> None:
    element = el("e7", "Wi\u200b-Fi", state="on")
    unchanged = scrub_snapshot(snap(el("e1", CODE), element)).elements == [element]
    assert unchanged is True, "kept element"


def test_a_code_in_state_drops_the_element() -> None:
    left = len(scrub_snapshot(snap(el("e1", "Wi-Fi", state=CODE))).elements)
    assert left == 0, "code in state"


def test_password_focus_survives() -> None:
    s = ScreenSnapshot(
        package="a.b",
        has_focused_password=True,
        focused_password_bounds=(1, 2, 3, 4),
        elements=[],
    )
    assert scrub_snapshot(s) == s


def test_scrubbing_twice_changes_nothing() -> None:
    # Fix round 1, M6: plan_step scrubs again what /v1/step already scrubbed. A code dropped
    # between short digit texts joins them into one run, which goes in the same call.
    before, _, after = BROKEN_RUN
    code = el("c", CODE, role="button", clickable=True)
    parts = [el(f"p{i}", part) for i, part in enumerate([*before, *after])]
    screen = snap(*parts[:2], code, *parts[2:])

    once = scrub_snapshot(screen)

    stable = scrub_snapshot(once) == once
    joined_run_dropped = once.elements == []
    assert stable is True, "scrubbed twice"
    assert joined_run_dropped is True, "run joined by a dropped code"
