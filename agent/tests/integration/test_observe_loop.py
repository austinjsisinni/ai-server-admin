"""
tests/integration/test_observe_loop.py — integration tests for ObserveLoop.

Uses MockMcpClient (no real HTTP) and real asyncio event loop.
The loop is driven as a single tick to avoid timing complexity.
"""
from __future__ import annotations

import asyncio

import pytest

from src.events.event_bus import EventBus
from src.loops.observe_loop import ObserveLoop
from src.memory.hot_memory import HotMemory
from src.observe.models import TpsState
from tests.conftest import MockMcpClient


# ── Helpers ────────────────────────────────────────────────────────────────────

def _make_loop(mcp: MockMcpClient, interval: float = 0.01) -> tuple[ObserveLoop, HotMemory, EventBus]:
    hot = HotMemory()
    bus = EventBus()
    loop = ObserveLoop(client=mcp, hot_memory=hot, event_bus=bus, interval=interval)
    return loop, hot, bus


# ── Tests ─────────────────────────────────────────────────────────────────────

async def test_observe_builds_snapshot() -> None:
    """A single tick populates HotMemory with a ServerSnapshot."""
    mcp = MockMcpClient()
    loop, hot, bus = _make_loop(mcp)
    await loop._tick()
    snap = hot.latest_snapshot()
    assert snap is not None
    assert snap.healthy
    assert snap.tps_1m == mcp.status_response.tps_1m


async def test_observe_healthy_tps_state() -> None:
    """Default MockMcpClient returns TPS=20.0, so state should be HEALTHY."""
    mcp = MockMcpClient()
    loop, hot, _ = _make_loop(mcp)
    await loop._tick()
    snap = hot.latest_snapshot()
    assert snap is not None
    assert snap.tps_state == TpsState.HEALTHY


async def test_observe_player_count_reflects_response() -> None:
    """Snapshot online_player_count mirrors the status response."""
    import dataclasses
    mcp = MockMcpClient()
    mcp.status_response = dataclasses.replace(mcp.status_response, online_players=7)
    loop, hot, _ = _make_loop(mcp)
    await loop._tick()
    snap = hot.latest_snapshot()
    assert snap is not None
    assert snap.online_player_count == 7


async def test_observe_survives_api_error() -> None:
    """If one API call raises, the loop logs but does not crash."""
    from unittest.mock import AsyncMock

    mcp = MockMcpClient()
    mcp.server_status = AsyncMock(side_effect=RuntimeError("API down"))
    loop, hot, _ = _make_loop(mcp)

    # The tick should raise (since it's not wrapped by the retry loop)
    # but the run() method catches it and continues
    task = asyncio.create_task(loop.run())
    await asyncio.sleep(0.05)  # give loop time to run a few ticks
    task.cancel()
    try:
        await task
    except asyncio.CancelledError:
        pass
    # No crash — the test passing is the assertion


async def test_observe_accumulates_multiple_snapshots() -> None:
    """Multiple ticks accumulate multiple snapshots in HotMemory."""
    mcp = MockMcpClient()
    loop, hot, _ = _make_loop(mcp)
    for _ in range(3):
        await loop._tick()
    assert len(hot.snapshots) == 3


async def test_observe_stressed_tps_classified() -> None:
    """A TPS of 13.0 should yield TpsState.STRESSED."""
    import dataclasses
    mcp = MockMcpClient()
    mcp.status_response = dataclasses.replace(mcp.status_response, tps_1m=13.0, tps_5m=13.0, tps_15m=13.0)
    loop, hot, _ = _make_loop(mcp)
    await loop._tick()
    snap = hot.latest_snapshot()
    assert snap is not None
    assert snap.tps_state == TpsState.STRESSED
