"""Which Bulbul voice speaks each language, and at what pace.

Sarvam's docs, read 28 Dec 2026:
- speaker ids: https://docs.sarvam.ai/api-reference-docs/text-to-speech/convert.md
- built-in speeds, and final speed = built-in speed x pace:
  https://docs.sarvam.ai/api/api-guides-tutorials/text-to-speech/how-to/adjust-the-speed.md
"""

from collections.abc import Mapping

from nativeguide.domain.models import Language

TARGET_PACE = 0.85
"""The final speed for every voice; Sarvam advises 0.8 to 0.9 for instructions."""

DEFAULT_VOICES: dict[Language, str] = {
    Language.BN: "roopa_bn_conversational",
    Language.EN: "ritu_en_edtech",
    Language.GU: "pooja_gu_customer",
    Language.HI: "ritu_hi_edtech",
    Language.KN: "chaitra_kn_narration",
    Language.ML: "sreejith_ml_customer",
    Language.MR: "ritu_mr_narration",
    Language.OD: "jyotirmayee_or_edtech",  # Odia speaker ids use "or"
    Language.PA: "harpreet_pa_narration",
    Language.TA: "meenakshi_ta_narration",
    Language.TE: "lavanya_te_narration",
}

BUILT_IN_SPEEDS: dict[str, float] = {
    "spoorthi_kn_customer": 1.2,
    "manas_or_customer": 1.15,
    "sahana_kn_customer": 1.15,
    "subhashree_or_customer": 1.15,
    "chiranjeevi_te_stories": 1.1,
    "manjunath_kn_ivr": 1.1,
    "rashmita_or_companion": 1.1,
    "sreejith_ml_customer": 1.1,
    "thenmozhi_ta_customer": 1.1,
}
"""The voices Sarvam lists as faster than 1.0; any other is taken as 1.0."""


def pace_for(speaker: str) -> float:
    """The `pace` to send so that `speaker` is heard at TARGET_PACE."""
    pace = round(TARGET_PACE / BUILT_IN_SPEEDS.get(speaker, 1.0), 2)
    return min(max(pace, 0.5), 2.0)


def speaker_for(
    language: Language, overrides: Mapping[Language, str], every_language: str | None = None
) -> str:
    """The voice for `language`: `every_language` if set, else its override, else the default."""
    return every_language or overrides.get(language) or DEFAULT_VOICES[language]
