import logging
from collections.abc import Iterator

import pytest

from nativeguide.domain.models import Language
from nativeguide.domain.phrases import ENGLISH, PhraseKey, phrase
from nativeguide.sarvam.fake import FakeSarvam
from nativeguide.sarvam.port import SarvamError
from nativeguide.services.language import clear_phrase_cache, ensure_language, localised_phrase

KANNADA = "⟦Display⟧ ಅನ್ನು ಒತ್ತಿ"
ENGLISH_INSTRUCTION = "Tap ⟦Display⟧ now"


@pytest.fixture(autouse=True)
def _fresh_phrase_cache() -> Iterator[None]:
    clear_phrase_cache()
    yield
    clear_phrase_cache()


class ScriptedPort(FakeSarvam):
    """FakeSarvam with scripted language codes and translations; errors are raised."""

    def __init__(
        self,
        codes: list[str | SarvamError],
        translation: str | SarvamError = "",
    ) -> None:
        super().__init__([])
        self._codes = list(codes)
        self._translation = translation
        self.identified: list[str] = []
        self.translated: list[str] = []

    async def identify_language(self, text: str) -> str:
        self.identified.append(text)
        code = self._codes.pop(0)
        if isinstance(code, SarvamError):
            raise code
        return code

    async def translate(
        self, text: str, target: Language, *, source: str = "auto", model: str | None = None
    ) -> str:
        self.translated.append(text)
        if isinstance(self._translation, SarvamError):
            raise self._translation
        return self._translation


async def test_english_makes_no_port_calls() -> None:
    port = FakeSarvam([])

    assert await ensure_language(ENGLISH_INSTRUCTION, Language.EN, port) == ENGLISH_INSTRUCTION
    assert port.calls == []


async def test_matching_language_is_only_identified() -> None:
    port = FakeSarvam([])

    assert await ensure_language(KANNADA, Language.KN, port) == KANNADA
    assert port.calls == [("identify_language",)]


async def test_labels_are_masked_for_identification() -> None:
    port = ScriptedPort(["kn-IN"])

    await ensure_language(KANNADA, Language.KN, port)

    assert port.identified == ["[[L0]] ಅನ್ನು ಒತ್ತಿ"]


@pytest.mark.parametrize(
    ("detected", "language"),
    [("KN-in", Language.KN), ("or-IN", Language.OD), ("OR-in", Language.OD)],
)
async def test_language_codes_are_normalised(detected: str, language: Language) -> None:
    port = ScriptedPort([detected])

    await ensure_language(KANNADA, language, port)

    assert port.translated == []


async def test_mismatch_is_translated_and_keeps_labels() -> None:
    port = ScriptedPort(["en-IN", "kn-IN"], "[[L0]] ಅನ್ನು ಒತ್ತಿ")

    result = await ensure_language(ENGLISH_INSTRUCTION, Language.KN, port)

    assert result == KANNADA
    assert port.translated == ["Tap [[L0]] now"]
    assert port.identified == ["Tap [[L0]] now", "[[L0]] ಅನ್ನು ಒತ್ತಿ"]


async def test_reordered_labels_are_not_a_loss() -> None:
    port = ScriptedPort(["en-IN", "kn-IN"], "[[L1]] ನಂತರ [[L0]]")

    result = await ensure_language("Tap ⟦Apps⟧ then ⟦Display⟧", Language.KN, port)

    assert result == "⟦Display⟧ ನಂತರ ⟦Apps⟧"


async def test_second_mismatch_returns_the_repaired_text(caplog: pytest.LogCaptureFixture) -> None:
    port = ScriptedPort(["en-IN", "hi-IN"], "[[L0]] ಅನ್ನು ಒತ್ತಿ")

    with caplog.at_level(logging.WARNING):
        result = await ensure_language(ENGLISH_INSTRUCTION, Language.KN, port)

    assert result == KANNADA
    assert "language_mismatch" in caplog.text
    assert "Display" not in caplog.text


@pytest.mark.parametrize(
    "translation",
    [
        "ಅನ್ನು ಒತ್ತಿ",
        "[[L7]] ಅನ್ನು ಒತ್ತಿ",
        "[[L0]] [[L0]] ಅನ್ನು ಒತ್ತಿ",
        "[[L0]] [[L1]] ಅನ್ನು ಒತ್ತಿ",
    ],
    ids=["dropped", "altered", "duplicated", "leftover_placeholder"],
)
async def test_label_loss_returns_the_original(
    translation: str, caplog: pytest.LogCaptureFixture
) -> None:
    port = ScriptedPort(["en-IN"], translation)

    with caplog.at_level(logging.WARNING):
        result = await ensure_language(ENGLISH_INSTRUCTION, Language.KN, port)

    assert result == ENGLISH_INSTRUCTION
    assert "label_loss" in caplog.text
    assert "Display" not in caplog.text


async def test_an_invented_placeholder_without_labels_returns_the_original() -> None:
    port = ScriptedPort(["en-IN"], "[[L0]] ಒತ್ತಿ")

    assert await ensure_language("Tap here", Language.KN, port) == "Tap here"


@pytest.mark.parametrize(
    "port",
    [
        ScriptedPort([SarvamError("boom")]),
        ScriptedPort(["en-IN"], SarvamError("boom")),
        ScriptedPort(["en-IN", SarvamError("boom")], "[[L0]] ಅನ್ನು ಒತ್ತಿ"),
    ],
    ids=["identify", "translate", "recheck"],
)
async def test_sarvam_error_returns_the_original(
    port: ScriptedPort, caplog: pytest.LogCaptureFixture
) -> None:
    with caplog.at_level(logging.WARNING):
        result = await ensure_language(ENGLISH_INSTRUCTION, Language.KN, port)

    assert result == ENGLISH_INSTRUCTION
    assert "language_check_failed" in caplog.text
    assert "Display" not in caplog.text


async def test_tested_language_phrase_needs_no_port_call() -> None:
    port = FakeSarvam([])

    result = await localised_phrase(PhraseKey.REFUSED, Language.KN, port)

    assert result == phrase(PhraseKey.REFUSED, Language.KN)
    assert port.calls == []


async def test_untested_language_phrase_is_translated_once() -> None:
    port = FakeSarvam([], translate_suffix=" (ta)", lid="ta-IN")

    first = await localised_phrase(PhraseKey.REFUSED, Language.TA, port)
    second = await localised_phrase(PhraseKey.REFUSED, Language.TA, port)

    assert first == second == ENGLISH[PhraseKey.REFUSED] + " (ta)"
    assert port.calls == [("translate", "ta-IN"), ("identify_language",)]


async def test_phrase_cache_is_per_key_and_language() -> None:
    port = FakeSarvam([], translate_suffix=" x", lid="ta-IN")

    await localised_phrase(PhraseKey.REFUSED, Language.TA, port)
    await localised_phrase(PhraseKey.WELL_DONE, Language.TA, port)
    await localised_phrase(PhraseKey.REFUSED, Language.TA, port)

    assert [call[0] for call in port.calls].count("translate") == 2


async def test_failed_phrase_translation_falls_back_to_english_uncached() -> None:
    failing = ScriptedPort([], SarvamError("boom"))
    working = ScriptedPort(["ta-IN"], "translated")

    fallback = await localised_phrase(PhraseKey.WELL_DONE, Language.TA, failing)
    retried = await localised_phrase(PhraseKey.WELL_DONE, Language.TA, working)

    assert fallback == ENGLISH[PhraseKey.WELL_DONE]
    assert retried == "translated"


# --- fixed phrases are checked before they are cached ------------------------------

TAMIL = "நன்றாகச் செய்தீர்கள்."
OTHER_MODEL = "sarvam-translate:v1"


class TwoModels(FakeSarvam):
    """translate answers per model (None is the default one); language ID is by script."""

    def __init__(self, default: str | SarvamError, other: str | SarvamError = TAMIL) -> None:
        super().__init__([])
        self.answers: dict[str | None, str | SarvamError] = {None: default, OTHER_MODEL: other}
        self.sent: list[tuple[str, str | None]] = []

    async def identify_language(self, text: str) -> str:
        return "ta-IN" if any("\u0b80" <= char <= "\u0bff" for char in text) else "en-IN"

    async def translate(
        self, text: str, target: Language, *, source: str = "auto", model: str | None = None
    ) -> str:
        self.sent.append((source, model))
        answer = self.answers[model]
        if isinstance(answer, SarvamError):
            raise answer
        return answer


@pytest.mark.parametrize(
    "bad", [ENGLISH[PhraseKey.WELL_DONE], "Nandri, well done."], ids=["source", "latin"]
)
async def test_phrase_untranslated_output_not_cached(bad: str) -> None:
    port = TwoModels(bad, bad)

    await localised_phrase(PhraseKey.WELL_DONE, Language.TA, port)
    port.answers[None] = TAMIL
    second = await localised_phrase(PhraseKey.WELL_DONE, Language.TA, port)

    assert second == TAMIL


async def test_phrase_retries_other_model_when_output_is_english() -> None:
    port = TwoModels(ENGLISH[PhraseKey.WELL_DONE])

    first = await localised_phrase(PhraseKey.WELL_DONE, Language.TA, port)
    second = await localised_phrase(PhraseKey.WELL_DONE, Language.TA, port)

    assert first == second == TAMIL
    assert [model for _, model in port.sent] == [None, OTHER_MODEL]  # then cached


async def test_phrase_retries_other_model_when_the_first_call_fails() -> None:
    port = TwoModels(SarvamError("translate failed"))

    assert await localised_phrase(PhraseKey.WELL_DONE, Language.TA, port) == TAMIL


async def test_phrase_uses_english_source_code() -> None:
    port = TwoModels("Well done.")

    await localised_phrase(PhraseKey.WELL_DONE, Language.TA, port)

    assert [source for source, _ in port.sent] == ["en-IN", "en-IN"]


async def test_phrase_falls_back_to_english_when_both_fail(
    caplog: pytest.LogCaptureFixture,
) -> None:
    caplog.set_level(logging.DEBUG)
    port = TwoModels("Nandri romanized", SarvamError("translate failed"))

    result = await localised_phrase(PhraseKey.WELL_DONE, Language.TA, port)

    assert result == ENGLISH[PhraseKey.WELL_DONE]
    assert len(port.sent) == 2
    assert "romanized" not in caplog.text
    assert "phrase_translation_failed language=ta-IN attempts=2" in caplog.text
