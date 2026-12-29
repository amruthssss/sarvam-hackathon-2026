"""Make sure spoken lines are in the user's language, repairing them by translation.

Fixed lines need no repair: every language has its table (domain/phrases.py, L-BE).

Log records carry event keys, language codes and counts only, never text.
"""

import logging

from nativeguide.domain.labels import extract_labels, has_placeholder, mask_labels, unmask_labels
from nativeguide.domain.models import Language
from nativeguide.sarvam.port import SarvamError, SarvamPort

_log = logging.getLogger(__name__)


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


def _is_language(code: str, language: Language) -> bool:
    """Compare a language-ID code; Sarvam may report Odia as "or-IN"."""
    code = code.casefold()
    if code == "or-in":
        code = Language.OD.value.casefold()
    return code == language.value.casefold()
