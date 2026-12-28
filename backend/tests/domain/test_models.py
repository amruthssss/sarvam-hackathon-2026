import json
from pathlib import Path

import pytest
from pydantic import ValidationError

from nativeguide.api.schemas import (
    CancelResult,
    CancelStatus,
    CancelTranscription,
    SessionCreate,
)
from nativeguide.domain.models import (
    ConfirmedGoal,
    Language,
    ScreenSnapshot,
    StepRequest,
    StepResponse,
    StepStatus,
    TranscribeRequest,
    TranscribeResponse,
    TranscribeStatus,
    UiElement,
)

EXAMPLES = Path(__file__).resolve().parents[3] / "shared" / "contract" / "examples"


def make_element(element_id: str = "e1", label: str = "Wi-Fi") -> UiElement:
    return UiElement(
        id=element_id, role="button", label=label, bounds=(0, 0, 10, 10), clickable=True
    )


def make_request_data(language: str = "kn-IN") -> dict[str, object]:
    return {
        "session_id": "s1",
        "step_id": "step-1",
        "language": language,
        "screen": {"package": "com.android.settings", "elements": []},
    }


def test_snapshot_rejects_more_than_60_elements() -> None:
    elements = [make_element(f"e{i}") for i in range(61)]

    with pytest.raises(ValidationError):
        ScreenSnapshot(package="p", elements=elements)

    assert len(ScreenSnapshot(package="p", elements=elements[:60]).elements) == 60


@pytest.mark.parametrize("bounds", [[10, 10, 5, 20], [10, 10, 20, 5], [10, 10, 10, 20]])
def test_bounds_must_be_ordered(bounds: list[int]) -> None:
    with pytest.raises(ValidationError):
        UiElement.model_validate(
            {"id": "e1", "role": "button", "label": "x", "bounds": bounds, "clickable": True}
        )
    with pytest.raises(ValidationError):
        ScreenSnapshot.model_validate(
            {"package": "p", "focused_password_bounds": bounds, "elements": []}
        )


def test_language_tested_flags() -> None:
    assert Language.KN.tested
    assert Language.HI.tested
    assert Language.EN.tested
    assert not Language.TA.tested


def test_unknown_language_rejected() -> None:
    with pytest.raises(ValidationError):
        StepRequest.model_validate(make_request_data(language="fr-FR"))


def test_snapshot_lookup() -> None:
    second = make_element("e2", "Bluetooth")
    snapshot = ScreenSnapshot(package="p", elements=[make_element("e1", "Wi-Fi"), second])

    assert snapshot.element("e2") == second
    assert snapshot.element("zz") is None
    assert snapshot.labels() == {"Wi-Fi", "Bluetooth"}


def test_omitted_nullable_fields_default_to_none() -> None:
    request = StepRequest.model_validate(make_request_data())

    assert request.last_step is None
    assert request.screen.title is None
    assert request.screen.focused_password_bounds is None
    assert request.screen.has_focused_password is False


def test_label_and_state_whitespace_is_normalised() -> None:
    element = UiElement(
        id="e1",
        role="button",
        label="  Wi-Fi\n  Connected\t",
        state=" not\r\n set ",
        bounds=(0, 0, 1, 1),
        clickable=True,
    )
    snapshot = ScreenSnapshot(package="p", elements=[element])
    assert element.label == "Wi-Fi Connected"
    assert element.state == "not set"
    assert snapshot.labels() == {"Wi-Fi Connected"}


def test_a_focused_password_needs_its_bounds() -> None:
    with pytest.raises(ValidationError):
        ScreenSnapshot(package="p", has_focused_password=True, elements=[])

    snapshot = ScreenSnapshot(
        package="p", has_focused_password=True, focused_password_bounds=(0, 0, 5, 5), elements=[]
    )
    assert snapshot.focused_password_bounds == (0, 0, 5, 5)


def test_labels_are_at_most_300_characters() -> None:
    assert make_element(label="x" * 300).label == "x" * 300
    with pytest.raises(ValidationError):
        make_element(label="x" * 301)


def test_labels_are_unicode_normalised_to_nfc() -> None:
    element = make_element(label="Cafe\u0301  menu")

    assert element.label == "Caf\u00e9 menu"


def test_delivery_is_spoken_exactly_when_there_is_audio() -> None:
    spoken = StepResponse(
        status=StepStatus.next_step, step_id="s1", instruction="Tap Display.", audio_mp3_b64="SUQz"
    )
    text_only = spoken.model_copy(update={"audio_mp3_b64": None})

    assert spoken.delivery == "spoken"
    assert text_only.delivery == "text_only"
    assert spoken.model_dump(mode="json")["delivery"] == "spoken"
    assert text_only.model_dump(mode="json")["delivery"] == "text_only"
    assert StepResponse(status=StepStatus.need_user, step_id="s1", instruction="x").delivery == (
        "text_only"
    )


def test_delivery_cannot_be_set_against_the_audio() -> None:
    data = {"status": "next_step", "step_id": "s1", "instruction": "x", "delivery": "spoken"}

    assert StepResponse.model_validate(data).delivery == "text_only"


# --- contract v0.2 --------------------------------------------------------------


def test_the_v02_shapes_validate() -> None:
    request = StepRequest.model_validate(
        {
            **make_request_data(),
            "confirmed_goal": {"transcription_id": "t1", "text": "Make the text bigger"},
        }
    )
    assert request.confirmed_goal == ConfirmedGoal(
        transcription_id="t1", text="Make the text bigger"
    )
    assert StepRequest.model_validate(make_request_data()).confirmed_goal is None

    transcribe = TranscribeRequest(session_id="s1", transcription_id="t1", language=Language.KN)
    assert transcribe.language is Language.KN
    heard = TranscribeResponse(
        status=TranscribeStatus.heard, transcription_id="t1", transcript="Make the text bigger"
    )
    assert heard.model_dump(mode="json") == {
        "status": "heard",
        "transcription_id": "t1",
        "transcript": "Make the text bigger",
    }
    assert TranscribeResponse(status="withheld", transcription_id="t1").transcript is None
    assert {status.value for status in TranscribeStatus} == {
        "heard",
        "not_heard",
        "withheld",
        "failed",
    }
    assert CancelTranscription(session_id="s1", transcription_id="t1").transcription_id == "t1"
    assert CancelResult(status=CancelStatus.already_confirmed).model_dump(mode="json") == {
        "status": "already_confirmed"
    }
    assert {status.value for status in CancelStatus} == {
        "cancelled",
        "already_confirmed",
        "already_closed",
    }
    assert SessionCreate(language=Language.EN).language is Language.EN


@pytest.mark.parametrize("step_id", ["", "x" * 65])
def test_a_step_id_must_have_1_to_64_characters(step_id: str) -> None:
    with pytest.raises(ValidationError):
        StepRequest.model_validate({**make_request_data(), "step_id": step_id})
    assert StepRequest.model_validate({**make_request_data(), "step_id": "x" * 64})


@pytest.mark.parametrize(
    "goal",
    [
        {"text": "Make the text bigger"},
        {"transcription_id": "", "text": "Make the text bigger"},
        {"transcription_id": "x" * 65, "text": "Make the text bigger"},
        {"transcription_id": "t1", "text": ""},
        {"transcription_id": "t1"},
    ],
    ids=["missing_id", "empty_id", "long_id", "empty_text", "missing_text"],
)
def test_an_incomplete_confirmed_goal_is_rejected(goal: dict[str, str]) -> None:
    with pytest.raises(ValidationError):
        StepRequest.model_validate({**make_request_data(), "confirmed_goal": goal})


def test_confirmed_goal_text_over_2000_characters_is_rejected() -> None:
    assert len(ConfirmedGoal(transcription_id="t1", text="x" * 2000).text) == 2000
    with pytest.raises(ValidationError):
        ConfirmedGoal(transcription_id="t1", text="x" * 2001)


def test_transcribe_request_and_session_create_refuse_unknown_fields() -> None:
    with pytest.raises(ValidationError):
        TranscribeRequest.model_validate(
            {
                "session_id": "s1",
                "transcription_id": "t1",
                "language": "en-IN",
                "screen": {"package": "p", "elements": []},
            }
        )
    with pytest.raises(ValidationError):
        TranscribeRequest.model_validate(
            {"session_id": "s1", "transcription_id": "", "language": "en-IN"}
        )
    with pytest.raises(ValidationError):
        SessionCreate.model_validate({"language": "en-IN", "goal_text": "bigger text"})
    with pytest.raises(ValidationError):
        CancelTranscription.model_validate(
            {"session_id": "s1", "transcription_id": "t1", "extra": 1}
        )


def load_example(name: str) -> dict[str, object]:
    data = json.loads((EXAMPLES / name).read_text(encoding="utf-8"))
    assert isinstance(data, dict)
    return data


def test_the_v02_examples_parse() -> None:
    transcribe = TranscribeRequest.model_validate(load_example("transcribe-request.json"))
    heard = TranscribeResponse.model_validate(load_example("transcribe-response.json"))
    cancel = CancelTranscription.model_validate(load_example("transcribe-cancel-request.json"))
    cancelled = CancelResult.model_validate(load_example("transcribe-cancel-response.json"))
    confirmed = StepRequest.model_validate(load_example("step-request-confirmed.json"))
    verification = StepRequest.model_validate(load_example("step-request.json"))
    response = StepResponse.model_validate(load_example("step-response.json"))

    tid = "6b1f0e2a-9c4d-4b7e-8f3a-2d5c7e9a1b04"
    assert transcribe == TranscribeRequest(
        session_id="s-2f6c1a", transcription_id=tid, language=Language.EN
    )
    assert heard.status is TranscribeStatus.heard
    assert heard.transcription_id == tid
    assert heard.transcript == "Make the text bigger"
    assert cancel.session_id == "s-2f6c1a"
    assert cancel.transcription_id == tid
    assert cancelled.status is CancelStatus.cancelled
    assert confirmed.confirmed_goal == ConfirmedGoal(
        transcription_id=tid, text="Make the text bigger"
    )
    assert confirmed.session_id == verification.session_id == "s-2f6c1a"
    assert confirmed.screen == verification.screen
    assert confirmed.last_step is None
    assert confirmed.step_id != verification.step_id
    assert len(confirmed.step_id) == 36
    assert verification.confirmed_goal is None
    assert response.step_id == verification.step_id
