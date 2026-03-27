"""
tests/unit/test_state_store.py — 10 unit tests for StateStore.

Per TEST-PLAN §4.6:
  1.  load_from_disk on empty dir creates empty state
  2.  upsert_player / get_player round-trip
  3.  add_warning updates warning_count and list
  4.  get_warnings_for_player respects days filter
  5.  flush_to_disk writes files, reload recovers state
  6.  corrupt file is renamed and fresh state returned
  7.  add_action advances ring buffer
  8.  recent_actions(limit) returns last N
  9.  action ring caps at MAX_ACTION_RECORDS (1 000)
  10. atomic write: tmp removed, final file present
"""
from __future__ import annotations

import asyncio
import json
import time
import uuid
from pathlib import Path

import pytest

from src.memory.models import AgentActionRecord, PlayerRecord, WarningRecord
from src.memory.state_store import StateStore, _MAX_ACTION_RECORDS


def _player(uuid_str: str | None = None, name: str = "Alice") -> PlayerRecord:
    uid = uuid_str or str(uuid.uuid4())
    return PlayerRecord(
        uuid=uid,
        name=name,
        first_seen=time.time(),
        last_seen=time.time(),
        play_seconds=0,
    )


def _warning(player_uuid: str, player_name: str = "Alice", days_ago: float = 0.0) -> WarningRecord:
    return WarningRecord(
        id=str(uuid.uuid4()),
        player_uuid=player_uuid,
        player_name=player_name,
        reason="test reason",
        issued_by="agent",
        timestamp=time.time() - days_ago * 86400,
        action_type="warn",
    )


def _action(idx: int = 0) -> AgentActionRecord:
    return AgentActionRecord(
        id=str(uuid.uuid4()),
        timestamp=time.time(),
        action_type="execute_command",
        target=None,
        detail=f"action {idx}",
        success=True,
        result_summary="ok",
        loop_source="observe",
    )


# ── Tests ─────────────────────────────────────────────────────────────────────

async def test_load_empty_dir_gives_empty_state(tmp_path: Path) -> None:
    """(1) load_from_disk on an empty dir leaves players and actions blank."""
    store = StateStore(tmp_path)
    await store.load_from_disk()
    assert store.all_players() == []
    assert store.recent_actions() == []


async def test_upsert_and_get_player_round_trip(tmp_path: Path) -> None:
    """(2) upsert_player / get_player returns the same record."""
    store = StateStore(tmp_path)
    await store.load_from_disk()
    p = _player()
    store.upsert_player(p)
    result = store.get_player(p.uuid)
    assert result is not None
    assert result.uuid == p.uuid
    assert result.name == p.name


async def test_add_warning_updates_count(tmp_path: Path) -> None:
    """(3) add_warning increments warning_count and appends to list."""
    store = StateStore(tmp_path)
    await store.load_from_disk()
    p = _player()
    store.upsert_player(p)
    w = _warning(p.uuid, p.name)
    store.add_warning(w)
    rec = store.get_player(p.uuid)
    assert rec is not None
    assert rec.warning_count == 1
    assert len(rec.warnings) == 1
    assert rec.warnings[0].id == w.id


async def test_get_warnings_days_filter(tmp_path: Path) -> None:
    """(4) get_warnings_for_player(uuid, days=1) excludes older warnings."""
    store = StateStore(tmp_path)
    await store.load_from_disk()
    p = _player()
    store.upsert_player(p)
    recent = _warning(p.uuid, p.name, days_ago=0.5)
    old = _warning(p.uuid, p.name, days_ago=3.0)
    store.add_warning(recent)
    store.add_warning(old)
    within_1_day = store.get_warnings_for_player(p.uuid, days=1.0)
    assert len(within_1_day) == 1
    assert within_1_day[0].id == recent.id


async def test_flush_and_reload_recovers_state(tmp_path: Path) -> None:
    """(5) flush_to_disk then a fresh store load recovers the player."""
    store = StateStore(tmp_path)
    await store.load_from_disk()
    p = _player(name="Bob")
    store.upsert_player(p)
    await store.flush_to_disk()

    store2 = StateStore(tmp_path)
    await store2.load_from_disk()
    rec = store2.get_player(p.uuid)
    assert rec is not None
    assert rec.name == "Bob"


async def test_corrupt_file_renamed_fresh_start(tmp_path: Path) -> None:
    """(6) A corrupt players.json is renamed .corrupt.* and state starts fresh."""
    players_path = tmp_path / "players.json"
    players_path.write_text("{INVALID JSON{{")

    store = StateStore(tmp_path)
    await store.load_from_disk()  # must not raise

    # File should be renamed, store should be empty
    assert store.all_players() == []
    corrupt_files = list(tmp_path.glob("players.corrupt.*"))
    assert len(corrupt_files) == 1


async def test_add_action_appends(tmp_path: Path) -> None:
    """(7) add_action stores an AgentActionRecord retrievable via recent_actions."""
    store = StateStore(tmp_path)
    await store.load_from_disk()
    a = _action()
    store.add_action(a)
    actions = store.recent_actions(limit=10)
    assert len(actions) == 1
    assert actions[0].id == a.id


async def test_recent_actions_limit(tmp_path: Path) -> None:
    """(8) recent_actions(limit=3) returns only the last 3 actions."""
    store = StateStore(tmp_path)
    await store.load_from_disk()
    for i in range(5):
        store.add_action(_action(i))
    last3 = store.recent_actions(limit=3)
    assert len(last3) == 3
    assert last3[-1].detail == "action 4"


async def test_action_ring_buffer_cap(tmp_path: Path) -> None:
    """(9) Ring buffer never exceeds _MAX_ACTION_RECORDS."""
    store = StateStore(tmp_path)
    await store.load_from_disk()
    for i in range(_MAX_ACTION_RECORDS + 50):
        store.add_action(_action(i))
    assert len(store.recent_actions(limit=_MAX_ACTION_RECORDS + 100)) == _MAX_ACTION_RECORDS


async def test_atomic_write_no_tmp_residue(tmp_path: Path) -> None:
    """(10) After flush, no .tmp file remains and the final JSON is valid."""
    store = StateStore(tmp_path)
    await store.load_from_disk()
    store.upsert_player(_player(name="Carol"))
    await store.flush_to_disk()

    tmp_files = list(tmp_path.glob("*.tmp"))
    assert tmp_files == [], f"Residual .tmp files: {tmp_files}"

    players_path = tmp_path / "players.json"
    assert players_path.exists()
    data = json.loads(players_path.read_text())
    assert "players" in data
    assert data["players"][0]["name"] == "Carol"
