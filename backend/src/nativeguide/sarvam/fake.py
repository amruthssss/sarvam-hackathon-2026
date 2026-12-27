"""A scripted SarvamPort for tests and for running without an API key."""

from nativeguide.domain.models import Language
from nativeguide.sarvam.port import SarvamError


class FakeSarvam:
    """Deterministic SarvamPort.

    `calls` records method names and non-content arguments only, never text or audio.
    """

    def __init__(
        self,
        chat_replies: list[str],
        transcript: str = "",
        lid: str | None = None,
        translate_suffix: str = "",
        default_chat_reply: str | None = None,
    ) -> None:
        """`lid=None` detects the language by script; `default_chat_reply` is used
        once `chat_replies` runs out.
        """
        self._chat_replies = list(chat_replies)
        self._transcript = transcript
        self._lid = lid
        self._translate_suffix = translate_suffix
        self._default_chat_reply = default_chat_reply
        self.calls: list[tuple[str, ...]] = []

    async def transcribe(self, audio_wav: bytes, language: Language, keyterms: list[str]) -> str:
        self.calls.append(("transcribe", language.value, str(len(keyterms))))
        return self._transcript

    async def chat(
        self, messages: list[dict[str, str]], json_schema: dict[str, object] | None
    ) -> str:
        self.calls.append(("chat", "no_schema" if json_schema is None else "schema"))
        if self._chat_replies:
            return self._chat_replies.pop(0)
        if self._default_chat_reply is not None:
            return self._default_chat_reply
        raise SarvamError("FakeSarvam has no chat reply left")

    async def identify_language(self, text: str) -> str:
        self.calls.append(("identify_language",))
        return self._lid if self._lid is not None else _language_of_script(text)

    async def translate(self, text: str, target: Language) -> str:
        self.calls.append(("translate", target.value))
        return text + self._translate_suffix

    async def speak(self, text: str, language: Language) -> bytes:
        self.calls.append(("speak", language.value))
        return b"ID3fake:" + text.encode()


def _language_of_script(text: str) -> str:
    """Kannada wins over Devanagari; anything else counts as English."""
    if any("\u0c80" <= char <= "\u0cff" for char in text):
        return Language.KN.value
    if any("\u0900" <= char <= "\u097f" for char in text):
        return Language.HI.value
    return Language.EN.value
