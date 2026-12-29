"""Make sure spoken lines are in the user's language, repairing them by translation.

Log records carry event keys, language codes and counts only, never text.
"""

import logging

from nativeguide.domain.labels import extract_labels, has_placeholder, mask_labels, unmask_labels
from nativeguide.domain.models import Language
from nativeguide.domain.phrases import ENGLISH, PhraseKey, phrase
from nativeguide.sarvam.port import SarvamError, SarvamPort

_log = logging.getLogger(__name__)

PHRASE_MODELS: tuple[str | None, ...] = (None, "sarvam-translate:v1")
"""Tried in turn for a fixed phrase; None is the port's default (mayura:v1), which leaves
some short lines in English or romanized (measured 29 Dec in gu, ml, pa and ta).
"""

_phrase_cache: dict[tuple[PhraseKey, Language], str] = {}


async def ensure_language(text: str, language: Language, port: SarvamPort) -> str:
    """Return `text` in `language`, keeping its ⟦…⟧ labels.

    English is never checked. The original text comes back if Sarvam fails or if
    translation loses or alters a label.
    """
    if language is Language.EN:
        return text
    masked, labels = mask_labels(text)
    try:
        detected = await port.identify_language(masked)
        if _is_language(detected, language):
            return text
        translated = await port.translate(masked, language)
        repaired = unmask_labels(translated, labels)
        # Sorted, because translation may legitimately reorder the labels. A placeholder left
        # over was invented or altered by the translation.
        found = extract_labels(repaired)
        if has_placeholder(repaired) or sorted(found) != sorted(extract_labels(text)):
            _log.warning(
                "label_loss language=%s expected=%d found=%d",
                language.value,
                len(labels),
                len(found),
            )
            return text
        detected = await port.identify_language(translated)
    except SarvamError:
        _log.warning("language_check_failed language=%s", language.value)
        return text
    if not _is_language(detected, language):
        _log.warning("language_mismatch language=%s detected=%s", language.value, detected)
    return repaired


async def localised_phrase(key: PhraseKey, language: Language, port: SarvamPort) -> str:
    """Return the fixed line in `language`, translating it for untested languages.

    A translation is used, and cached, only if it differs from the English and is identified
    as `language`; otherwise the next model is tried. Falls back to English, uncached.
    """
    fixed = phrase(key, language)
    if fixed is not None:
        return fixed
    cached = _phrase_cache.get((key, language))
    if cached is not None:
        return cached
    english = ENGLISH[key]
    for model in PHRASE_MODELS:
        try:
            translated = await port.translate(
                english, language, source=Language.EN.value, model=model
            )
            if translated.strip() == english:
                continue
            detected = await port.identify_language(translated)
        except SarvamError:
            continue
        if _is_language(detected, language):
            _phrase_cache[key, language] = translated
            return translated
    _log.warning(
        "phrase_translation_failed language=%s attempts=%d", language.value, len(PHRASE_MODELS)
    )
    return english


def clear_phrase_cache() -> None:
    _phrase_cache.clear()


def _is_language(code: str, language: Language) -> bool:
    """Compare a language-ID code; Sarvam may report Odia as "or-IN"."""
    code = code.casefold()
    if code == "or-in":
        code = Language.OD.value.casefold()
    return code == language.value.casefold()
