import asyncio

import pytest

from conftest import SeedGoal
from nativeguide.domain.models import Language, StepResponse, StepStatus
from nativeguide.domain.state import SessionState
from nativeguide.services.sessions import Session, SessionStore


class FakeClock:
    def __init__(self, now: float = 0.0) -> None:
        self.now = now

    def __call__(self) -> float:
        return self.now


@pytest.fixture
def clock() -> FakeClock:
    return FakeClock()


@pytest.fixture
def store(clock: FakeClock) -> SessionStore:
    return SessionStore(clock=clock, ttl_s=1800)


def test_create_then_get_returns_same_session(store: SessionStore, seed_goal: SeedGoal) -> None:
    created = store.create(Language.KN)
    seed_goal(created, "open settings")

    fetched = store.get(created.id)

    assert fetched is created
    assert fetched.goal == "open settings"


def test_create_starts_idle_with_empty_history_and_responses(
    store: SessionStore, clock: FakeClock
) -> None:
    clock.now = 42.0

    session = store.create(Language.HI)

    assert isinstance(session, Session)
    assert session.language is Language.HI
    assert session.goal is None
    assert session.state is SessionState.IDLE
    assert session.history == []
    assert session.responses == {}
    assert session.transcriptions == {}
    assert session.retired_ids == set()
    assert session.closed is False
    assert session.last_seen == 42.0


def test_session_ids_are_distinct_and_url_safe(store: SessionStore) -> None:
    ids = {store.create(Language.EN).id for _ in range(20)}

    assert len(ids) == 20
    assert all(len(i) >= 16 for i in ids)


def test_get_unknown_id_returns_none(store: SessionStore) -> None:
    assert store.get("no-such-session") is None


def test_session_expires_after_ttl_idle(store: SessionStore, clock: FakeClock) -> None:
    session = store.create(Language.EN)

    clock.now = 1801.0

    assert store.get(session.id) is None


def test_session_is_alive_exactly_at_ttl(store: SessionStore, clock: FakeClock) -> None:
    session = store.create(Language.EN)

    clock.now = 1800.0

    assert store.get(session.id) is session


def test_get_refreshes_ttl(store: SessionStore, clock: FakeClock) -> None:
    session = store.create(Language.EN)
    clock.now = 1000.0
    assert store.get(session.id) is session

    clock.now = 2500.0

    assert store.get(session.id) is session
    assert session.last_seen == 2500.0


def test_expired_session_is_removed_on_access(store: SessionStore, clock: FakeClock) -> None:
    session = store.create(Language.EN)
    clock.now = 1801.0
    assert store.get(session.id) is None

    assert store.purge_expired() == 0


def test_purge_expired_counts_removed_sessions(store: SessionStore, clock: FakeClock) -> None:
    old_a = store.create(Language.EN)
    old_b = store.create(Language.HI)
    clock.now = 1000.0
    fresh = store.create(Language.KN)

    clock.now = 2000.0
    removed = store.purge_expired()

    assert removed == 2
    assert store.get(old_a.id) is None
    assert store.get(old_b.id) is None
    assert store.get(fresh.id) is fresh


def test_two_sessions_get_distinct_locks(store: SessionStore) -> None:
    first = store.create(Language.EN)
    second = store.create(Language.EN)

    assert isinstance(first.lock, asyncio.Lock)
    assert first.lock is not second.lock


def test_a_closed_session_is_found_only_for_replay(store: SessionStore, clock: FakeClock) -> None:
    session = store.create(Language.EN)
    session.goal = "open settings"  # test-only: as an earlier claim would have
    session.history.append("Tap Display.")
    session.retired_ids.add("t0")
    refused = StepResponse(status=StepStatus.refused, step_id="s1", instruction="No.")
    session.responses["s1"] = refused

    clock.now = 0.0
    assert store.get_for_replay(session.id) is session
    assert session.last_seen == 0.0

    clock.now = 100.0
    store.close(session.id)

    assert session.last_seen == 100.0
    assert session.closed
    assert session.goal is None
    assert session.history == []
    assert session.transcriptions == {}
    assert session.retired_ids == set()
    assert session.responses == {"s1": refused}
    assert store.get(session.id) is None
    assert store.get_for_replay(session.id) is session

    clock.now = 500.0
    assert store.get(session.id) is None
    assert store.get_for_replay(session.id) is session
    clock.now = 1000.0
    assert store.get_for_replay(session.id) is session
    assert store.get(session.id) is None
    assert session.last_seen == 100.0

    clock.now = 1900.0  # exactly 1800 s after closing
    assert store.get_for_replay(session.id) is session
    assert session.last_seen == 100.0

    clock.now = 1900.5
    assert store.get(session.id) is None
    assert store.get_for_replay(session.id) is None
    assert store.purge_expired() == 0  # already gone


def test_get_for_replay_renews_an_open_session(store: SessionStore, clock: FakeClock) -> None:
    session = store.create(Language.EN)
    clock.now = 1000.0

    assert store.get_for_replay(session.id) is session
    assert session.last_seen == 1000.0
    assert store.get_for_replay("no-such-session") is None
    clock.now = 2801.0
    assert store.get_for_replay(session.id) is None


def test_closing_an_unknown_session_does_nothing(store: SessionStore) -> None:
    store.close("no-such-session")

    assert store.purge_expired() == 0
