from nativeguide.domain.labels import (
    extract_labels,
    has_placeholder,
    mask_labels,
    strip_markers,
    unmask_labels,
    word_count,
)

TEXT = "⟦Display⟧ ಮೇಲೆ ⟦Font size⟧"
UNBALANCED = "⟦Display"


def test_extract_labels_in_order() -> None:
    assert extract_labels(TEXT) == ["Display", "Font size"]


def test_mask_replaces_labels_with_numbered_placeholders() -> None:
    masked, labels = mask_labels(TEXT)

    assert masked == "[[L0]] ಮೇಲೆ [[L1]]"
    assert labels == ["Display", "Font size"]


def test_mask_then_unmask_round_trips() -> None:
    assert unmask_labels(*mask_labels(TEXT)) == TEXT


def test_unmask_follows_placeholder_index_when_reordered() -> None:
    assert unmask_labels("[[L1]] then [[L0]]", ["A", "B"]) == "⟦B⟧ then ⟦A⟧"


def test_unmask_leaves_unknown_placeholder_untouched() -> None:
    assert unmask_labels("[[L0]] [[L5]]", ["A"]) == "⟦A⟧ [[L5]]"


def test_strip_markers_keeps_label_text() -> None:
    assert strip_markers("Tap ⟦OK⟧") == "Tap OK"


def test_unbalanced_marker_is_left_untouched() -> None:
    assert extract_labels(UNBALANCED) == []
    assert mask_labels(UNBALANCED) == (UNBALANCED, [])
    assert unmask_labels(UNBALANCED, []) == UNBALANCED
    assert strip_markers(UNBALANCED) == UNBALANCED
    assert word_count(UNBALANCED) == 1


def test_word_count_ignores_markers() -> None:
    assert word_count("Tap ⟦Font size⟧ now") == 4


def test_has_placeholder() -> None:
    assert has_placeholder("Tap [[L0]] now")
    assert has_placeholder("[[L12]]")
    assert not has_placeholder("Tap ⟦Display⟧ now")
    assert not has_placeholder("[[L]] [L0] [[Lx]]")
