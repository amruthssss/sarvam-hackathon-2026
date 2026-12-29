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
    PlannerDecision,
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


def test_every_language_is_served_alike() -> None:
    # L-BE: no language is second-class; the "tested" flag is gone.
    assert len(Language) == 11
    assert not hasattr(Language.TA, "tested")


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
        "confirmation_audio_mp3_b64": None,
        "ack_text": None,
        "ack_audio_mp3_b64": None,
        "wait_audio_mp3_b64": None,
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


# --- contract v0.3 --------------------------------------------------------------


def test_v02_snapshot_still_valid() -> None:
    snapshot = ScreenSnapshot.model_validate(
        {"package": "com.android.settings", "title": "Settings", "elements": []}
    )
    request = StepRequest.model_validate(make_request_data())

    assert snapshot.more_below is False
    assert snapshot.more_below_bounds is None
    assert request.screen.more_below is False
    assert request.screen.more_below_bounds is None


def test_v03_snapshot_carries_the_list_signal() -> None:
    snapshot = ScreenSnapshot.model_validate(
        {
            "package": "com.android.settings",
            "elements": [],
            "more_below": True,
            "more_below_bounds": [0, 300, 1080, 2200],
        }
    )

    assert snapshot.more_below is True
    assert snapshot.more_below_bounds == (0, 300, 1080, 2200)


@pytest.mark.parametrize("bounds", [[10, 10, 5, 20], [10, 10, 20, 5], [10, 10, 10, 20]])
def test_more_below_bounds_must_be_ordered(bounds: list[int]) -> None:
    with pytest.raises(ValidationError) as caught:
        ScreenSnapshot.model_validate(
            {"package": "p", "more_below": True, "more_below_bounds": bounds, "elements": []}
        )
    assert caught.value.errors()[0]["loc"] == ("more_below_bounds",)


def type_step(**changes: object) -> StepResponse:
    data: dict[str, object] = {
        "status": "next_step",
        "step_id": "s1",
        "element_id": "e1",
        "bounds": [0, 100, 1080, 200],
        "instruction": "Type cooking videos in Search.",
        "done_when": {"kind": "screen_changed", "value": ""},
        "action": "type",
        "text_to_type": "cooking videos",
        **changes,
    }
    return StepResponse.model_validate(data)


def test_step_response_serialises_action_and_text() -> None:
    body = type_step().model_dump(mode="json")

    assert body["action"] == "type"
    assert body["text_to_type"] == "cooking videos"
    for action in ("tap", "scroll", "go_back"):
        assert type_step(action=action, text_to_type=None).model_dump(mode="json")["action"] == (
            action
        )
    plain = StepResponse(status=StepStatus.need_user, step_id="s1", instruction="x")
    assert plain.action is None
    assert plain.text_to_type is None
    dumped = plain.model_dump(mode="json")
    assert dumped["action"] is None
    assert dumped["text_to_type"] is None


@pytest.mark.parametrize("action", ["none", "click", "TYPE", ""])
def test_step_response_action_has_four_values(action: str) -> None:
    with pytest.raises(ValidationError):
        type_step(action=action, text_to_type=None)


@pytest.mark.parametrize("action", ["tap", "scroll", "go_back", None])
def test_text_to_type_only_with_type_action(action: str | None) -> None:
    with pytest.raises(ValueError, match="text_to_type"):
        type_step(action=action, text_to_type="cooking videos")
    # The same response without the text is valid.
    assert type_step(action=action, text_to_type=None).text_to_type is None


@pytest.mark.parametrize("action", ["type", "tap", "scroll", "go_back", None])
@pytest.mark.parametrize("text", ["", "   ", "\t\n"])
def test_a_blank_text_to_type_reads_as_null(action: str | None, text: str) -> None:
    # As PlannerDecision reads it (review, 29 Dec): never a blank card to type.
    assert type_step(action=action, text_to_type=text).text_to_type is None


def test_a_type_step_may_leave_out_its_text() -> None:
    # The person types it themselves (the text failed a check, or there was none to offer).
    assert type_step(text_to_type=None).action == "type"


def test_text_to_type_stays_out_of_repr_and_errors() -> None:
    secret = "zebra-lantern-42"
    step = type_step(text_to_type=secret)

    assert secret not in repr(step)
    assert secret not in str(step)
    with pytest.raises(ValidationError) as caught:
        type_step(action="tap", text_to_type=secret)
    assert secret not in str(caught.value)
    assert secret not in repr(caught.value)


def test_transcribe_response_new_fields_default_null() -> None:
    heard = TranscribeResponse.model_validate(
        {"status": "heard", "transcription_id": "t1", "transcript": "Make the text bigger"}
    )

    assert heard.confirmation_audio_mp3_b64 is None
    assert heard.ack_text is None
    assert heard.ack_audio_mp3_b64 is None
    assert heard.wait_audio_mp3_b64 is None
    filled = TranscribeResponse(
        status=TranscribeStatus.heard,
        transcription_id="t1",
        transcript="Make the text bigger",
        confirmation_audio_mp3_b64="SUQz1",
        ack_text="Okay, let's find the text size.",
        ack_audio_mp3_b64="SUQz2",
        wait_audio_mp3_b64="SUQz3",
    )
    assert filled.model_dump(mode="json") == {
        "status": "heard",
        "transcription_id": "t1",
        "transcript": "Make the text bigger",
        "confirmation_audio_mp3_b64": "SUQz1",
        "ack_text": "Okay, let's find the text size.",
        "ack_audio_mp3_b64": "SUQz2",
        "wait_audio_mp3_b64": "SUQz3",
    }


def test_planner_decision_text_to_type_defaults_to_none() -> None:
    decision = PlannerDecision.model_validate(
        {
            "status": "next_step",
            "element_id": "e1",
            "action": "type",
            "instruction": "Type it in ⟦Search⟧.",
            "done_when": {"kind": "screen_changed", "value": ""},
        }
    )

    assert decision.text_to_type is None
    typed = decision.model_validate({**decision.model_dump(), "text_to_type": "cooking videos"})
    assert typed.text_to_type == "cooking videos"
    assert "cooking videos" not in repr(typed)


# --- installed_apps: the opted-in list of app names (v2, stream C) ---------------


def with_apps(apps: object) -> dict[str, object]:
    return {**make_request_data(), "installed_apps": apps}


def test_a_request_without_installed_apps_has_none() -> None:
    # Old phones, and a person who has not turned the app list on.
    assert StepRequest.model_validate(make_request_data()).installed_apps == ()
    assert StepRequest.model_validate(with_apps(None)).installed_apps == ()
    assert StepRequest.model_validate(with_apps([])).installed_apps == ()


def test_installed_apps_are_accepted_in_their_order() -> None:
    request = StepRequest.model_validate(with_apps(["Ola", "Uber", "WhatsApp"]))

    assert request.installed_apps == ("Ola", "Uber", "WhatsApp")


def test_installed_apps_arrive_through_the_json_the_phone_sends() -> None:
    raw = json.dumps(with_apps(["Ola", "Google Maps"]))

    assert StepRequest.model_validate_json(raw).installed_apps == ("Ola", "Google Maps")


def test_installed_app_names_are_trimmed_and_cleaned() -> None:
    request = StepRequest.model_validate(
        with_apps(
            [
                "  Ola  ",
                "Google\nMaps",
                "Zoom\t  Meetings",
                "Uber\x00",
                "\u202eYouTube\u202c",  # bidirectional controls
                "Pho\u200bne",  # an invisible format character
                "Cafe\u0301",  # composed to NFC
            ]
        )
    )

    assert request.installed_apps == (
        "Ola",
        "Google Maps",
        "Zoom Meetings",
        "Uber",
        "YouTube",
        "Phone",
        "Caf\u00e9",
    )


def test_a_lone_surrogate_in_an_app_name_is_refused() -> None:
    # As in every string of the request: Pydantic refuses it before any cleaning.
    with pytest.raises(ValidationError):
        StepRequest.model_validate(with_apps(["Ca\ud800mera"]))


def test_a_joiner_inside_an_indic_app_name_is_kept() -> None:
    name = "\u0c95\u0ccd\u200d\u0c95"  # Kannada with a zero-width joiner

    assert StepRequest.model_validate(with_apps([name])).installed_apps == (name,)


def test_empty_and_duplicate_app_names_are_dropped() -> None:
    request = StepRequest.model_validate(
        with_apps(["Ola", "", "   ", "\x07", " Ola", "Uber", "Ola", "Caf\u00e9", "Cafe\u0301"])
    )

    assert request.installed_apps == ("Ola", "Uber", "Caf\u00e9")


def test_at_most_150_installed_apps_are_accepted() -> None:
    names = [f"App {number}" for number in range(151)]

    assert len(StepRequest.model_validate(with_apps(names[:150])).installed_apps) == 150
    with pytest.raises(ValidationError) as caught:
        StepRequest.model_validate(with_apps(names))
    assert [error["loc"] for error in caught.value.errors()] == [("installed_apps",)]


def test_the_150_limit_counts_the_names_as_sent() -> None:
    # Like `elements`: an oversized list is refused (422), never cut, even when blanks or
    # repeats would have been dropped.
    with pytest.raises(ValidationError):
        StepRequest.model_validate(with_apps(["Ola"] * 151))


def test_an_app_name_is_at_most_40_characters_once_trimmed() -> None:
    longest = "x" * 40

    assert StepRequest.model_validate(with_apps([longest])).installed_apps == (longest,)
    assert StepRequest.model_validate(with_apps([f"  {longest}\n"])).installed_apps == (longest,)
    with pytest.raises(ValidationError) as caught:
        StepRequest.model_validate(with_apps(["Ola", "y" * 41]))
    assert [error["loc"][0] for error in caught.value.errors()] == ["installed_apps"]


def test_an_app_name_is_at_most_160_characters_as_sent() -> None:
    assert StepRequest.model_validate(with_apps(["Ola" + " " * 157])).installed_apps == ("Ola",)
    with pytest.raises(ValidationError):
        StepRequest.model_validate(with_apps(["Ola" + " " * 158]))


@pytest.mark.parametrize("apps", ["Ola", [1, 2], [["Ola"]], {"name": "Ola"}])
def test_installed_apps_must_be_a_list_of_strings(apps: object) -> None:
    with pytest.raises(ValidationError):
        StepRequest.model_validate(with_apps(apps))


def test_installed_app_names_stay_out_of_repr_and_errors() -> None:
    secret = "Zebra Lantern Cabs"
    request = StepRequest.model_validate(with_apps([secret]))

    assert secret not in repr(request)
    assert secret not in str(request)
    for bad in ([secret] * 151, [secret, secret + "x" * 40]):
        with pytest.raises(ValidationError) as caught:
            StepRequest.model_validate(with_apps(bad))
        assert secret not in str(caught.value)
        assert secret not in repr(caught.value)
        assert secret not in json.dumps(
            caught.value.errors(include_url=False, include_context=False, include_input=False)
        )
