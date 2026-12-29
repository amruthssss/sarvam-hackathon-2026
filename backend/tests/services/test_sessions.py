import asyncio

import pytest

from conftest import SeedGoal
from nativeguide.domain.models import DoneWhen, DoneWhenKind, Language, StepResponse, StepStatus
from nativeguide.domain.navigation import Visit
from nativeguide.domain.state import SessionState
from nativeguide.services.sessions import GivenStep, Session, SessionStore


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


def test_dropping_the_goal_or_closing_forgets_the_given_labels(store: SessionStore) -> None:
    session = store.create(Language.EN)
    session.given_labels.add("Display")
    session.drop_goal()
    assert session.given_labels == set()

    session.given_labels.add("Display")
    store.close(session.id)
    assert session.given_labels == set()


# --- a given step, and taking back one the phone never showed (ruling X6) ----------


def test_a_given_step_records_only_the_labels_it_added() -> None:
    session = Session(id="s", language=Language.EN, last_seen=0)
    assert session.last_given is None

    session.give_step("s1", "Tap Display.", ["Display"])
    session.give_step("s2", "In Display, tap Dark theme.", ["Display", "Dark theme"])

    assert session.history == ["Tap Display.", "In Display, tap Dark theme."]
    assert session.given_labels == {"Display", "Dark theme"}
    assert session.planned_steps == 2
    assert session.last_given == GivenStep(
        step_id="s2", text="In Display, tap Dark theme.", labels=frozenset({"Dark theme"})
    )


def test_taking_back_a_step_undoes_exactly_what_it_added() -> None:
    session = Session(id="s", language=Language.EN, last_seen=0)
    session.give_step("s1", "Tap Display.", ["Display"])
    session.give_step("s2", "In Display, tap Dark theme.", ["Display", "Dark theme"])
    given = session.last_given
    assert given is not None

    session.take_back(given)

    assert session.history == ["Tap Display."]
    assert session.given_labels == {"Display"}  # also given by the earlier step: it stays
    assert session.planned_steps == 1
    assert session.last_given is None


def test_taking_back_a_step_never_counts_below_zero() -> None:
    session = Session(id="s", language=Language.EN, last_seen=0)
    session.give_step("s1", "Tap Display.", ["Display"])
    given = session.last_given
    assert given is not None
    session.planned_steps = 0  # test-only: as a claim of a new goal would have

    session.take_back(given)

    assert session.planned_steps == 0
    assert session.history == []
    assert session.given_labels == set()


def test_dropping_the_goal_or_closing_forgets_the_last_given_step(store: SessionStore) -> None:
    session = store.create(Language.EN)
    session.give_step("s1", "Tap Display.", ["Display"])
    session.drop_goal()
    assert session.last_given is None

    session.give_step("s2", "Tap Display.", ["Display"])
    store.close(session.id)
    assert session.last_given is None


# --- B4: visits of this task ----------------------------------------------------


def _visit(label: str, action: str = "tap", result: str | None = "done") -> Visit:
    """A visit whose step the phone checked (done by default) and after which the screen was
    another one."""
    return Visit(
        screen_key="k",
        title="Settings",
        package="com.android.settings",
        label=label,
        action=action,
        done_when=DoneWhen(kind=DoneWhenKind.screen_changed, value=""),
        result=result,
        left_screen=True,
    )


def test_a_given_step_records_its_visit() -> None:
    session = Session(id="s", language=Language.EN, last_seen=0)
    assert session.visits == []

    session.give_step("s1", "Tap Display.", ["Display"], visit=_visit("Display"))

    assert [v.label for v in session.visits] == ["Display"]
    assert session.visits[0].step_id == "s1"


def test_a_go_back_step_marks_the_visit_that_led_here() -> None:
    session = Session(id="s", language=Language.EN, last_seen=0)
    session.give_step("s1", "Tap Sound.", ["Sound"], visit=_visit("Sound"))

    session.give_step(
        "s2", "Tap Navigate up.", ["Navigate up"], visit=_visit("Navigate up", "go_back")
    )

    assert [(v.label, v.dead_end) for v in session.visits] == [
        ("Sound", True),
        ("Navigate up", False),
    ]
    assert session.visits[1].goal_not_there


def test_a_go_back_after_a_step_that_was_not_done_marks_nothing() -> None:
    # Fix round 1, C1: the person tapped something else; the step they were given is still right.
    session = Session(id="s", language=Language.EN, last_seen=0)
    session.give_step("s1", "Tap Display.", ["Display"], visit=_visit("Display", result="not_done"))

    session.give_step("s2", "Tap Navigate up.", ["Navigate up"], visit=_visit("Up", "go_back"))

    assert [(v.label, v.dead_end) for v in session.visits] == [("Display", False), ("Up", False)]
    assert session.last_given is not None and session.last_given.marked is None
    assert not session.visits[1].goal_not_there


def test_taking_back_a_go_back_step_undoes_its_visit_and_its_mark() -> None:
    session = Session(id="s", language=Language.EN, last_seen=0)
    session.give_step("s1", "Tap Sound.", ["Sound"], visit=_visit("Sound"))
    session.give_step(
        "s2", "Tap Navigate up.", ["Navigate up"], visit=_visit("Navigate up", "go_back")
    )
    given = session.last_given
    assert given is not None

    session.take_back(given)

    assert [(v.label, v.dead_end) for v in session.visits] == [("Sound", False)]


def test_taking_back_a_step_without_a_visit_leaves_the_visits() -> None:
    session = Session(id="s", language=Language.EN, last_seen=0)
    session.give_step("s1", "Tap Sound.", ["Sound"], visit=_visit("Sound"))
    session.give_step("s2", "Tap Display.", ["Display"])
    given = session.last_given
    assert given is not None

    session.take_back(given)

    assert [v.label for v in session.visits] == ["Sound"]


def test_visits_cleared_with_goal(store: SessionStore) -> None:
    session = store.create(Language.EN)
    session.give_step("s1", "Tap Display.", ["Display"], visit=_visit("Display"))
    session.drop_goal()
    assert session.visits == []

    session.give_step("s2", "Tap Display.", ["Display"], visit=_visit("Display"))
    store.close(session.id)
    assert session.visits == []
