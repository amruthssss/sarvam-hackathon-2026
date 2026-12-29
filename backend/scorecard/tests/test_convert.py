# ruff: noqa: S101, S106
import json
import unicodedata
from xml.sax.saxutils import quoteattr

import pytest

from scorecard.cases import ACCEPTED_LABELS, CASES, FIXTURES, load_fixture
from scorecard.convert import MAX_ELEMENTS, convert

PKG = "com.android.settings"


def node(
    children: str = "",
    *,
    text: str = "",
    desc: str = "",
    cls: str = "android.widget.TextView",
    package: str = PKG,
    bounds: str = "[0,0][100,100]",
    **flags: str,
) -> str:
    attrs = {
        "text": text,
        "class": cls,
        "package": package,
        "content-desc": desc,
        "checkable": "false",
        "checked": "false",
        "clickable": "false",
        "focused": "false",
        "scrollable": "false",
        "password": "false",
        "selected": "false",
        "bounds": bounds,
    }
    attrs.update({k.replace("_", "-"): v for k, v in flags.items()})
    rendered = " ".join(f"{k}={quoteattr(v)}" for k, v in attrs.items())
    return f"<node {rendered}>{children}</node>"


def dump(*nodes: str) -> str:
    root = node("".join(nodes), cls="android.widget.FrameLayout", bounds="[0,0][1080,2400]")
    return (
        "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>"
        f'<hierarchy rotation="0">{root}</hierarchy>'
    )


def labels(snapshot: dict) -> list[str]:
    return [e["label"] for e in snapshot["elements"]]


def test_password_subtree_skipped() -> None:
    xml = dump(
        node(
            node(text="secret child", bounds="[0,10][100,40]"),
            text="hunter2",
            cls="android.widget.EditText",
            password="true",
            bounds="[0,0][100,50]",
        ),
        node(text="Visible", bounds="[0,60][100,90]"),
    )
    snapshot, _ = convert(xml, PKG)
    assert labels(snapshot) == ["Visible"]
    rendered = json.dumps(snapshot)
    assert "hunter2" not in rendered
    assert "secret child" not in rendered
    assert snapshot["has_focused_password"] is False


def test_focused_password_bounds_noted_without_text() -> None:
    xml = dump(
        node(
            text="hunter2",
            cls="android.widget.EditText",
            password="true",
            focused="true",
            bounds="[10,20][300,80]",
        )
    )
    snapshot, _ = convert(xml, PKG)
    assert snapshot["elements"] == []
    assert snapshot["has_focused_password"] is True
    assert snapshot["focused_password_bounds"] == [10, 20, 300, 80]
    assert "hunter2" not in json.dumps(snapshot)


def test_editable_emitted_without_its_text_or_subtree() -> None:
    xml = dump(
        node(
            node(text="typed child", bounds="[0,10][100,40]"),
            text="what the user typed",
            cls="android.widget.EditText",
            hint="Search apps",
            clickable="true",
            bounds="[0,0][500,50]",
        ),
        node(
            text="more typed text",
            desc="Message",
            cls="android.widget.EditText",
            bounds="[0,60][500,110]",
        ),
        node(text="secret", cls="android.widget.EditText", bounds="[0,120][500,170]"),
    )
    snapshot, _ = convert(xml, PKG)
    elements = snapshot["elements"]
    assert [(e["role"], e["label"]) for e in elements] == [
        ("edit", "Search apps"),
        ("edit", "Message"),
        ("edit", ""),
    ]
    assert elements[0]["clickable"] is True
    rendered = json.dumps(snapshot)
    for typed in ("what the user typed", "typed child", "more typed text", "secret"):
        assert typed not in rendered


def test_clickable_row_borrows_first_child_label_once() -> None:
    row = node(
        node(text="Display", bounds="[40,10][500,40]")
        + node(text="Dark theme, font size", bounds="[40,45][500,80]"),
        cls="android.widget.LinearLayout",
        clickable="true",
        bounds="[0,0][1080,100]",
    )
    snapshot, _ = convert(dump(row), PKG)
    elements = snapshot["elements"]
    assert [(e["role"], e["label"]) for e in elements] == [
        ("button", "Display"),
        ("text", "Dark theme, font size"),
    ]
    assert elements[0]["bounds"] == [0, 0, 1080, 100]


def test_borrowing_skips_interactive_and_editable_descendants() -> None:
    row = node(
        node(text="Inner button", clickable="true", bounds="[0,0][100,50]")
        + node(text="typed", cls="android.widget.EditText", bounds="[0,50][100,90]")
        + node(text="Label", bounds="[110,0][500,50]"),
        cls="android.widget.LinearLayout",
        clickable="true",
        bounds="[0,0][1080,100]",
    )
    snapshot, _ = convert(dump(row), PKG)
    found = [(e["role"], e["label"]) for e in snapshot["elements"]]
    assert ("button", "Label") in found
    assert ("button", "Inner button") in found
    assert ("text", "Label") not in found


def test_roles_and_states() -> None:
    xml = dump(
        node(
            node(
                text="Network & internet",
                clickable="true",
                cls="android.widget.LinearLayout",
                bounds="[0,100][1080,200]",
            ),
            cls="androidx.recyclerview.widget.RecyclerView",
            scrollable="true",
            bounds="[0,100][1080,2000]",
        ),
        node(desc="Wi-Fi", checkable="true", checked="true", bounds="[900,300][1000,350]"),
        node(desc="Bluetooth", checkable="true", clickable="true", bounds="[900,400][1000,450]"),
        node(text="Tab", clickable="true", selected="true", bounds="[0,500][200,550]"),
    )
    snapshot, scrollable = convert(xml, PKG)
    found = [(e["role"], e["label"], e["state"]) for e in snapshot["elements"]]
    assert found == [
        ("list_item", "Network & internet", None),
        ("switch", "Wi-Fi", "on"),
        ("switch", "Bluetooth", "off"),
        ("button", "Tab", "selected"),
    ]
    assert scrollable is True


def test_not_scrollable_without_a_scrollable_container() -> None:
    _, scrollable = convert(dump(node(text="Only", bounds="[0,0][100,50]")), PKG)
    assert scrollable is False


def test_sorted_by_top_then_left_with_sequential_ids() -> None:
    xml = dump(
        node(text="C", bounds="[0,300][100,350]"),
        node(text="B", bounds="[500,100][600,150]"),
        node(text="A", bounds="[0,100][100,150]"),
    )
    snapshot, _ = convert(xml, PKG)
    assert [(e["id"], e["label"]) for e in snapshot["elements"]] == [
        ("e1", "A"),
        ("e2", "B"),
        ("e3", "C"),
    ]


def test_at_most_sixty_elements() -> None:
    many = [node(text=f"Item {i}", bounds=f"[0,{i * 10}][100,{i * 10 + 5}]") for i in range(75)]
    snapshot, _ = convert(dump(*many), PKG)
    assert MAX_ELEMENTS == 60
    assert len(snapshot["elements"]) == 60
    assert snapshot["elements"][-1]["id"] == "e60"
    assert snapshot["elements"][-1]["label"] == "Item 59"


def test_other_packages_invalid_bounds_and_invisible_nodes_skipped() -> None:
    xml = dump(
        node(text="Status bar", package="com.android.systemui", bounds="[0,0][1080,60]"),
        node(text="Zero height", bounds="[0,100][100,100]"),
        node(text="Hidden", visible_to_user="false", bounds="[0,200][100,250]"),
        node(text="Kept", bounds="[0,300][100,350]"),
    )
    snapshot, _ = convert(xml, PKG)
    assert labels(snapshot) == ["Kept"]


def test_labels_normalised_like_the_phone() -> None:
    decomposed = unicodedata.normalize("NFD", "Café")
    long_label = "x" * 400
    xml = dump(
        node(text="  Sound \t &   vibration ", bounds="[0,0][100,50]"),
        node(text=decomposed, bounds="[0,60][100,110]"),
        node(text=long_label, bounds="[0,120][100,170]"),
    )
    snapshot, _ = convert(xml, PKG)
    found = labels(snapshot)
    assert found[0] == "Sound & vibration"
    assert found[1] == unicodedata.normalize("NFC", "Café")
    assert len(found[2]) == 300


def test_text_preferred_over_content_description() -> None:
    xml = dump(node(text="Shown", desc="Described", bounds="[0,0][100,50]"))
    snapshot, _ = convert(xml, PKG)
    assert labels(snapshot) == ["Shown"]


def test_snapshot_shape_matches_the_contract() -> None:
    snapshot, _ = convert(dump(node(text="Only", bounds="[0,0][100,50]")), PKG)
    assert set(snapshot) == {
        "package",
        "title",
        "has_focused_password",
        "focused_password_bounds",
        "elements",
    }
    assert snapshot["package"] == PKG
    assert snapshot["title"] is None
    assert set(snapshot["elements"][0]) == {"id", "role", "label", "state", "bounds", "clickable"}


SOURCES = ["home", "display", "textreading", "sound", "accessibility", "bluetooth"]


@pytest.mark.parametrize("name", SOURCES)
def test_committed_fixture_is_the_conversion_of_its_dump(name: str) -> None:
    xml = (FIXTURES / "xml" / f"{name}.xml").read_text(encoding="utf-8")
    snapshot, scrollable = convert(xml, PKG)
    fixture = load_fixture(name)
    assert fixture["snapshot"] == snapshot
    assert fixture["scrollable"] is scrollable


def test_accepted_ids_map_to_the_accepted_labels() -> None:
    for case in CASES:
        elements = {e["id"]: e for e in load_fixture(case.fixture)["snapshot"]["elements"]}
        expected = ACCEPTED_LABELS[case.id]
        assert set(expected) == case.accepted_ids, case.id
        for element_id, names in expected.items():
            assert elements[element_id]["label"] in names, case.id
