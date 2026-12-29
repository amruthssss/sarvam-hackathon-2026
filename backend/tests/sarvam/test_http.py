import asyncio
import base64
import json
import logging
import traceback
from collections.abc import AsyncIterator, Awaitable, Callable
from email.message import Message
from email.parser import BytesParser
from email.policy import HTTP
from typing import Any

import httpx
import pytest
import respx

from nativeguide.domain.models import Language
from nativeguide.sarvam.http import (
    KeyVerdict,
    SarvamHttp,
    SarvamKeyRejected,
    key_verdict,
    request_key,
)
from nativeguide.sarvam.port import (
    SarvamCutOff,
    SarvamError,
    SarvamPort,
    SarvamRateLimited,
    SarvamTimeout,
)

KEY = "test-key-not-real"
BASE = "https://api.sarvam.ai"
SECRET_BODY = "distinctive-response-body-7f3a"
SECRET_INPUT = "distinctive-request-text-91bc"
MESSAGES = [{"role": "user", "content": SECRET_INPUT}]
SCHEMA: dict[str, object] = {"type": "object", "properties": {"a": {"type": "string"}}}

Call = Callable[[SarvamHttp], Awaitable[object]]

# name, path, timeout in seconds, call, a successful response body
OPERATIONS: list[tuple[str, str, float, Call, dict[str, Any]]] = [
    (
        "transcribe",
        "/speech-to-text",
        20.0,
        lambda s: s.transcribe(b"RIFFwav", Language.KN, ["UPI"]),
        {"transcript": "hello"},
    ),
    (
        "chat",
        "/v2/chat/completions",
        36.0,  # above the 34 s planner call cap (review ANS-PAR, m-5)
        lambda s: s.chat(MESSAGES, None),
        {"choices": [{"message": {"content": "reply"}}]},
    ),
    (
        "identify_language",
        "/text-lid",
        10.0,
        lambda s: s.identify_language(SECRET_INPUT),
        {"language_code": "kn-IN"},
    ),
    (
        "translate",
        "/translate",
        10.0,
        lambda s: s.translate(SECRET_INPUT, Language.HI),
        {"translated_text": "namaste"},
    ),
    (
        "speak",
        "/text-to-speech",
        15.0,
        lambda s: s.speak(SECRET_INPUT, Language.EN),
        {"audios": [base64.b64encode(b"ID3mp3").decode()]},
    ),
]
EXPECTED_RESULTS = ["hello", "reply", "kn-IN", "namaste", b"ID3mp3"]
OPERATION_IDS = [operation[0] for operation in OPERATIONS]


@pytest.fixture
async def sarvam() -> AsyncIterator[SarvamHttp]:
    adapter = SarvamHttp(KEY)
    yield adapter
    await adapter.aclose()


@pytest.fixture
def api() -> Any:
    with respx.mock(base_url=BASE) as router:
        yield router


def sent_json(route: respx.Route) -> Any:
    return json.loads(route.calls.last.request.content)


def sent_parts(route: respx.Route) -> list[Message]:
    request = route.calls.last.request
    head = f"Content-Type: {request.headers['content-type']}\r\n\r\n".encode()
    message = BytesParser(policy=HTTP).parsebytes(head + request.read())
    return list(message.iter_parts())  # type: ignore[attr-defined]


def fields(parts: list[Message], name: str) -> list[str]:
    return [
        part.get_payload(decode=True).decode()  # type: ignore[union-attr]
        for part in parts
        if part.get_param("name", header="content-disposition") == name
    ]


def assert_safe(error: SarvamError) -> None:
    text = "".join(traceback.format_exception(error))
    for secret in (KEY, SECRET_BODY, SECRET_INPUT):
        assert secret not in text
        assert secret not in repr(error)
    assert error.__cause__ is None
    assert error.__context__ is None


def test_implements_the_port() -> None:
    assert isinstance(SarvamHttp(KEY), SarvamPort)


@pytest.mark.parametrize(
    ("operation", "expected"),
    list(zip(OPERATIONS, EXPECTED_RESULTS, strict=True)),
    ids=OPERATION_IDS,
)
async def test_path_key_timeout_and_parsed_result(
    sarvam: SarvamHttp,
    api: respx.Router,
    operation: tuple[str, str, float, Call, dict[str, Any]],
    expected: object,
) -> None:
    _, path, seconds, call, body = operation
    route = api.post(path).respond(json=body)

    assert await call(sarvam) == expected

    request = route.calls.last.request
    assert request.headers["api-subscription-key"] == KEY
    assert request.extensions["timeout"] == dict.fromkeys(
        ("connect", "read", "write", "pool"), seconds
    )


async def test_transcribe_sends_multipart_fields(sarvam: SarvamHttp, api: respx.Router) -> None:
    route = api.post("/speech-to-text").respond(json={"transcript": "hello"})

    await sarvam.transcribe(b"RIFFwav", Language.KN, ["UPI", "Pay now"])

    parts = sent_parts(route)
    assert fields(parts, "model") == ["saaras:v4"]
    assert fields(parts, "mode") == ["codemix"]
    assert fields(parts, "language_code") == ["kn-IN"]
    # Sarvam requires one `keyterms` field holding a JSON array of strings (live 400 otherwise).
    assert [json.loads(value) for value in fields(parts, "keyterms")] == [["UPI", "Pay now"]]
    assert fields(parts, "file") == ["RIFFwav"]


async def test_transcribe_sends_indic_keyterms_as_one_json_array(
    sarvam: SarvamHttp, api: respx.Router
) -> None:
    route = api.post("/speech-to-text").respond(json={"transcript": "hello"})

    await sarvam.transcribe(b"RIFFwav", Language.KN, ["ಪ್ರದರ್ಶನ", "Font size"])

    assert [json.loads(value) for value in fields(sent_parts(route), "keyterms")] == [
        ["ಪ್ರದರ್ಶನ", "Font size"]
    ]


@pytest.mark.parametrize(("given", "sent"), [(0, 0), (50, 50), (60, 50)])
async def test_transcribe_sends_at_most_50_keyterms(
    sarvam: SarvamHttp, api: respx.Router, given: int, sent: int
) -> None:
    route = api.post("/speech-to-text").respond(json={"transcript": "hello"})

    await sarvam.transcribe(b"RIFFwav", Language.EN, [f"term{i}" for i in range(given)])

    expected = [[f"term{i}" for i in range(sent)]] if sent else []
    assert [json.loads(value) for value in fields(sent_parts(route), "keyterms")] == expected


@pytest.mark.parametrize(
    ("schema_mode", "schema", "response_format"),
    [
        (
            "json_schema",
            SCHEMA,
            {
                "type": "json_schema",
                "json_schema": {"name": "step", "strict": True, "schema": SCHEMA},
            },
        ),
        ("json_object", SCHEMA, {"type": "json_object"}),
        ("json_schema", None, None),
        ("json_object", None, None),
    ],
)
async def test_strict_json_mode_keeps_response_format(
    api: respx.Router,
    schema_mode: Any,
    schema: dict[str, object] | None,
    response_format: dict[str, object] | None,
) -> None:
    route = api.post("/v2/chat/completions").respond(
        json={"choices": [{"message": {"content": "reply"}}]}
    )
    adapter = SarvamHttp(KEY, schema_mode=schema_mode, planner_mode="strict_json")

    await adapter.chat(MESSAGES, schema)
    await adapter.aclose()

    expected: dict[str, object] = {
        "model": "sarvam-105b",
        "temperature": 0.5,
        "reasoning_effort": "low",
        "max_tokens": 4096,
        "messages": MESSAGES,
    }
    if response_format is not None:
        expected["response_format"] = response_format
    assert sent_json(route) == expected


@pytest.mark.parametrize("schema_mode", ["json_schema", "json_object"])
@pytest.mark.parametrize("model", [None, "sarvam-105b"])
async def test_reasoning_mode_sends_no_response_format(
    api: respx.Router, schema_mode: Any, model: str | None
) -> None:
    # Measured 29 Dec: any response_format makes sarvam-105b skip its reasoning entirely.
    route = api.post("/v2/chat/completions").respond(
        json={"choices": [{"message": {"content": "reply"}}]}
    )
    adapter = SarvamHttp(KEY, schema_mode=schema_mode)

    await adapter.chat(MESSAGES, SCHEMA, model=model)
    await adapter.aclose()

    body = sent_json(route)
    assert "response_format" not in body
    assert body == {
        "model": "sarvam-105b",
        "temperature": 0.5,
        "reasoning_effort": "low",
        "max_tokens": 4096,
        "messages": MESSAGES,
    }


async def chat_body(
    api: respx.Router,
    schema: dict[str, object] | None = None,
    model: str | None = None,
    **settings: Any,
) -> Any:
    route = api.post("/v2/chat/completions").respond(
        json={"choices": [{"message": {"content": "reply"}}]}
    )
    adapter = SarvamHttp(KEY, **settings)
    await adapter.chat(MESSAGES, schema, model=model)
    await adapter.aclose()
    return sent_json(route)


@pytest.mark.parametrize("planner_mode", ["reasoning", "strict_json"])
@pytest.mark.parametrize("reasoning_effort", ["low", "high", "off"])
async def test_talker_model_sends_null_reasoning(
    api: respx.Router, planner_mode: str, reasoning_effort: str
) -> None:
    body = await chat_body(
        api,
        model="sarvam-105b-conversations",
        planner_mode=planner_mode,
        reasoning_effort=reasoning_effort,
    )

    assert body["model"] == "sarvam-105b-conversations"
    assert "reasoning_effort" in body
    assert body["reasoning_effort"] is None
    assert "response_format" not in body


async def test_a_configured_talker_model_is_the_one_without_reasoning(api: respx.Router) -> None:
    talker = await chat_body(api, model="talker-x", talker_model="talker-x")
    other = await chat_body(api, model="sarvam-105b-conversations", talker_model="talker-x")

    assert (talker["model"], talker["reasoning_effort"]) == ("talker-x", None)
    assert (other["model"], other["reasoning_effort"]) == ("sarvam-105b-conversations", "low")


async def test_a_thinker_call_reasons_even_if_the_talker_is_set_to_the_thinker(
    api: respx.Router,
) -> None:
    body = await chat_body(api, schema=SCHEMA, talker_model="sarvam-105b")

    assert body["model"] == "sarvam-105b"
    assert body["reasoning_effort"] == "low"
    assert "response_format" not in body


async def test_the_talker_keeps_strict_json_in_reasoning_mode(api: respx.Router) -> None:
    # The talker does not reason, so a schema it is given still constrains its reply.
    body = await chat_body(api, schema=SCHEMA, model="sarvam-105b-conversations")

    assert body["reasoning_effort"] is None
    assert body["response_format"] == {
        "type": "json_schema",
        "json_schema": {"name": "step", "strict": True, "schema": SCHEMA},
    }


async def test_chat_body_carries_decoding_settings(api: respx.Router) -> None:
    body = await chat_body(api)

    assert body["temperature"] == 0.5
    assert body["reasoning_effort"] == "low"
    assert body["max_tokens"] == 4096


async def test_chat_body_carries_non_default_decoding_settings(api: respx.Router) -> None:
    body = await chat_body(api, temperature=0.2, reasoning_effort="high", max_tokens=2048)

    assert body["temperature"] == 0.2
    assert body["reasoning_effort"] == "high"
    assert body["max_tokens"] == 2048


async def test_reasoning_off_sends_null(api: respx.Router) -> None:
    body = await chat_body(api, reasoning_effort="off")

    assert "reasoning_effort" in body
    assert body["reasoning_effort"] is None


async def test_identify_language_truncates_to_1000_characters(
    sarvam: SarvamHttp, api: respx.Router
) -> None:
    route = api.post("/text-lid").respond(json={"language_code": "en-IN"})

    await sarvam.identify_language("a" * 1500)

    assert sent_json(route) == {"input": "a" * 1000}


async def test_translate_sends_the_request(sarvam: SarvamHttp, api: respx.Router) -> None:
    route = api.post("/translate").respond(json={"translated_text": "x"})

    await sarvam.translate("Tap Pay", Language.OD)

    assert sent_json(route) == {
        "input": "Tap Pay",
        "source_language_code": "auto",
        "target_language_code": "od-IN",
        "model": "mayura:v1",
        "mode": "modern-colloquial",
    }


async def test_translate_sends_the_source_and_the_other_model(
    sarvam: SarvamHttp, api: respx.Router
) -> None:
    route = api.post("/translate").respond(json={"translated_text": "x"})

    await sarvam.translate("Well done.", Language.TA, source="en-IN", model="sarvam-translate:v1")

    assert sent_json(route) == {  # no "mode": sarvam-translate:v1 has no colloquial one
        "input": "Well done.",
        "source_language_code": "en-IN",
        "target_language_code": "ta-IN",
        "model": "sarvam-translate:v1",
    }


async def test_a_429_after_the_retry_raises_rate_limited(
    sarvam: SarvamHttp, api: respx.Router
) -> None:
    route = api.post("/translate").respond(429)

    with pytest.raises(SarvamRateLimited) as caught:
        await sarvam.translate("Well done.", Language.TA)

    assert route.call_count == 2
    assert str(caught.value) == "translate: HTTP 429"


@pytest.mark.parametrize("preprocessing", [True, False])
@pytest.mark.parametrize(
    ("settings", "language", "speaker", "pace"),
    [
        ({}, Language.KN, "chaitra_kn_narration", 0.85),
        ({}, Language.ML, "sreejith_ml_customer", 0.77),
        (
            {"speakers": {Language.KN: "spoorthi_kn_customer"}},
            Language.KN,
            "spoorthi_kn_customer",
            0.71,
        ),
        ({"speaker": "test-speaker"}, Language.ML, "test-speaker", 0.85),
    ],
    ids=["default", "slower-pace", "one-language", "every-language"],
)
async def test_speak_sends_the_voice_of_the_language(
    api: respx.Router,
    settings: dict[str, Any],
    language: Language,
    speaker: str,
    pace: float,
    preprocessing: bool,
) -> None:
    route = api.post("/text-to-speech").respond(json={"audios": ["SUQz"]})
    adapter = SarvamHttp(KEY, preprocessing=preprocessing, **settings)

    assert await adapter.speak("Tap Pay", language) == b"ID3"
    await adapter.aclose()

    assert sent_json(route) == {
        "text": "Tap Pay",
        "language_code": language.value,
        "model": "bulbul:v4-flash",
        "speaker": speaker,
        "pace": pace,
        "enable_preprocessing": preprocessing,
        "output_audio_codec": "mp3",
    }


async def test_speak_preprocesses_by_default(sarvam: SarvamHttp, api: respx.Router) -> None:
    route = api.post("/text-to-speech").respond(json={"audios": ["SUQz"]})

    await sarvam.speak("Tap Pay", Language.EN)

    assert sent_json(route)["enable_preprocessing"] is True


async def test_custom_base_url_and_injected_client() -> None:
    with respx.mock(base_url="https://sarvam.test") as router:
        route = router.post("/text-lid").respond(json={"language_code": "hi-IN"})
        async with httpx.AsyncClient() as client:
            adapter = SarvamHttp(KEY, base_url="https://sarvam.test/", client=client)
            assert await adapter.identify_language("x") == "hi-IN"
            await adapter.aclose()
            assert not client.is_closed
        assert route.calls.last.request.headers["api-subscription-key"] == KEY


async def test_aclose_closes_its_own_client() -> None:
    adapter = SarvamHttp(KEY)
    await adapter.aclose()

    with pytest.raises(SarvamError):
        await adapter.identify_language("x")


@pytest.mark.parametrize("status", [429, 500, 503])
@pytest.mark.parametrize("operation", OPERATIONS, ids=OPERATION_IDS)
async def test_retries_once_then_succeeds(
    sarvam: SarvamHttp,
    api: respx.Router,
    operation: tuple[str, str, float, Call, dict[str, Any]],
    status: int,
) -> None:
    _, path, _, call, body = operation
    route = api.post(path).mock(
        side_effect=[httpx.Response(status), httpx.Response(200, json=body)]
    )

    await call(sarvam)

    assert route.call_count == 2
    assert route.calls[0].request.read() != b""


@pytest.mark.parametrize(("status", "attempts"), [(500, 2), (429, 2), (400, 1), (403, 1), (302, 1)])
@pytest.mark.parametrize("operation", OPERATIONS, ids=OPERATION_IDS)
async def test_error_status(
    sarvam: SarvamHttp,
    api: respx.Router,
    operation: tuple[str, str, float, Call, dict[str, Any]],
    status: int,
    attempts: int,
) -> None:
    name, path, _, call, _ = operation
    route = api.post(path).respond(status, text=SECRET_BODY)

    with pytest.raises(SarvamError) as caught:
        await call(sarvam)

    assert route.call_count == attempts
    assert name in str(caught.value)
    assert str(status) in str(caught.value)
    assert_safe(caught.value)


@pytest.mark.parametrize(
    "failure",
    [
        httpx.ReadTimeout(SECRET_BODY),
        httpx.ConnectError(SECRET_BODY),
        httpx.LocalProtocolError(f"Illegal header value {KEY}"),
        RuntimeError(KEY),
    ],
    ids=["timeout", "connect", "protocol", "unexpected"],
)
@pytest.mark.parametrize("operation", OPERATIONS, ids=OPERATION_IDS)
async def test_transport_failure_is_not_retried(
    sarvam: SarvamHttp,
    api: respx.Router,
    operation: tuple[str, str, float, Call, dict[str, Any]],
    failure: Exception,
) -> None:
    name, path, _, call, _ = operation
    route = api.post(path).mock(side_effect=failure)

    with pytest.raises(SarvamError) as caught:
        await call(sarvam)

    assert route.call_count == 1
    assert name in str(caught.value)
    assert_safe(caught.value)


@pytest.mark.parametrize(
    "failure",
    [httpx.ReadTimeout(SECRET_BODY), httpx.ConnectTimeout(SECRET_BODY), httpx.PoolTimeout("x")],
    ids=["read", "connect", "pool"],
)
@pytest.mark.parametrize("operation", OPERATIONS, ids=OPERATION_IDS)
async def test_a_timeout_raises_sarvam_timeout(
    sarvam: SarvamHttp,
    api: respx.Router,
    operation: tuple[str, str, float, Call, dict[str, Any]],
    failure: Exception,
) -> None:
    name, path, _, call, _ = operation
    api.post(path).mock(side_effect=failure)

    with pytest.raises(SarvamTimeout) as caught:
        await call(sarvam)

    assert isinstance(caught.value, SarvamError)
    assert str(caught.value) == f"{name}: timed out"
    assert_safe(caught.value)


@pytest.mark.parametrize("status", [500, 400])
async def test_other_failures_are_not_timeouts(
    sarvam: SarvamHttp, api: respx.Router, status: int
) -> None:
    api.post("/v2/chat/completions").respond(status)
    api.post("/text-lid").mock(side_effect=httpx.ConnectError("x"))

    for call in (sarvam.chat(MESSAGES, None), sarvam.identify_language("x")):
        with pytest.raises(SarvamError) as caught:
            await call
        assert not isinstance(caught.value, SarvamTimeout)


BAD_BODIES: list[tuple[int, str]] = [
    # (index into OPERATIONS, response body)
    *[(index, body) for index in range(5) for body in (SECRET_BODY, "[]", "{}", "null", "")],
    (0, '{"transcript": ""}'),
    (0, '{"transcript": "  "}'),
    (0, '{"transcript": 3}'),
    (1, '{"choices": []}'),
    (1, '{"choices": {}}'),
    (1, '{"choices": [null]}'),
    (1, '{"choices": [{}]}'),
    (1, '{"choices": [{"message": {"content": null}}]}'),
    (1, '{"choices": [{"message": {"content": ""}}]}'),
    (2, '{"language_code": null}'),
    (3, '{"translated_text": ""}'),
    (4, '{"audios": []}'),
    (4, '{"audios": [""]}'),
    (4, '{"audios": "SUQz"}'),
    (4, f'{{"audios": ["{SECRET_BODY}!"]}}'),
    (4, '{"audios": ["abc"]}'),
    (4, '{"audios": ["ಕನ್ನಡ"]}'),
]


@pytest.mark.parametrize(("index", "body"), BAD_BODIES)
async def test_unusable_response(
    sarvam: SarvamHttp, api: respx.Router, index: int, body: str
) -> None:
    name, path, _, call, _ = OPERATIONS[index]
    route = api.post(path).respond(200, content=body.encode())

    with pytest.raises(SarvamError) as caught:
        await call(sarvam)

    assert route.call_count == 1
    assert name in str(caught.value)
    assert_safe(caught.value)


def usage_lines(caplog: pytest.LogCaptureFixture) -> list[str]:
    messages = [r.getMessage() for r in caplog.records]
    return [message for message in messages if message.startswith("sarvam_usage ")]


async def test_chat_logs_usage_without_content(
    sarvam: SarvamHttp, api: respx.Router, caplog: pytest.LogCaptureFixture
) -> None:
    caplog.set_level(logging.DEBUG)
    api.post("/v2/chat/completions").respond(
        json={
            "choices": [{"message": {"content": "ZZSENTINEL"}, "finish_reason": "stop"}],
            "usage": {
                "prompt_tokens": 812,
                "completion_tokens": 95,
                "completion_tokens_details": {"reasoning_tokens": 60},
                "prompt_tokens_details": {"cached_tokens": 512},
            },
        }
    )

    await sarvam.chat(MESSAGES, None)

    assert usage_lines(caplog) == [
        "sarvam_usage name=chat finish_reason=stop prompt_tokens=812 completion_tokens=95 "
        "reasoning_tokens=60 cached_tokens=512"
    ]
    assert "ZZSENTINEL" not in caplog.text


async def test_chat_logs_length_truncation_before_raising(
    sarvam: SarvamHttp, api: respx.Router, caplog: pytest.LogCaptureFixture
) -> None:
    caplog.set_level(logging.DEBUG)
    api.post("/v2/chat/completions").respond(
        json={
            "choices": [{"message": {"content": ""}, "finish_reason": "length"}],
            "usage": {"prompt_tokens": 812, "completion_tokens": 1024},
        }
    )

    with pytest.raises(SarvamCutOff):
        await sarvam.chat(MESSAGES, None)

    assert usage_lines(caplog) == [
        "sarvam_usage name=chat finish_reason=length prompt_tokens=812 completion_tokens=1024 "
        "reasoning_tokens=none cached_tokens=none"
    ]


async def test_a_reply_cut_at_the_token_limit_is_a_failed_call(
    sarvam: SarvamHttp, api: respx.Router
) -> None:
    # Live, 29 Dec: a reasoning call stopped at max_tokens. Whatever it wrote is cut short,
    # so it is never read as a reply; a parallel call may still win (PAR).
    api.post("/v2/chat/completions").respond(
        json={"choices": [{"message": {"content": '{"status": "next'}, "finish_reason": "length"}]}
    )

    with pytest.raises(SarvamCutOff, match="chat: cut off at the token limit"):
        await sarvam.chat(MESSAGES, None)
    assert issubclass(SarvamCutOff, SarvamError)


async def test_chat_usage_never_logs_server_text(
    sarvam: SarvamHttp, api: respx.Router, caplog: pytest.LogCaptureFixture
) -> None:
    caplog.set_level(logging.DEBUG)
    api.post("/v2/chat/completions").respond(
        json={
            "choices": [{"message": {"content": "reply"}, "finish_reason": "ZZSENTINEL text"}],
            "usage": {
                "prompt_tokens": "12",
                "completion_tokens": True,  # a bool is not a count
                "prompt_tokens_details": None,
            },
        }
    )

    await sarvam.chat(MESSAGES, None)

    assert usage_lines(caplog) == [
        "sarvam_usage name=chat finish_reason=other prompt_tokens=none completion_tokens=none "
        "reasoning_tokens=none cached_tokens=none"
    ]
    assert "ZZSENTINEL" not in caplog.text


# --- the per-request key (KEY_MODE=user) -----------------------------------------------

USER_KEY = "user-key-not-real-5d2e"


def with_request_key(key: str, verdict: KeyVerdict | None = None) -> Callable[[Call], Any]:
    """Run `call(adapter)` with `key` (and `verdict`) set for it only, as api/keys.py does."""

    def wrap(call: Call) -> Any:
        async def run(adapter: SarvamHttp) -> object:
            key_token = request_key.set(key)
            verdict_token = key_verdict.set(verdict)
            try:
                return await call(adapter)
            finally:
                key_verdict.reset(verdict_token)
                request_key.reset(key_token)

        return run

    return wrap


async def test_a_request_key_wins_over_the_constructor_key(
    sarvam: SarvamHttp, api: respx.Router
) -> None:
    route = api.post("/text-lid").respond(json={"language_code": "en-IN"})

    await with_request_key(USER_KEY)(lambda s: s.identify_language("x"))(sarvam)
    await sarvam.identify_language("x")

    sent = [call.request.headers["api-subscription-key"] for call in route.calls]
    assert sent == [USER_KEY, KEY]
    assert request_key.get() is None


async def test_without_any_key_nothing_is_sent(api: respx.Router) -> None:
    route = api.post("/text-lid").respond(json={"language_code": "en-IN"})
    adapter = SarvamHttp(None)
    try:
        with pytest.raises(SarvamError) as caught:
            await adapter.identify_language("x")
        assert str(caught.value) == "identify_language: no key"
        assert route.call_count == 0

        result = await with_request_key(USER_KEY)(lambda s: s.identify_language("x"))(adapter)
    finally:
        await adapter.aclose()

    assert result == "en-IN"
    assert route.calls.last.request.headers["api-subscription-key"] == USER_KEY


@pytest.mark.parametrize(
    ("status", "reason"), [(401, "key_invalid"), (403, "key_invalid"), (402, "no_credits")]
)
@pytest.mark.parametrize("operation", OPERATIONS, ids=OPERATION_IDS)
async def test_a_refused_key_raises_key_rejected_and_records_the_verdict(
    sarvam: SarvamHttp,
    api: respx.Router,
    operation: tuple[str, str, float, Call, dict[str, Any]],
    status: int,
    reason: str,
) -> None:
    name, path, _, call, _ = operation
    # Sarvam's error text may quote the key; it is never read.
    route = api.post(path).respond(status, text=f"{SECRET_BODY} {USER_KEY}")
    verdict = KeyVerdict()

    with pytest.raises(SarvamKeyRejected) as caught:
        await with_request_key(USER_KEY, verdict)(call)(sarvam)

    assert route.call_count == 1
    assert caught.value.reason == reason
    assert verdict.status == reason
    assert str(caught.value) == f"{name}: HTTP {status}"
    assert_safe(caught.value)
    assert USER_KEY not in "".join(traceback.format_exception(caught.value))
    assert USER_KEY not in repr(verdict)


async def test_a_verdict_keeps_the_first_refusal(sarvam: SarvamHttp, api: respx.Router) -> None:
    api.post("/text-lid").mock(side_effect=[httpx.Response(402), httpx.Response(401)])
    verdict = KeyVerdict()

    for _ in range(2):
        with pytest.raises(SarvamKeyRejected):
            await with_request_key(USER_KEY, verdict)(lambda s: s.identify_language("x"))(sarvam)

    assert verdict.status == "no_credits"


async def test_concurrent_calls_each_send_their_own_request_key(
    sarvam: SarvamHttp, api: respx.Router
) -> None:
    seen: list[str] = []
    both_in = asyncio.Event()

    async def answer(request: httpx.Request) -> httpx.Response:
        key = request.headers["api-subscription-key"]
        seen.append(key)
        if len(seen) == 2:
            both_in.set()
        await asyncio.wait_for(both_in.wait(), 5)  # both calls are in flight at once
        return httpx.Response(200, json={"language_code": f"for {key}"})

    api.post("/text-lid").mock(side_effect=answer)
    keys = ["person-a-key-not-real", "person-b-key-not-real"]

    results = await asyncio.gather(
        *(with_request_key(key)(lambda s: s.identify_language("x"))(sarvam) for key in keys)
    )

    assert results == [f"for {key}" for key in keys]
    assert sorted(seen) == keys
    assert request_key.get() is None


def test_the_chat_timeout_is_above_the_planner_call_cap() -> None:
    # Review ANS-PAR, m-5: the service's own per-call asyncio.timeout governs a planner call,
    # so an 8192-token reply (about 30 s) is judged, not cut by the HTTP client first.
    from nativeguide.sarvam import http
    from nativeguide.services.steps import PLANNER_CALL_TIMEOUT_S

    assert http._CHAT_TIMEOUT > PLANNER_CALL_TIMEOUT_S
