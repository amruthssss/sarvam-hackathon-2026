import pytest

from nativeguide.domain.models import Language
from nativeguide.sarvam.fake import FakeSarvam
from nativeguide.sarvam.port import SarvamError, SarvamPort

MESSAGES = [{"role": "user", "content": "private screen text"}]


def test_fake_satisfies_the_port() -> None:
    assert isinstance(FakeSarvam(chat_replies=[]), SarvamPort)


async def test_chat_returns_replies_in_order_then_raises() -> None:
    replies = ["one", "two"]
    fake = FakeSarvam(chat_replies=replies)

    assert await fake.chat(MESSAGES, None) == "one"
    assert await fake.chat(MESSAGES, None) == "two"
    with pytest.raises(SarvamError):
        await fake.chat(MESSAGES, None)
    assert replies == ["one", "two"]


async def test_chat_falls_back_to_default_reply_when_exhausted() -> None:
    fake = FakeSarvam(chat_replies=["one"], default_chat_reply="again")

    assert [await fake.chat(MESSAGES, None) for _ in range(3)] == ["one", "again", "again"]


async def test_transcribe_returns_the_scripted_transcript() -> None:
    fake = FakeSarvam(chat_replies=[], transcript="hello")

    assert await fake.transcribe(b"wav", Language.KN, []) == "hello"


@pytest.mark.parametrize(
    ("text", "expected"),
    [
        ("Tap ಸರಿ now", "kn-IN"),
        ("ಸರಿ और", "kn-IN"),
        ("Tap ठीक now", "hi-IN"),
        ("Tap OK now", "en-IN"),
        ("", "en-IN"),
    ],
)
async def test_identify_language_detects_by_script(text: str, expected: str) -> None:
    assert await FakeSarvam(chat_replies=[]).identify_language(text) == expected


async def test_identify_language_returns_the_fixed_value_when_set() -> None:
    fake = FakeSarvam(chat_replies=[], lid="ta-IN")

    assert await fake.identify_language("ಸರಿ") == "ta-IN"


async def test_translate_appends_the_suffix() -> None:
    fake = FakeSarvam(chat_replies=[], translate_suffix=" [hi]")

    assert await fake.translate("Tap OK", Language.HI) == "Tap OK [hi]"


async def test_speak_is_deterministic() -> None:
    fake = FakeSarvam(chat_replies=[])

    first = await fake.speak("ಸರಿ", Language.KN)

    assert first == b"ID3fake:" + "ಸರಿ".encode()
    assert await fake.speak("ಸರಿ", Language.KN) == first


async def test_calls_record_method_names_and_no_content() -> None:
    fake = FakeSarvam(chat_replies=["secret reply", "{}"], transcript="secret transcript")

    await fake.transcribe(b"secret audio", Language.KN, ["secretA", "secretB", "secretC"])
    await fake.chat(MESSAGES, {"title": "secret schema"})
    await fake.chat(MESSAGES, None, model="talker-x")
    await fake.identify_language("secret text")
    await fake.translate("secret text", Language.HI)
    await fake.speak("secret text", Language.KN)

    # Exact equality: nothing beyond these non-content values is recorded.
    assert fake.calls == [
        ("transcribe", "kn-IN", "3"),
        ("chat", "schema"),
        ("chat", "no_schema", "talker-x"),
        ("identify_language",),
        ("translate", "hi-IN"),
        ("speak", "kn-IN"),
    ]
    recorded = " ".join(part for call in fake.calls for part in call)
    assert "secret" not in recorded
    assert "private" not in recorded
