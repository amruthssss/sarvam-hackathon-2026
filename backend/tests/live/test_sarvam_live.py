"""Smoke tests against the real Sarvam API: `uv run pytest -m live`.

They skip unless SARVAM_API_KEY is set in the environment or backend/.env.
"""

import secrets
from collections.abc import AsyncIterator
from pathlib import Path

import pytest
from pydantic import SecretStr

from nativeguide.config import Settings
from nativeguide.domain.guards import parse_decision
from nativeguide.domain.models import Language, ScreenSnapshot, UiElement
from nativeguide.domain.prompt import PLANNER_SCHEMA, build_planner_messages
from nativeguide.sarvam.http import SarvamHttp

pytestmark = pytest.mark.live

WAV_FIXTURE = Path(__file__).parent / "fixtures" / "speech.wav"
"""A short 16 kHz mono recording. None is committed: TTS returns mp3, not WAV."""


@pytest.fixture
async def sarvam() -> AsyncIterator[SarvamHttp]:
    # The app's own settings, with a throwaway token so that DEMO_TOKEN is not needed.
    settings = Settings(demo_token=SecretStr(secrets.token_urlsafe()))
    if settings.sarvam_api_key is None:
        pytest.skip("SARVAM_API_KEY is not set")
    client = SarvamHttp(
        api_key=settings.sarvam_api_key.get_secret_value(),
        base_url=settings.sarvam_base_url,
        speaker=settings.tts_speaker,
        schema_mode=settings.planner_schema_mode,
    )
    try:
        yield client
    finally:
        await client.aclose()


def _settings_screen() -> ScreenSnapshot:
    labels = ["Network & internet", "Display", "Sound & vibration"]
    return ScreenSnapshot(
        package="com.android.settings",
        title="Settings",
        elements=[
            UiElement(
                id=f"e{number}",
                role="button",
                label=label,
                bounds=(0, 150 * number, 1080, 150 * number + 150),
                clickable=True,
            )
            for number, label in enumerate(labels, start=1)
        ],
    )


async def test_speak_returns_audio(sarvam: SarvamHttp) -> None:
    audio = await sarvam.speak("ನಮಸ್ಕಾರ", Language.KN)

    assert len(audio) > 1024


async def test_identify_language_recognises_kannada(sarvam: SarvamHttp) -> None:
    assert await sarvam.identify_language("ನಮಸ್ಕಾರ") == "kn-IN"


async def test_translate_into_hindi_gives_devanagari(sarvam: SarvamHttp) -> None:
    translated = await sarvam.translate("Open Settings", Language.HI)

    assert any("\u0900" <= char <= "\u097f" for char in translated)


async def test_chat_gives_a_parsable_planner_decision(sarvam: SarvamHttp) -> None:
    messages = build_planner_messages(
        goal="Make the text bigger",
        language=Language.EN,
        history=[],
        last_step=None,
        snapshot=_settings_screen(),
        guard_feedback=[],
    )

    reply = await sarvam.chat(messages, PLANNER_SCHEMA)

    assert parse_decision(reply) is not None


@pytest.mark.skipif(not WAV_FIXTURE.is_file(), reason="no WAV fixture; TTS returns mp3")
async def test_transcribe_runs(sarvam: SarvamHttp) -> None:
    # Keyterms are included because their form encoding is only verified by a real call.
    # A successful reply is the check: an empty transcript raises SarvamError.
    await sarvam.transcribe(WAV_FIXTURE.read_bytes(), Language.KN, ["Display"])
