import logging

import pytest

from nativeguide.domain.models import Language
from nativeguide.sarvam.fake import FakeSarvam
from nativeguide.sarvam.port import SarvamError, SarvamPort
from nativeguide.services.speech import SpeechService
from nativeguide.services.timing import TimedPort


def timings(caplog: pytest.LogCaptureFixture) -> list[logging.LogRecord]:
    return [r for r in caplog.records if r.getMessage().startswith("sarvam_call")]


async def test_every_port_call_is_timed_by_name(caplog: pytest.LogCaptureFixture) -> None:
    caplog.set_level(logging.INFO)
    fake = FakeSarvam(["reply"], transcript="heard")
    port = TimedPort(fake)

    assert isinstance(port, SarvamPort)
    assert await port.transcribe(b"wav", Language.HI, ["Display"]) == "heard"
    assert await port.chat([{"role": "user", "content": "hi"}], None) == "reply"
    assert await port.identify_language("hello") == "en-IN"
    assert await port.translate("hello", Language.HI) == "hello"
    assert await port.speak("hello", Language.HI) == b"ID3fake:hello"

    records = timings(caplog)
    names = [getattr(r, "sarvam_call", None) for r in records]
    assert names == ["transcribe", "chat", "identify_language", "translate", "speak"]
    assert all(isinstance(getattr(r, "ms", None), int) for r in records)
    assert "hello" not in caplog.text
    assert "heard" not in caplog.text


async def test_the_chat_model_is_passed_through() -> None:
    fake = FakeSarvam(["one", "two"])
    port = TimedPort(fake)

    await port.chat([], None, model="talker-x")
    await port.chat([], {"type": "object"})

    assert fake.calls == [("chat", "no_schema", "talker-x"), ("chat", "schema")]


async def test_a_port_without_the_model_keyword_still_gets_calls_without_a_model() -> None:
    class OlderPort(FakeSarvam):
        async def chat(  # type: ignore[override]
            self, messages: list[dict[str, str]], json_schema: dict[str, object] | None
        ) -> str:
            return "reply"

    assert await TimedPort(OlderPort([])).chat([], None) == "reply"


async def test_failed_call_is_timed_and_reraised(caplog: pytest.LogCaptureFixture) -> None:
    caplog.set_level(logging.INFO)
    port = TimedPort(FakeSarvam([]))

    with pytest.raises(SarvamError):
        await port.chat([], None)

    assert [getattr(r, "sarvam_call", None) for r in timings(caplog)] == ["chat"]


async def test_speech_over_timed_port_times_only_real_calls(
    caplog: pytest.LogCaptureFixture,
) -> None:
    caplog.set_level(logging.INFO)
    speech = SpeechService(TimedPort(FakeSarvam([])))

    await speech.speak("hello", Language.HI)
    assert [getattr(r, "sarvam_call", None) for r in timings(caplog)] == ["speak"]

    caplog.clear()
    await speech.speak("hello", Language.HI)  # cache hit: no Sarvam call
    assert timings(caplog) == []


async def test_the_translate_options_are_passed_through() -> None:
    # The port protocol keeps source and model (sarvam/port.py); since L-BE no product path
    # sets them, so the wrapper's forwarding is pinned here.
    fake = FakeSarvam([])
    port = TimedPort(fake)

    await port.translate("hello", Language.TA, source="en-IN", model="sarvam-translate:v1")

    assert fake.calls[-1] == ("translate", "ta-IN", "sarvam-translate:v1")
