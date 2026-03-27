"""
Memory loop — 60-second cycle: flush state to disk and refresh trust scores.
"""
from __future__ import annotations

import asyncio
from typing import TYPE_CHECKING

import structlog

from src.memory.trust_score import TrustScoreCalculator

if TYPE_CHECKING:
    from src.interfaces import IStateStore

log = structlog.get_logger(__name__)


class MemoryLoop:
    """Periodically persists in-memory state and recalculates trust scores."""

    def __init__(
        self,
        store: "IStateStore",
        interval: float = 60.0,
    ) -> None:
        self._store = store
        self._interval = interval
        self._calculator = TrustScoreCalculator()

    async def run(self) -> None:
        log.info("memory_loop.started")
        while True:
            try:
                await asyncio.sleep(self._interval)
                await self._tick()
            except asyncio.CancelledError:
                log.info("memory_loop.cancelled")
                # Final flush before shut down
                try:
                    await self._store.flush_to_disk()
                except Exception as exc:
                    log.error("memory_loop.final_flush_error", error=str(exc))
                break
            except Exception as exc:
                log.error("memory_loop.error", error=str(exc))

    async def _tick(self) -> None:
        await self._store.flush_to_disk()

        players = self._store.all_players()
        for record in players:
            score = self._calculator.calculate(record)
            if score != record.trust_score:
                record.trust_score = score
                self._store.upsert_player(record)

        log.debug(
            "memory_loop.flushed",
            player_count=len(players),
            action_count=len(self._store.recent_actions(limit=1000)),
        )
