"""
tests/integration/test_memory_loop.py — integration tests for MemoryLoop.
"""
from __future__ import annotations

import asyncio
import time

import pytest

from src.loops.memory_loop import MemoryLoop
from src.memory.models import PlayerRecord
from src.memory.state_store import StateStore


def _player(uuid: str, name: str, trust_score: float = 50.0) -> PlayerRecord:
    return PlayerRecord(
        uuid=uuid, name=name,
        first_seen=time.time(), last_seen=time.time(),
        play_seconds=0,
        trust_score=trust_score,
    )


async def _loop_and_store(tmp_path) -> tuple[MemoryLoop, StateStore]:
    store = StateStore(tmp_path)
    await store.load_from_disk()
    ml = MemoryLoop(store=store, interval=0.01)
    return ml, store


# ── Tests ─────────────────────────────────────────────────────────────────────

async def test_tick_flushes_to_disk(tmp_path) -> None:
    """After _tick(), JSON files are written to the data directory."""
    ml, store = await _loop_and_store(tmp_path)
    store.upsert_player(_player("uuid-1", "Alice"))
    await ml._tick()
    # Files should exist after flush
    assert (tmp_path / "players.json").exists()


async def test_tick_recalculates_trust_scores(tmp_path) -> None:
    """Trust scores are updated for each player on every tick."""
    ml, store = await _loop_and_store(tmp_path)
    # Player with 100 hours of playtime should get a bonus
    p = _player("uuid-2", "Bob", trust_score=50.0)
    p.play_seconds = 100 * 3600  # 100 hours → +1.0 bonus, capped at +20
    store.upsert_player(p)
    await ml._tick()
    updated = store.get_player("uuid-2")
    assert updated is not None
    # Score should increase from the default 50.0
    assert updated.trust_score > 50.0


async def test_tick_no_players_no_crash(tmp_path) -> None:
    """_tick() works cleanly with no players in the store."""
    ml, store = await _loop_and_store(tmp_path)
    await ml._tick()  # should be silent


async def test_tick_does_not_update_unchanged_scores(tmp_path) -> None:
    """If trust score hasn't changed, upsert is not called (idempotent)."""
    ml, store = await _loop_and_store(tmp_path)
    # New player has score 50.0; calculator also returns 50.0 → no update
    p = _player("uuid-3", "Carol", trust_score=50.0)
    store.upsert_player(p)
    before = store.get_player("uuid-3").trust_score
    await ml._tick()
    after = store.get_player("uuid-3").trust_score
    assert before == after


async def test_multiple_ticks_are_stable(tmp_path) -> None:
    """Running _tick multiple times does not corrupt state."""
    ml, store = await _loop_and_store(tmp_path)
    store.upsert_player(_player("uuid-4", "Dave"))
    for _ in range(5):
        await ml._tick()
    assert (tmp_path / "players.json").exists()
    p = store.get_player("uuid-4")
    assert p is not None


async def test_run_final_flush_on_cancel(tmp_path) -> None:
    """When run() is cancelled it performs a final flush before stopping."""
    _, store = await _loop_and_store(tmp_path)
    store.upsert_player(_player("uuid-5", "Eve"))
    ml2 = MemoryLoop(store=store, interval=0.01)
    task = asyncio.create_task(ml2.run())
    await asyncio.sleep(0.05)
    task.cancel()
    try:
        await task
    except asyncio.CancelledError:
        pass
    # Final flush should have written the file
    assert (tmp_path / "players.json").exists()
