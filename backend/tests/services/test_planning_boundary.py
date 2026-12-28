"""Architecture tests: nothing reaches the planner without a validated, claimed confirmation."""

import ast
import inspect
import sys
import typing
from pathlib import Path

import pytest

from conftest import HEARD, Rig, SpyPort
from nativeguide.domain.models import (
    Language,
    LastStep,
    StepResult,
    StepStatus,
    TranscribeRequest,
    TranscribeStatus,
)
from nativeguide.services import steps as steps_module
from nativeguide.services import transcriptions as transcriptions_module
from nativeguide.services.sessions import SessionStore
from nativeguide.services.steps import StepService
from nativeguide.services.transcriptions import (
    Transcriber,
    TranscriptionNotValid,
    TranscriptionService,
)

SRC = Path(steps_module.__file__).resolve().parents[1]
"""backend/src/nativeguide"""

ALLOWED_GUARDS = {"goal_reveals_secret", "may_reveal_secret"}
ALLOWED_MODULES = {"nativeguide.domain.models", "nativeguide.services.sessions"}


def parse(path: Path) -> ast.Module:
    return ast.parse(path.read_text(encoding="utf-8"), filename=str(path))


def parents(tree: ast.AST) -> dict[ast.AST, ast.AST]:
    return {child: node for node in ast.walk(tree) for child in ast.iter_child_nodes(node)}


def enclosing(node: ast.AST, up: dict[ast.AST, ast.AST]) -> list[str]:
    """Names of the classes and functions around `node`, outermost first."""
    names: list[str] = []
    while node in up:
        node = up[node]
        if isinstance(node, ast.ClassDef | ast.FunctionDef | ast.AsyncFunctionDef):
            names.insert(0, node.name)
    return names


def route_function(tree: ast.Module, path: str) -> ast.AsyncFunctionDef:
    """The endpoint function decorated with `@app.post(path, ...)`."""
    for node in ast.walk(tree):
        if isinstance(node, ast.AsyncFunctionDef):
            for decorator in node.decorator_list:
                if (
                    isinstance(decorator, ast.Call)
                    and isinstance(decorator.func, ast.Attribute)
                    and decorator.func.attr == "post"
                    and decorator.args
                    and isinstance(decorator.args[0], ast.Constant)
                    and decorator.args[0].value == path
                ):
                    return node
    raise AssertionError(f"no route for {path}")


def method_calls(node: ast.AST, name: str) -> list[ast.Call]:
    return [
        call
        for call in ast.walk(node)
        if isinstance(call, ast.Call)
        and isinstance(call.func, ast.Attribute)
        and call.func.attr == name
    ]


# --- the transcription stage cannot plan ----------------------------------------


def test_the_transcription_module_imports_nothing_that_plans() -> None:
    path = Path(transcriptions_module.__file__)
    tree = parse(path)

    for node in ast.walk(tree):
        if isinstance(node, ast.Import):
            for alias in node.names:
                top = alias.name.partition(".")[0]
                assert top in sys.stdlib_module_names, alias.name
        elif isinstance(node, ast.ImportFrom):
            module = node.module or ""
            if module == "nativeguide.domain.guards":
                assert {alias.name for alias in node.names} <= ALLOWED_GUARDS
            elif module.startswith("nativeguide"):
                assert module in ALLOWED_MODULES, module
            else:
                assert node.level == 0
                assert module.partition(".")[0] in sys.stdlib_module_names, module
    source = path.read_text(encoding="utf-8")
    for forbidden in (
        "nativeguide.services.steps",
        "nativeguide.domain.prompt",
        "nativeguide.services.language",
        "nativeguide.sarvam",
        "chat",
    ):
        assert forbidden not in source


async def test_the_transcription_service_needs_only_a_transcriber() -> None:
    methods = {
        name
        for name, value in vars(Transcriber).items()
        if not name.startswith("_") and callable(value)
    }
    assert methods == {"transcribe"}
    parameters = list(inspect.signature(TranscriptionService.__init__).parameters)
    assert parameters[1] == "transcriber"
    assert typing.get_type_hints(TranscriptionService.__init__)["transcriber"] is Transcriber

    class OnlyTranscribes:
        async def transcribe(
            self, audio_wav: bytes, language: Language, keyterms: list[str]
        ) -> str:
            return HEARD

    store = SessionStore()
    session = store.create(Language.EN)
    service = TranscriptionService(OnlyTranscribes(), store)
    response = await service.transcribe(
        TranscribeRequest(session_id=session.id, transcription_id="t1", language=Language.EN),
        b"RIFF",
    )
    assert response.status is TranscribeStatus.heard
    assert response.transcript == HEARD


# --- the step stage has one entry, and only a claim sets a goal -----------------


def test_the_step_service_has_no_audio_entry() -> None:
    assert list(inspect.signature(StepService.handle).parameters) == ["self", "req"]
    source = Path(steps_module.__file__).read_text(encoding="utf-8")
    assert ".transcribe(" not in source
    assert "_hear" not in source
    assert "audio_wav" not in source


def test_only_a_claim_sets_the_session_goal() -> None:
    setters = [["StepService", "_claim"]]
    clearers = [["SessionStore", "close"], ["Session", "drop_goal"]]  # may only assign None
    found: list[tuple[str, list[str], ast.expr | None]] = []
    for path in sorted(SRC.rglob("*.py")):
        tree = parse(path)
        up = parents(tree)
        for node in ast.walk(tree):
            targets: list[ast.expr] = []
            if isinstance(node, ast.Assign):
                targets = node.targets
            elif isinstance(node, ast.AugAssign | ast.AnnAssign):
                targets = [node.target]
            for target in targets:
                for part in ast.walk(target):
                    if isinstance(part, ast.Attribute) and part.attr == "goal":
                        value = node.value  # type: ignore[attr-defined]
                        found.append((path.name, enclosing(node, up), value))
            if (
                isinstance(node, ast.Call)
                and isinstance(node.func, ast.Name)
                and node.func.id == "setattr"
            ):
                assert not any(
                    isinstance(arg, ast.Constant) and arg.value == "goal" for arg in node.args
                ), path
    assert found, "the claim must set the goal somewhere"
    for name, where, value in found:
        if where in clearers:
            assert isinstance(value, ast.Constant) and value.value is None, (name, where)
        else:
            assert where in setters, (name, where)


def test_only_the_step_route_reaches_the_step_service() -> None:
    tree = parse(SRC / "api" / "app.py")
    up = parents(tree)
    step = route_function(tree, "/v1/step")

    handles = method_calls(tree, "handle")
    assert len(handles) == 1
    assert enclosing(handles[0], up)[-1] == step.name

    for path, method in (("/v1/transcribe", "transcribe"), ("/v1/transcribe/cancel", "cancel")):
        route = route_function(tree, path)
        names = {node.id for node in ast.walk(route) if isinstance(node, ast.Name)}
        assert "steps" not in names
        calls = method_calls(route, method)
        assert calls
        assert all(
            isinstance(call.func, ast.Attribute)
            and isinstance(call.func.value, ast.Name)
            and call.func.value.id == "transcriptions"
            for call in calls
        )


def test_only_the_step_service_can_see_a_closed_session() -> None:
    found: list[list[str]] = []
    for path in sorted(SRC.rglob("*.py")):
        tree = parse(path)
        up = parents(tree)
        found += [enclosing(call, up) for call in method_calls(tree, "get_for_replay")]
    assert found == [["StepService", "handle"]]

    tree = parse(SRC / "api" / "app.py")
    step = route_function(tree, "/v1/step")
    assert not method_calls(step, "get")
    assert not method_calls(step, "get_for_replay")


# --- no unconfirmed request reaches the planner ---------------------------------


async def _probe(rig: Rig, case: str) -> int:
    """Set up `case`, send the probe request and return the chat calls it made."""
    other = rig.new_session()
    if case == "no_goal":
        before = rig.port.count("chat")
        response = await rig.steps.handle(rig.step())
        assert response.status is StepStatus.need_user
        return rig.port.count("chat") - before
    if case == "no_goal_last_step_done":
        before = rig.port.count("chat")
        done = LastStep(id="s0", result=StepResult.done)
        response = await rig.steps.handle(rig.step(last_step=done))
        assert response.status is StepStatus.need_user
        return rig.port.count("chat") - before
    if case == "heard_without_confirmation":
        await rig.transcribe("t1")
        before = rig.port.count("chat")
        response = await rig.steps.handle(rig.step())
        assert response.status is StepStatus.need_user
        return rig.port.count("chat") - before

    await rig.transcribe("t1")
    confirmation = rig.confirmation("t1")
    session = rig.session
    step_id = "s1"
    if case == "unknown_id":
        confirmation = rig.confirmation("t-unknown")
    elif case == "another_session":
        session = other
    elif case == "expired":
        rig.clock.now += 91
    elif case == "cancelled":
        await rig.cancel("t1")
    elif case == "replaced":
        await rig.transcribe("t2")
    elif case == "unusable":
        await rig.transcribe("t3", text="   ")
        confirmation = rig.confirmation("t3", "anything")
    elif case == "mismatched_text":
        confirmation = rig.confirmation("t1", "make the text smaller")
    elif case == "claimed_under_another_step_id":
        await rig.confirm("t1", step_id="s1")
        step_id = "s2"
    else:  # pragma: no cover
        raise AssertionError(case)
    before = rig.port.count("chat")
    with pytest.raises(TranscriptionNotValid):
        await rig.steps.handle(rig.step(step_id, confirmation, session=session))
    return rig.port.count("chat") - before


@pytest.mark.parametrize(
    "case",
    [
        "no_goal",
        "no_goal_last_step_done",
        "heard_without_confirmation",
        "unknown_id",
        "another_session",
        "expired",
        "cancelled",
        "replaced",
        "unusable",
        "mismatched_text",
        "claimed_under_another_step_id",
    ],
)
async def test_no_request_without_a_validated_confirmation_reaches_the_planner(case: str) -> None:
    rig = Rig(SpyPort())

    assert await _probe(rig, case) == 0
