"""Settings for the hosted mode: KEY_MODE and the demo token (spec 13.1).

Every test reads the environment only (`env_file=None`), never backend/.env.
"""

from collections.abc import Iterator

import pytest

from nativeguide.config import ConfigError, KeyMode, Settings, load_settings

TOKEN = "test-token-0123456789"


@pytest.fixture(autouse=True)
def _isolated(monkeypatch: pytest.MonkeyPatch) -> Iterator[None]:
    for name in (
        "KEY_MODE",
        "DEMO_TOKEN",
        "SARVAM_API_KEY",
        "ADMIN_TOKEN",
        "RATE_PER_MINUTE",
        "RATE_PER_DAY",
        "KEY_CHECK_PER_MINUTE",
    ):
        monkeypatch.delenv(name, raising=False)
    yield


def test_key_mode_defaults_to_server_and_reads_user(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DEMO_TOKEN", TOKEN)
    assert load_settings(env_file=None).key_mode is KeyMode.server
    monkeypatch.setenv("KEY_MODE", "user")
    assert load_settings(env_file=None).key_mode is KeyMode.user
    assert [mode.value for mode in KeyMode] == ["server", "user"]


def test_an_unknown_key_mode_is_named_without_its_value(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DEMO_TOKEN", TOKEN)
    monkeypatch.setenv("KEY_MODE", "zz-unknown-mode")
    with pytest.raises(ConfigError) as caught:
        load_settings(env_file=None)
    assert "KEY_MODE" in str(caught.value)
    assert "zz-unknown-mode" not in str(caught.value)


@pytest.mark.parametrize("mode", [None, "server"])
@pytest.mark.parametrize("token", [None, " ", "short-token"])
def test_demo_token_required_in_server_mode(
    mode: str | None, token: str | None, monkeypatch: pytest.MonkeyPatch
) -> None:
    if mode is not None:
        monkeypatch.setenv("KEY_MODE", mode)
    if token is not None:
        monkeypatch.setenv("DEMO_TOKEN", token)
    with pytest.raises(ConfigError) as caught:
        load_settings(env_file=None)
    assert "DEMO_TOKEN" in str(caught.value)
    assert caught.value.__cause__ is None


def test_demo_token_optional_in_user_mode(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("KEY_MODE", "user")

    # No DEMO_TOKEN and no SARVAM_API_KEY: the hosted server starts.
    loaded = load_settings(env_file=None)
    assert loaded.demo_token is None
    assert loaded.sarvam_api_key is None

    # Blank counts as unset; a set token is still enforced and still needs 16 characters.
    monkeypatch.setenv("DEMO_TOKEN", "   ")
    assert load_settings(env_file=None).demo_token is None
    monkeypatch.setenv("DEMO_TOKEN", TOKEN)
    token = load_settings(env_file=None).demo_token
    assert token is not None and token.get_secret_value() == TOKEN
    monkeypatch.setenv("DEMO_TOKEN", "short-token")
    with pytest.raises(ConfigError, match="DEMO_TOKEN"):
        load_settings(env_file=None)


def test_user_mode_settings_built_in_code_need_no_token() -> None:
    assert Settings(_env_file=None, key_mode=KeyMode.user).demo_token is None  # type: ignore[call-arg]


# --- B8: the owner's status page and the per-install rate limit --------------------------


def test_planner_max_tokens_default_is_8192(monkeypatch: pytest.MonkeyPatch) -> None:
    """Live emulator, 29 Dec: on web pages planner calls used 4,780 to 5,699 reasoning tokens,
    and one was cut at 6,143 with no answer. At about 270 tokens/s, 8192 is about 30 s, inside
    the 34 s call cap. (docs/scorecard/2026-12-29-cutoff-experiment.md had measured 6144 best
    on Settings screens, with a 25 s cap.)"""
    monkeypatch.delenv("PLANNER_MAX_TOKENS", raising=False)
    monkeypatch.setenv("KEY_MODE", "user")
    assert load_settings(env_file=None).planner_max_tokens == 8192
    monkeypatch.setenv("PLANNER_MAX_TOKENS", "4096")  # still settable
    assert load_settings(env_file=None).planner_max_tokens == 4096


def test_admin_token_and_rate_limits_defaults(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("KEY_MODE", "user")
    loaded = load_settings(env_file=None)
    assert loaded.admin_token is None
    assert (loaded.rate_per_minute, loaded.rate_per_day) == (30, 600)
    assert loaded.key_check_per_minute == 60


def test_admin_token_and_rate_limits_are_read(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("KEY_MODE", "user")
    monkeypatch.setenv("ADMIN_TOKEN", "admin-token-not-real-0123")
    monkeypatch.setenv("RATE_PER_MINUTE", "5")
    monkeypatch.setenv("RATE_PER_DAY", "50")
    monkeypatch.setenv("KEY_CHECK_PER_MINUTE", "7")
    loaded = load_settings(env_file=None)
    assert loaded.admin_token is not None
    assert loaded.admin_token.get_secret_value() == "admin-token-not-real-0123"
    assert (loaded.rate_per_minute, loaded.rate_per_day) == (5, 50)
    assert loaded.key_check_per_minute == 7

    monkeypatch.setenv("ADMIN_TOKEN", "  ")  # blank is unset: the page stays off
    assert load_settings(env_file=None).admin_token is None


@pytest.mark.parametrize(
    ("name", "value"),
    [
        ("ADMIN_TOKEN", "short-admin"),
        ("RATE_PER_MINUTE", "0"),
        ("RATE_PER_DAY", "-1"),
        ("KEY_CHECK_PER_MINUTE", "0"),
    ],
)
def test_bad_admin_token_or_rate_is_named_without_its_value(
    name: str, value: str, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("KEY_MODE", "user")
    monkeypatch.setenv(name, value)
    with pytest.raises(ConfigError) as caught:
        load_settings(env_file=None)
    assert name in str(caught.value)
    assert value not in str(caught.value)
