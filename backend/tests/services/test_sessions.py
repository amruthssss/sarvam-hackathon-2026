import asyncio

import pytest

from nativeguide.domain.models import Language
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


def test_create_then_get_returns_same_session(store: SessionStore) -> None:
    created = store.create(Language.KN, "open settings")

    fetched = store.get(created.id)

    assert fetched is created


def test_create_starts_idle_with_empty_history_and_responses(
    store: SessionStore, clock: FakeClock
) -> None:
    clock.now = 42.0

    session = store.create(Language.HI, None)

    assert isinstance(session, Session)
    assert session.language is Language.HI
    assert session.goal is None
    assert session.state is SessionState.IDLE
    assert session.history == []
    assert session.responses == {}
    assert session.last_seen == 42.0


def test_session_ids_are_distinct_and_url_safe(store: SessionStore) -> None:
    ids = {store.create(Language.EN, None).id for _ in range(20)}

    assert len(ids) == 20
    assert all(len(i) >= 16 for i in ids)


def test_get_unknown_id_returns_none(store: SessionStore) -> None:
    assert store.get("no-such-session") is None


def test_session_expires_after_ttl_idle(store: SessionStore, clock: FakeClock) -> None:
    session = store.create(Language.EN, "goal")

    clock.now = 1801.0

    assert store.get(session.id) is None


def test_session_is_alive_exactly_at_ttl(store: SessionStore, clock: FakeClock) -> None:
    session = store.create(Language.EN, "goal")

    clock.now = 1800.0

    assert store.get(session.id) is session


def test_get_refreshes_ttl(store: SessionStore, clock: FakeClock) -> None:
    session = store.create(Language.EN, "goal")
    clock.now = 1000.0
    assert store.get(session.id) is session

    clock.now = 2500.0

    assert store.get(session.id) is session
    assert session.last_seen == 2500.0


def test_expired_session_is_removed_on_access(store: SessionStore, clock: FakeClock) -> None:
    session = store.create(Language.EN, "goal")
    clock.now = 1801.0
    assert store.get(session.id) is None

    assert store.purge_expired() == 0


def test_purge_expired_counts_removed_sessions(store: SessionStore, clock: FakeClock) -> None:
    old_a = store.create(Language.EN, None)
    old_b = store.create(Language.HI, None)
    clock.now = 1000.0
    fresh = store.create(Language.KN, None)

    clock.now = 2000.0
    removed = store.purge_expired()

    assert removed == 2
    assert store.get(old_a.id) is None
    assert store.get(old_b.id) is None
    assert store.get(fresh.id) is fresh


def test_two_sessions_get_distinct_locks(store: SessionStore) -> None:
    first = store.create(Language.EN, None)
    second = store.create(Language.EN, None)

    assert isinstance(first.lock, asyncio.Lock)
    assert first.lock is not second.lock
