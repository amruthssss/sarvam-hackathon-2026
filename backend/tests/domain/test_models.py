import pytest
from pydantic import ValidationError

from nativeguide.domain.models import (
    Language,
    ScreenSnapshot,
    StepRequest,
    StepResponse,
    StepStatus,
    UiElement,
)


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
