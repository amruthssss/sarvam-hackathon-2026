"""Duration logging for Sarvam calls.

Each record is `sarvam_call name=<call> ms=<int>` with the extra attributes `sarvam_call`
(the call name; LogRecord reserves `name`) and `ms`. Never any content.
"""

import logging
import time
from collections.abc import Awaitable

from nativeguide.domain.models import Language
from nativeguide.sarvam.port import SarvamPort

_log = logging.getLogger(__name__)


async def timed[T](name: str, call: Awaitable[T]) -> T:
    """Await `call` and log how long it took, whether it succeeded or raised."""
    start = time.perf_counter()
    try:
        return await call
    finally:
        ms = round((time.perf_counter() - start) * 1000)
        _log.info("sarvam_call name=%s ms=%d", name, ms, extra={"sarvam_call": name, "ms": ms})


class TimedPort:
    """A SarvamPort that logs the duration of every call to the wrapped port."""

    def __init__(self, port: SarvamPort) -> None:
        self._port = port

    async def transcribe(self, audio_wav: bytes, language: Language, keyterms: list[str]) -> str:
        return await timed("transcribe", self._port.transcribe(audio_wav, language, keyterms))

    async def chat(
        self,
        messages: list[dict[str, str]],
        json_schema: dict[str, object] | None,
        *,
        model: str | None = None,
    ) -> str:
        # Without a model the call is made as before, so a port written before the keyword
        # still serves the thinker.
        if model is None:
            return await timed("chat", self._port.chat(messages, json_schema))
        return await timed("chat", self._port.chat(messages, json_schema, model=model))

    async def identify_language(self, text: str) -> str:
        return await timed("identify_language", self._port.identify_language(text))

    async def translate(
        self, text: str, target: Language, *, source: str = "auto", model: str | None = None
    ) -> str:
        # Without options the call is made as before, as for chat.
        if source == "auto" and model is None:
            return await timed("translate", self._port.translate(text, target))
        return await timed(
            "translate", self._port.translate(text, target, source=source, model=model)
        )

    async def speak(self, text: str, language: Language) -> bytes:
        return await timed("speak", self._port.speak(text, language))
