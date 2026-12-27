"""The FastAPI app and its composition root.

Run with `uvicorn nativeguide.api.app:get_app --factory`. Error bodies never contain screen
text, transcripts or configuration values.
"""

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
    ExplainRequest,
    ExplainResponse,
    Health,
    SessionCreate,
    SessionCreated,
)
from nativeguide.config import Settings, load_settings
from nativeguide.domain.models import Language, StepRequest, StepResponse
from nativeguide.domain.phrases import PhraseKey
from nativeguide.domain.policy import load_denylist
from nativeguide.sarvam.fake import FakeSarvam
from nativeguide.sarvam.http import SarvamHttp
from nativeguide.sarvam.port import SarvamError, SarvamPort
from nativeguide.services.language import localised_phrase
from nativeguide.services.sessions import SessionStore
from nativeguide.services.speech import SpeechService
from nativeguide.services.steps import SessionNotFound, StepService
from nativeguide.services.timing import TimedPort

_log = logging.getLogger(__name__)

MAX_AUDIO_BYTES = 960_044
"""30 s of 16 kHz mono 16-bit PCM plus the 44-byte WAV header."""

PREWARM_LANGUAGES = (Language.KN, Language.HI, Language.EN)

CANNED_DEMO_REPLY = json.dumps(
    {
        "status": "task_done",
        "element_id": "",
        "action": "none",
        "instruction": "All done.",
        "done_when": {"kind": "screen_changed", "value": ""},
    }
)
"""The planner reply in fake mode, so a demo without a key still completes a step."""


class AudioTooLarge(Exception):
    """The uploaded audio is over MAX_AUDIO_BYTES."""


def get_app() -> FastAPI:
    """Factory for uvicorn: settings from the environment and backend/.env."""
    return create_app(load_settings())


def create_app(settings: Settings, port: SarvamPort | None = None) -> FastAPI:
    """Build the app. `port` replaces the Sarvam port that the settings would choose.

    Live mode (real Sarvam, phrase prewarm) needs a key and no injected port, or an injected
    port with a true `live` attribute.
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
            schema_mode=settings.planner_schema_mode,
        )
        raw = http
        live = True
    else:
        raw = FakeSarvam(chat_replies=[], default_chat_reply=CANNED_DEMO_REPLY)
        live = False

    # StepService times its own calls on the raw port; speech times only real TTS calls.
    timed = TimedPort(raw)
    sessions = SessionStore()
    speech = SpeechService(timed, speaker=settings.tts_speaker)
    steps = StepService(raw, sessions, speech, load_denylist())

    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        if live:
            await _prewarm(speech, timed)
        try:
            yield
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
        return SessionCreated(session_id=sessions.create(body.language, body.goal_text).id)

    @app.post("/v1/step", dependencies=auth)
    async def step(
        request_json: Annotated[str, Form(alias="request")],
        audio: Annotated[UploadFile | None, File()] = None,
    ) -> StepResponse:
        try:
            req = StepRequest.model_validate_json(request_json)
        except ValidationError as error:
            raise _form_field_error("request", error) from None
        audio_wav = None
        if audio is not None:
            # Read one byte past the limit instead of trusting the declared size.
            audio_wav = await audio.read(MAX_AUDIO_BYTES + 1)
            if len(audio_wav) > MAX_AUDIO_BYTES:
                raise AudioTooLarge
        return await steps.handle(req, audio_wav or None)

    @app.post("/v1/explain", dependencies=auth)
    async def explain(body: ExplainRequest) -> ExplainResponse:
        text, audio = await steps.explain(body.session_id, body.language, body.screen)
        return ExplainResponse(text=text, audio_mp3_b64=_b64(audio))

    return app


async def _prewarm(speech: SpeechService, port: SarvamPort) -> None:
    """Synthesise every fixed phrase in the tested languages so the speech cache holds them."""
    for language in PREWARM_LANGUAGES:
        for key in PhraseKey:
            text = await localised_phrase(key, language, port)
            try:
                await speech.speak(text, language)
            except SarvamError:
                _log.warning("prewarm_failed language=%s phrase=%s", language.value, key.value)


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

    async def validation(request: Request, exc: Exception) -> JSONResponse:
        # Only loc, msg and type: Pydantic's input, ctx and url could echo screen text.
        errors = exc.errors() if isinstance(exc, RequestValidationError) else []
        detail = [{"loc": list(e["loc"]), "msg": e["msg"], "type": e["type"]} for e in errors]
        return JSONResponse({"error": "validation", "detail": detail}, status_code=422)

    app.add_exception_handler(Unauthorized, unauthorized)
    app.add_exception_handler(SessionNotFound, session_not_found)
    app.add_exception_handler(AudioTooLarge, audio_too_large)
    app.add_exception_handler(RequestValidationError, validation)


def _configure_logging(level: str) -> None:
    """Emit this package's records (such as sarvam_call timings) at `level`; others at WARNING."""
    logging.basicConfig(
        level=logging.WARNING, format="%(asctime)s %(levelname)s %(name)s %(message)s"
    )
    logging.getLogger("nativeguide").setLevel(level.upper())


def _b64(audio: bytes | None) -> str | None:
    return None if audio is None else base64.b64encode(audio).decode("ascii")
