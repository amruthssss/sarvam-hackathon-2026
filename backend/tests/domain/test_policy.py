import pytest

from nativeguide.domain.models import ScreenSnapshot, UiElement
from nativeguide.domain.policy import ScreenAction, classify_screen, load_denylist

DENYLIST = frozenset({"com.example.bank"})


def _snapshot(package: str, *, password: bool = False, elements: int = 1) -> ScreenSnapshot:
    return ScreenSnapshot(
        package=package,
        has_focused_password=password,
        focused_password_bounds=(0, 20, 10, 30) if password else None,
        elements=[
            UiElement(id=f"e{i}", role="button", label="OK", bounds=(0, 0, 10, 10), clickable=True)
            for i in range(elements)
        ],
    )


@pytest.mark.parametrize(("password", "elements"), [(False, 1), (True, 1), (False, 0), (True, 0)])
def test_denylisted_package_is_refused_whatever_is_on_screen(password: bool, elements: int) -> None:
    snapshot = _snapshot("com.example.bank", password=password, elements=elements)

    assert classify_screen(snapshot, DENYLIST) is ScreenAction.refuse


@pytest.mark.parametrize("elements", [0, 1])
def test_focused_password_is_left_to_the_user(elements: int) -> None:
    snapshot = _snapshot("com.android.settings", password=True, elements=elements)

    assert classify_screen(snapshot, DENYLIST) is ScreenAction.user_input


def test_screen_with_no_elements_cannot_be_seen() -> None:
    snapshot = _snapshot("com.android.settings", elements=0)

    assert classify_screen(snapshot, DENYLIST) is ScreenAction.cannot_see


def test_normal_screen_is_planned() -> None:
    assert classify_screen(_snapshot("com.android.settings"), DENYLIST) is ScreenAction.plan


def test_packaged_denylist_covers_major_upi_apps() -> None:
    assert load_denylist() >= {
        "net.one97.paytm",
        "com.phonepe.app",
        "com.google.android.apps.nbu.paisa.user",
    }


def test_packaged_denylist_entries_have_no_comments_or_blanks() -> None:
    for entry in load_denylist():
        assert entry
        assert "#" not in entry
        assert entry.split() == [entry]
