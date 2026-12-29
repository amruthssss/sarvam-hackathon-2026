"""uiautomator XML dump -> ScreenSnapshot JSON, by the phone's SnapshotBuilder rules.

Reference: android/core/src/main/kotlin/app/nativeguide/core/screen/SnapshotBuilder.kt.

- A password node and its whole subtree are skipped; only its bounds are kept, when it is
  focused, as `focused_password_bounds`. Its text is never read.
- An editable node (EditText) is emitted as an `edit` element without descending into it. Its
  label is its hint, else its content description; never its text (what the user typed).
- A clickable or checkable node is an element; its label is its own text (else content
  description), else the first labelled descendant in reading order that is not interactive,
  editable or a password. That descendant is consumed: it is not emitted again.
- Every other labelled, unconsumed node becomes a `text` element.
- Roles: edit, switch (checkable), list_item (clickable child of a list), button (clickable),
  text. State: on/off for checkable, "selected" for a selected node, else none.
- Labels: NFC, single spaces, trimmed, at most 300 code points (the phone's Labels.normalise).
- Sorted by top, then left; ids e1, e2, ...; at most 60 elements.

Approximations, because uiautomator XML is not the live node tree:
- XML has no collection-item info: a clickable child of a RecyclerView or ListView stands in
  for `isCollectionItem`.
- Only nodes of `package` are read (the phone reads only the active app's window).
- A node with visible-to-user="false" is skipped with its subtree when the dump has that
  attribute; dumps without it list visible nodes only.
- The phone's "content description is the typed text" check for editable nodes has no XML
  equivalent; the content description is used.

Also returns `scrollable`: whether any read node of the package is scrollable. On a page opened
at its top (as these captures were), a scrollable list can scroll forward.

The output holds labels only. Nothing here imports `nativeguide`.
"""

from __future__ import annotations

import json
import re
import unicodedata
import xml.etree.ElementTree as ET  # noqa: S405 - parses our own uiautomator dumps only
from pathlib import Path
from typing import Any

MAX_ELEMENTS = 60
MAX_LABEL_CODE_POINTS = 300
MAX_DEPTH = 64
MAX_VISITED = 5000

_BOUNDS = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")
_LISTS = ("RecyclerView", "ListView")

Bounds = tuple[int, int, int, int]


def normalise(raw: str | None) -> str:
    """NFC, single spaces, trimmed, at most MAX_LABEL_CODE_POINTS code points."""
    if not raw:
        return ""
    collapsed = " ".join(unicodedata.normalize("NFC", raw).split())
    return collapsed[:MAX_LABEL_CODE_POINTS].rstrip()


def convert(xml_text: str, package: str) -> tuple[dict[str, Any], bool]:
    """The ScreenSnapshot JSON of the dump's `package` window, and whether it scrolls."""
    root = ET.fromstring(xml_text)  # noqa: S314 - our own dumps, not untrusted input
    return _Walk(root, package).read()


CAPTURE_NOTE = (
    "Android 14 (API 34) emulator, stock Settings, 1080x2400, dummy state; opened by intent, "
    "no taps; uiautomator dump 29 Dec 2026"
)
PRIVACY_NOTE = "reviewed 29 Dec 2026: Settings labels only, no personal data"


def write_fixtures(fixtures_dir: Path, package: str = "com.android.settings") -> list[Path]:
    """Convert every fixtures_dir/xml/*.xml into fixtures_dir/<name>.json."""
    written = []
    for source in sorted((fixtures_dir / "xml").glob("*.xml")):
        snapshot, scrollable = convert(source.read_text(encoding="utf-8"), package)
        fixture = {
            "source": f"xml/{source.name}",
            "capture": CAPTURE_NOTE,
            "privacy": PRIVACY_NOTE,
            "scrollable": scrollable,
            "snapshot": snapshot,
        }
        target = fixtures_dir / f"{source.stem}.json"
        target.write_text(json.dumps(fixture, ensure_ascii=False, indent=1) + "\n", "utf-8")
        written.append(target)
    return written


def _bounds(node: ET.Element) -> Bounds | None:
    match = _BOUNDS.fullmatch(node.get("bounds", ""))
    if match is None:
        return None
    left, top, right, bottom = (int(v) for v in match.groups())
    return (left, top, right, bottom) if left < right and top < bottom else None


def _flag(node: ET.Element, name: str) -> bool:
    return node.get(name) == "true"


def _visible(node: ET.Element) -> bool:
    return node.get("visible-to-user") != "false"


def _editable(node: ET.Element) -> bool:
    return _flag(node, "editable") or "EditText" in node.get("class", "")


def _interactive(node: ET.Element) -> bool:
    return _flag(node, "clickable") or _flag(node, "checkable")


def _own_label(node: ET.Element) -> str:
    """Only for nodes known to be neither password nor editable."""
    return normalise(node.get("text")) or normalise(node.get("content-desc"))


def _editable_label(node: ET.Element) -> str:
    """The hint, else the content description; never the text, which the user typed."""
    return normalise(node.get("hint")) or normalise(node.get("content-desc"))


def _state(node: ET.Element) -> str | None:
    if _flag(node, "checkable"):
        return "on" if _flag(node, "checked") else "off"
    if _flag(node, "selected"):
        return "selected"
    return None


class _Walk:
    def __init__(self, root: ET.Element, package: str) -> None:
        self._root = root
        self._package = package
        self._parent = {child: parent for parent in root.iter() for child in parent}
        self._consumed: set[int] = set()
        self._candidates: list[tuple[ET.Element, str, str, Bounds]] = []
        self._focused_password: Bounds | None = None
        self._scrollable = False
        self._visited = 0

    def read(self) -> tuple[dict[str, Any], bool]:
        stack: list[tuple[ET.Element, int]] = [
            (child, 0) for child in reversed(list(self._root)) if child.tag == "node"
        ]
        while stack and self._take_visit():
            node, depth = stack.pop()
            if node.get("package") != self._package or not _visible(node):
                continue
            if _flag(node, "password"):
                if self._focused_password is None and _flag(node, "focused"):
                    self._focused_password = _bounds(node)
                continue
            if _flag(node, "scrollable"):
                self._scrollable = True
            bounds = _bounds(node)
            if _editable(node):
                if bounds is not None:
                    self._candidates.append((node, "edit", _editable_label(node), bounds))
                continue
            children = self._children(node) if depth < MAX_DEPTH else []
            if _interactive(node):
                if bounds is not None:
                    label = _own_label(node) or self._borrow(children, depth + 1)
                    self._candidates.append((node, self._role(node), label, bounds))
            elif bounds is not None and id(node) not in self._consumed:
                label = _own_label(node)
                if label:
                    self._candidates.append((node, "text", label, bounds))
            stack.extend((child, depth + 1) for child in reversed(children))
        return self._snapshot(), self._scrollable

    def _borrow(self, children: list[ET.Element], depth: int) -> str:
        """The first non-blank label among the descendants, in reading order (D1)."""
        if depth > MAX_DEPTH:
            return ""
        stack = [(child, depth) for child in reversed(children)]
        while stack and self._take_visit():
            node, level = stack.pop()
            if node.get("package") != self._package or not _visible(node):
                continue
            if _flag(node, "password") or _editable(node) or _interactive(node):
                continue
            label = _own_label(node)
            if label:
                self._consumed.add(id(node))
                return label
            if level < MAX_DEPTH:
                stack.extend((child, level + 1) for child in reversed(self._children(node)))
        return ""

    def _role(self, node: ET.Element) -> str:
        if _flag(node, "checkable"):
            return "switch"
        parent = self._parent.get(node)
        if parent is not None and any(name in parent.get("class", "") for name in _LISTS):
            return "list_item"
        return "button"

    def _children(self, node: ET.Element) -> list[ET.Element]:
        return [child for child in node if child.tag == "node"]

    def _take_visit(self) -> bool:
        if self._visited >= MAX_VISITED:
            return False
        self._visited += 1
        return True

    def _snapshot(self) -> dict[str, Any]:
        ordered = sorted(self._candidates, key=lambda c: (c[3][1], c[3][0]))
        elements = [
            {
                "id": f"e{index + 1}",
                "role": role,
                "label": label,
                "state": _state(node),
                "bounds": list(bounds),
                "clickable": _flag(node, "clickable"),
            }
            for index, (node, role, label, bounds) in enumerate(ordered[:MAX_ELEMENTS])
        ]
        password = self._focused_password
        return {
            "package": self._package,
            "title": None,
            "has_focused_password": password is not None,
            "focused_password_bounds": None if password is None else list(password),
            "elements": elements,
        }


if __name__ == "__main__":
    for path in write_fixtures(Path(__file__).parent / "fixtures"):
        print(f"wrote {path.name}")
