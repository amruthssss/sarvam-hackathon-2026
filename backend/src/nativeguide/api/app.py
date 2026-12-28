"""The FastAPI app and its composition root.

Run with `uvicorn nativeguide.api.app:get_app --factory`. Error bodies never contain screen
text, transcripts, transcription ids or configuration values.

A spoken turn takes two requests (contract v0.2): POST /v1/transcribe only transcribes, and
POST /v1/step plans only from a goal the user confirmed. /v1/step accepts no audio.
"""

import asyncio
import base64
import json
import logging
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from typing import Annotated

from fastapi import Depends, FastAPI, File, Form, Request, UploadFile
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import ValidationError

from nativeguide.api.auth import Unauthorized, demo_token_auth
from nativeguide.api.schemas import (
    CancelResult,
    CancelTranscription,
    ExplainRequest,
    ExplainResponse,
    Health,
    SessionCreate,
    SessionCreated,
)
from nativeguide.config import Settings, load_settings
from nativeguide.domain.models import (
    Language,
    StepRequest,
    StepResponse,
    TranscribeRequest,
    TranscribeResponse,
)
from nativeguide.domain.phrases import PhraseKey
from nativeguide.domain.policy import load_denylist
from nativeguide.sarvam.fake import FakeSarvam
from nativeguide.sarvam.http import SarvamHttp
from nativeguide.sarvam.port import SarvamPort
from nativeguide.services.language import localised_phrase
from nativeguide.services.sessions import SessionNotFound, SessionStore
from nativeguide.services.speech import Speaker, SpeechService
from nativeguide.services.steps import StepService
from nativeguide.services.timing import TimedPort
from nativeguide.services.transcriptions import (
    Transcriber,
    TranscriptionNotValid,
    TranscriptionService,
)

_log = logging.getLogger(__name__)

MAX_AUDIO_BYTES = 960_044
"""30 s of 16 kHz mono 16-bit PCM plus the 44-byte WAV header."""

PREWARM_LANGUAGES = (Language.KN, Language.HI, Language.EN)
PREWARM_CONCURRENCY = 3
PREWARM_TIMEOUT_S = 60.0

CANNED_DEMO_REPLY = json.dumps(
    {
        "status": "task_done",
        "element_id": "",
        "action": "none",
        "instruction": "All done.",
        "done_when": {"kind": "screen_changed", "value": ""},
    }
)
"""The planner reply in fake mode once a session has had its demo step."""

CANNED_DEMO_GOAL = "Show me how this works"
"""What fake mode hears in every recording; the user still confirms it before any planning."""

CANNED_DEMO_STEP = json.dumps(
    {
        "status": "next_step",
        "element_id": "e1",
        "action": "tap",
        "instruction": "Tap the highlighted item.",
        "done_when": {"kind": "screen_changed", "value": ""},
    }
)

CANNED_DEMO_NO_TARGET = json.dumps(
    {
        "status": "need_user",
        "element_id": "",
        "action": "none",
        "instruction": "This demo needs a screen with a button to point at.",
        "done_when": {"kind": "screen_changed", "value": ""},
    }
)

CANNED_DEMO_EXPLANATION = (
    "This is a demo without Sarvam, so I cannot describe this screen yet. "
    "Everything else works as it will with Sarvam."
)
"""The explanation in fake mode: plain text, like a real one."""


class AudioTooLarge(Exception):
    """The uploaded audio is over MAX_AUDIO_BYTES."""


def demo_plan(req: StepRequest, history: list[str]) -> str:
    """The planner reply in fake mode: one highlighted step on e1 if it is a labelled,
    clickable element, else a request for a better screen; task_done once history exists.

    It reads the snapshot because the planner prompt does not say what is clickable.
    """
    if history:
        return CANNED_DEMO_REPLY
    target = req.screen.element("e1")
    if target is not None and target.clickable and target.label.strip():
        return CANNED_DEMO_STEP
    return CANNED_DEMO_NO_TARGET


class DemoSarvam(FakeSarvam):
    """The port in fake mode: it hears the demo goal and explains with a canned sentence.
    Steps are planned by demo_plan.
    """

    def __init__(self) -> None:
        super().__init__(chat_replies=[], default_chat_reply=CANNED_DEMO_REPLY)

    async def transcribe(self, audio_wav: bytes, language: Language, keyterms: list[str]) -> str:
        await super().transcribe(audio_wav, language, keyterms)  # records the call
        return CANNED_DEMO_GOAL

    async def chat(
        self, messages: list[dict[str, str]], json_schema: dict[str, object] | None
    ) -> str:
        if json_schema is None:
            self.calls.append(("chat", "no_schema"))
            return CANNED_DEMO_EXPLANATION
        return await super().chat(messages, json_schema)


class SilentSpeech:
    """Speech in fake mode: no audio, since fake bytes are not mp3 that a phone can play."""

    async def speak(self, text: str, language: Language) -> bytes | None:
        return None


def get_app() -> FastAPI:
    """Factory for uvicorn: settings from the environment and backend/.env."""
    return create_app(load_settings())


def create_app(settings: Settings, port: SarvamPort | None = None) -> FastAPI:
    """Build the app. `port` replaces the Sarvam port that the settings would choose.

    Live mode (real Sarvam, phrase prewarm) needs a key and no injected port, or an injected
    port with a true `live` attribute. Fake mode (no key, no injected port) sends no audio.
    The background prewarm task is `app.state.prewarm` (None when not live).
    """
    _configure_logging(settings.log_level)
    http: SarvamHttp | None = None
    raw: SarvamPort
    if port is not None:
        raw = port
        live = getattr(port, "live", False) is True
    elif settings.sarvam_api_key is not None:
        http = SarvamHttp(
            api_key=settings.sarvam_api_key.get_secret_value(),
            base_url=settings.sarvam_base_url,
            speaker=settings.tts_speaker,
            speakers=settings.tts_speakers,
            preprocessing=settings.tts_preprocessing,
            schema_mode=settings.planner_schema_mode,
            temperature=settings.planner_temperature,
            reasoning_effort=settings.planner_reasoning_effort,
            max_tokens=settings.planner_max_tokens,
        )
        raw = http
        live = True
    else:
        raw = DemoSarvam()
        live = False

    # StepService times its own calls on the raw port; speech times only real TTS calls.
    timed = TimedPort(raw)
    sessions = SessionStore()
    speech: Speaker
    if isinstance(raw, DemoSarvam):
        speech = SilentSpeech()
    else:
        speech = SpeechService(
            timed,
            speaker=settings.tts_speaker,
            speakers=settings.tts_speakers,
            preprocessing=settings.tts_preprocessing,
        )
    steps = StepService(
        raw,
        sessions,
        speech,
        load_denylist(),
        demo_planner=demo_plan if isinstance(raw, DemoSarvam) else None,
    )
    # Recognition goes through the timed port too, so every call is logged with its duration.
    transcriber: Transcriber = timed
    transcriptions = TranscriptionService(transcriber, sessions)

    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        # In the background, so the server answers at once; steps meanwhile synthesise as usual.
        prewarm = asyncio.create_task(_prewarm(speech, timed)) if live else None
        app.state.prewarm = prewarm
        try:
            yield
        finally:
            try:
                if prewarm is not None:
                    prewarm.cancel()
                    await asyncio.wait([prewarm])
            finally:
                if http is not None:
                    await http.aclose()

    # No interactive docs or schema routes: every route but /healthz needs the token.
    app = FastAPI(
        title="NativeGuide", lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None
    )
    _add_error_handlers(app)
    auth = [Depends(demo_token_auth(settings.demo_token))]

    @app.get("/healthz")
    async def healthz() -> Health:
        return Health(sarvam="live" if live else "fake")

    @app.post("/v1/sessions", dependencies=auth)
    async def create_session(body: SessionCreate) -> SessionCreated:
        sessions.purge_expired()
        return SessionCreated(session_id=sessions.create(body.language).id)

    @app.post("/v1/transcribe", dependencies=auth)
    async def transcribe(
        request_json: Annotated[str, Form(alias="request")],
        audio: Annotated[UploadFile, File()],
    ) -> TranscribeResponse:
        try:
            req = TranscribeRequest.model_validate_json(request_json)
        except ValidationError as error:
            raise _form_field_error("request", error) from None
        # Read one byte past the limit instead of trusting the declared size.
        audio_wav = await audio.read(MAX_AUDIO_BYTES + 1)
        if len(audio_wav) > MAX_AUDIO_BYTES:
            raise AudioTooLarge
        return await transcriptions.transcribe(req, audio_wav)

    @app.post("/v1/transcribe/cancel", dependencies=auth)
    async def cancel_transcription(body: CancelTranscription) -> CancelResult:
        status = await transcriptions.cancel(body.session_id, body.transcription_id)
        return CancelResult(status=status)

    @app.post("/v1/step", dependencies=auth)
    async def step(
        request_json: Annotated[str, Form(alias="request")],
        audio: Annotated[UploadFile | None, File()] = None,
    ) -> StepResponse:
        if audio is not None:  # audio goes only to /v1/transcribe
            error = {"loc": ("body", "audio"), "msg": "Not accepted", "type": "extra_forbidden"}
            raise RequestValidationError([error])
        try:
            req = StepRequest.model_validate_json(request_json)
        except ValidationError as error:
            raise _form_field_error("request", error) from None
        # No session lookup here: handle finds a closed session too, so it can replay.
        return await steps.handle(req)

    @app.post("/v1/explain", dependencies=auth)
    async def explain(body: ExplainRequest) -> ExplainResponse:
        text, audio = await steps.explain(body.session_id, body.language, body.screen)
        return ExplainResponse(text=text, audio_mp3_b64=_b64(audio))

    return app


async def _prewarm(speech: Speaker, port: SarvamPort) -> None:
    """Synthesise every fixed phrase in the tested languages so the speech cache holds them.

    At most PREWARM_CONCURRENCY at once and PREWARM_TIMEOUT_S in all. Failures are logged by
    phrase key, never with content, and are not raised.
    """
    gate = asyncio.Semaphore(PREWARM_CONCURRENCY)

    async def warm(language: Language, key: PhraseKey) -> None:
        async with gate:
            try:
                text = await localised_phrase(key, language, port)
                await speech.speak(text, language)
            except Exception as error:  # SarvamError or anything unexpected: carry on
                _log.warning(
                    "prewarm_failed language=%s phrase=%s error=%s",
                    language.value,
                    key.value,
                    type(error).__name__,
                )

    try:
        async with asyncio.timeout(PREWARM_TIMEOUT_S), asyncio.TaskGroup() as group:
            for language in PREWARM_LANGUAGES:
                for key in PhraseKey:
                    group.create_task(warm(language, key))
    except TimeoutError:
        _log.warning("prewarm_timed_out")


def _form_field_error(field: str, error: ValidationError) -> RequestValidationError:
    errors = error.errors(include_url=False, include_context=False, include_input=False)
    return RequestValidationError(
        [{**e, "loc": ("body", field, *e["loc"])} for e in errors],
    )


def _add_error_handlers(app: FastAPI) -> None:
    async def unauthorized(request: Request, exc: Exception) -> JSONResponse:
        return JSONResponse({"error": "unauthorized"}, status_code=401)

    async def session_not_found(request: Request, exc: Exception) -> JSONResponse:
        return JSONResponse({"error": "session_not_found"}, status_code=404)

    async def audio_too_large(request: Request, exc: Exception) -> JSONResponse:
        return JSONResponse({"error": "audio_too_large"}, status_code=413)

    async def transcription_invalid(request: Request, exc: Exception) -> JSONResponse:
        # One fixed body for every reason; never the id or the text.
        return JSONResponse({"error": "transcription_invalid"}, status_code=409)

    async def validation(request: Request, exc: Exception) -> JSONResponse:
        # Only loc, msg and type: Pydantic's input, ctx and url could echo screen text.
        errors = exc.errors() if isinstance(exc, RequestValidationError) else []
        detail = [{"loc": list(e["loc"]), "msg": e["msg"], "type": e["type"]} for e in errors]
        return JSONResponse({"error": "validation", "detail": detail}, status_code=422)

    app.add_exception_handler(Unauthorized, unauthorized)
    app.add_exception_handler(SessionNotFound, session_not_found)
    app.add_exception_handler(AudioTooLarge, audio_too_large)
    app.add_exception_handler(TranscriptionNotValid, transcription_invalid)
    app.add_exception_handler(RequestValidationError, validation)


def _configure_logging(level: str) -> None:
    """Emit this package's records (such as sarvam_call timings) at `level`; others at WARNING."""
    logging.basicConfig(
        level=logging.WARNING, format="%(asctime)s %(levelname)s %(name)s %(message)s"
    )
    logging.getLogger("nativeguide").setLevel(level.upper())


def _b64(audio: bytes | None) -> str | None:
    return None if audio is None else base64.b64encode(audio).decode("ascii")
