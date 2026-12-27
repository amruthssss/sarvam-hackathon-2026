"""Pure helpers for the ⟦…⟧ markers that wrap quoted on-screen labels.

Only a balanced, non-empty, non-nested pair is a marker; any other bracket is plain text.
"""

import re

_MARKER = re.compile(r"⟦([^⟦⟧]+)⟧")
_PLACEHOLDER = re.compile(r"\[\[L(\d+)\]\]")


def extract_labels(text: str) -> list[str]:
    return _MARKER.findall(text)


def mask_labels(text: str) -> tuple[str, list[str]]:
    """Replace the n-th label with [[L{n}]] and return the labels in that order."""
    labels: list[str] = []

    def placeholder(match: re.Match[str]) -> str:
        labels.append(match[1])
        return f"[[L{len(labels) - 1}]]"

    return _MARKER.sub(placeholder, text), labels


def unmask_labels(masked: str, labels: list[str]) -> str:
    """Restore markers by placeholder number; an unknown number is left as it is."""

    def marker(match: re.Match[str]) -> str:
        index = int(match[1])
        return f"⟦{labels[index]}⟧" if index < len(labels) else match[0]

    return _PLACEHOLDER.sub(marker, masked)


def has_placeholder(text: str) -> bool:
    """True if a [[L{n}]] placeholder is left in `text`, such as after unmask_labels."""
    return _PLACEHOLDER.search(text) is not None


def strip_markers(text: str) -> str:
    return _MARKER.sub(r"\1", text)


def word_count(text: str) -> int:
    return len(strip_markers(text).split())
