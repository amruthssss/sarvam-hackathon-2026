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


@pytest.mark.parametrize("label", CASES["drop_text"])
def test_drops_every_fixture_code_in_any_role(label: str) -> None:
    # The raw string too: the model turns the no-break spaces of a label into plain ones.
    assert has_code(label)
    for role, clickable in (("text", False), ("button", True), ("switch", False)):
        assert scrub_snapshot(snap(el("e1", label, role, clickable))).elements == []
    assert scrub_snapshot(snap(title=label)).title is None


@pytest.mark.parametrize("label", CASES["keep_text"])
def test_keeps_ordinary_labels(label: str) -> None:
    assert not has_code(label)
    element = el("e1", label)
    out = scrub_snapshot(snap(element, title=label))
    assert out.elements == [element] and out.title == label


@pytest.mark.parametrize("separator", SEPARATORS, ids=ascii)
def test_one_separator_of_the_set_joins_groups(separator: str) -> None:
    assert has_code(f"48{separator}29")
    assert not has_code(f"48{separator}{separator}29")


@pytest.mark.parametrize(
    "other", [".", ",", "/", ":", "_", "\n", "\t", "\u2007", "\u2009", "\u2014"], ids=ascii
)
def test_nothing_else_joins_groups(other: str) -> None:
    assert not has_code(f"48{other}29")


def test_digits_outside_the_basic_plane_count() -> None:
    assert has_code("\U0001d7d2\U0001d7d6\U0001d7d0\U0001d7d7")  # mathematical 4 8 2 9


def test_digits_that_are_not_decimal_are_ignored() -> None:
    assert not has_code("\u2074\u2078\u00b2\u2079")  # superscripts, category No


def test_split_runs() -> None:
    for run in CASES["drop_runs"]:
        assert labels(el("c", "Code"), *texts(*run), el("n", "Next")) == ["Code", "Next"]
        assert labels(*texts(*run)) == []
    for run in CASES["keep_runs"]:
        assert labels(*texts(*run)) == run


def test_split_run_parts_are_read_like_any_other_text() -> None:
    assert labels(*texts("\u096a", "\u096e", "2\u200b", "9")) == []


def test_keypad_keys_are_kept() -> None:
    keys = [el(f"e{d}", str(d), role="button", clickable=True) for d in range(10)]
    assert labels(*keys) == [str(d) for d in range(10)]


@pytest.mark.parametrize(("role", "clickable"), [("button", False), ("text", True)])
def test_anything_but_plain_text_breaks_a_run(role: str, clickable: bool) -> None:
    key = el("k", "5", role=role, clickable=clickable)
    assert labels(*texts("4", "8"), key, *texts("2", "9")) == ["4", "8", "5", "2", "9"]


def test_kept_elements_are_unchanged() -> None:
    kept = el("e7", "Wi\u200b-Fi", state="on")
    assert scrub_snapshot(snap(el("e1", "482913"), kept)).elements == [kept]


def test_a_code_in_state_drops_the_element() -> None:
    assert scrub_snapshot(snap(el("e1", "Wi-Fi", state="482913"))).elements == []


def test_password_focus_survives() -> None:
    s = ScreenSnapshot(
        package="a.b",
        has_focused_password=True,
        focused_password_bounds=(1, 2, 3, 4),
        elements=[],
    )
    assert scrub_snapshot(s) == s
