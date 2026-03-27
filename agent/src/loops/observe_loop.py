"""
Observe loop — polls the MCP plugin every ~5 seconds,
builds a ServerSnapshot, and publishes it to HotMemory + EventBus.
"""
from __future__ import annotations

import asyncio
from typing import TYPE_CHECKING

import structlog

from src.observe.metrics import MetricsComputer

if TYPE_CHECKING:
    from src.events.event_bus import EventBus
    from src.interfaces import IMcpClient
    from src.memory.hot_memory import HotMemory

log = structlog.get_logger(__name__)


class ObserveLoop:
    def __init__(
        self,
        client: "IMcpClient",
        hot_memory: "HotMemory",
        event_bus: "EventBus",
        interval: float = 5.0,
    ) -> None:
        self._client = client
        self._hot = hot_memory
        self._bus = event_bus
        self._interval = interval
        self._computer = MetricsComputer()

    async def run(self) -> None:
        log.info("observe_loop.started", interval=self._interval)
        while True:
            try:
                await self._tick()
            except asyncio.CancelledError:
                log.info("observe_loop.cancelled")
                break
            except Exception as exc:
                log.error("observe_loop.error", error=str(exc))
            await asyncio.sleep(self._interval)

    async def _tick(self) -> None:
        status, players, worlds = await asyncio.gather(
            self._client.server_status(),
            self._client.server_players(),
            self._client.list_worlds(),
        )
        snapshot = self._computer.build_snapshot(status, players, worlds)
        self._hot.record_snapshot(snapshot)
        log.debug(
            "observe_loop.tick",
            tps=snapshot.tps_1m,
            players=snapshot.online_player_count,
            state=snapshot.tps_state.value if snapshot.tps_state else "?",
        )
