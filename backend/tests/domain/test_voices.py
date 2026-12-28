import pytest

from nativeguide.domain import voices
from nativeguide.domain.models import Language
from nativeguide.domain.voices import DEFAULT_VOICES, TARGET_PACE, pace_for, speaker_for


def test_every_language_has_a_default_voice_of_its_own_language() -> None:
    assert set(DEFAULT_VOICES) == set(Language)
    for language, speaker in DEFAULT_VOICES.items():
        # Odia speaker ids use "or", though the language code is od-IN.
        tag = "or" if language is Language.OD else language.value.split("-")[0]
        assert f"_{tag}_" in speaker
        assert speaker != "shubh_enhi_ads"


def test_the_default_voices_are_the_approved_table() -> None:
    assert {language.value: speaker for language, speaker in DEFAULT_VOICES.items()} == {
        "bn-IN": "roopa_bn_conversational",
        "en-IN": "ritu_en_edtech",
        "gu-IN": "pooja_gu_customer",
        "hi-IN": "ritu_hi_edtech",
        "kn-IN": "chaitra_kn_narration",
        "ml-IN": "sreejith_ml_customer",
        "mr-IN": "ritu_mr_narration",
        "od-IN": "jyotirmayee_or_edtech",
        "pa-IN": "harpreet_pa_narration",
        "ta-IN": "meenakshi_ta_narration",
        "te-IN": "lavanya_te_narration",
    }


@pytest.mark.parametrize(
    ("speaker", "pace"),
    [
        ("ritu_hi_edtech", 0.85),
        ("a_voice_not_listed", 0.85),
        ("sreejith_ml_customer", 0.77),
        ("thenmozhi_ta_customer", 0.77),
        ("manas_or_customer", 0.74),
        ("spoorthi_kn_customer", 0.71),
    ],
)
def test_pace_offsets_the_built_in_speed(speaker: str, pace: float) -> None:
    assert TARGET_PACE == 0.85
    assert pace_for(speaker) == pace


@pytest.mark.parametrize(("speed", "pace"), [(5.0, 0.5), (0.1, 2.0)])
def test_pace_is_clamped(monkeypatch: pytest.MonkeyPatch, speed: float, pace: float) -> None:
    monkeypatch.setitem(voices.BUILT_IN_SPEEDS, "extreme", speed)

    assert pace_for("extreme") == pace


def test_an_override_applies_to_one_language_only() -> None:
    overrides = {Language.HI: "priya_hi_customer"}

    assert speaker_for(Language.HI, overrides) == "priya_hi_customer"
    for language in Language:
        if language is not Language.HI:
            assert speaker_for(language, overrides) == DEFAULT_VOICES[language]


def test_one_voice_for_every_language_wins_over_the_map() -> None:
    overrides = {Language.HI: "priya_hi_customer"}

    for language in Language:
        assert speaker_for(language, overrides, "anushka") == "anushka"
