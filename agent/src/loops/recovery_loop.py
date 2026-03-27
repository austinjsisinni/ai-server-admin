"""
Recovery loop — monitors TPS, runs the TPS state machine, and triggers
recovery commands when TPS is DEGRADED, STRESSED, or CRITICAL.
"""
from __future__ import annotations

import asyncio
import time
from typing import TYPE_CHECKING

import structlog

from src.act.models import AgentAction
from src.observe.models import TpsState
from src.reason.context_builder import ContextBuilder

if TYPE_CHECKING:
    from src.act.action_executor import ActionExecutor
    from src.interfaces import ILlmEngine
    from src.memory.hot_memory import HotMemory

log = structlog.get_logger(__name__)

# Time to wait in STRESSED before escalating to CRITICAL response
_STRESSED_ESCALATION_SECONDS = 60


class RecoveryLoop:
    def __init__(
        self,
        hot_memory: "HotMemory",
        llm: "ILlmEngine",
        executor: "ActionExecutor",
        interval: float = 10.0,
    ) -> None:
        self._hot = hot_memory
        self._llm = llm
        self._executor = executor
        self._interval = interval
        self._stressed_since: float | None = None
        self._last_recovery: float = 0.0

    async def run(self) -> None:
        log.info("recovery_loop.started", interval=self._interval)
        while True:
            try:
                await self._tick()
            except asyncio.CancelledError:
                log.info("recovery_loop.cancelled")
                break
            except Exception as exc:
                log.error("recovery_loop.error", error=str(exc))
            await asyncio.sleep(self._interval)

    async def _tick(self) -> None:
        snapshot = self._hot.latest_snapshot()
        if snapshot is None or snapshot.tps_state is None:
            return

        state = snapshot.tps_state
        now = time.time()

        if state == TpsState.HEALTHY:
            self._stressed_since = None
            return

        if state == TpsState.DEGRADED:
            # Mild — just log, no action yet
            log.info("recovery_loop.degraded", tps=snapshot.tps_1m)
            return

        if state == TpsState.STRESSED:
            if self._stressed_since is None:
                self._stressed_since = now
            elif (now - self._stressed_since) >= _STRESSED_ESCALATION_SECONDS:
                await self._trigger_recovery(snapshot, "tps_stressed")
            return

        if state == TpsState.CRITICAL:
            await self._trigger_recovery(snapshot, "tps_critical")

    async def _trigger_recovery(self, snapshot, trigger: str) -> None:
        # Debounce: don't trigger more often than every 2 minutes
        if time.time() - self._last_recovery < 120:
            return
        self._last_recovery = time.time()

        context = ContextBuilder.for_tps_recovery(snapshot)
        log.warning("recovery_loop.triggering", trigger=trigger, tps=snapshot.tps_1m)

        try:
            llm_result = await self._llm.invoke_skill("tps_recovery", context)
        except Exception as exc:
            log.error("recovery_loop.llm_error", error=str(exc))
            return

        action_type = llm_result.get("action", "no_action")
        if action_type == "no_action":
            return

        action = AgentAction(
            action_type=action_type,
            target=llm_result.get("command") or llm_result.get("player_uuid"),
            parameters=llm_result,
            reason=f"TPS recovery: {trigger}",
            confidence=float(llm_result.get("confidence", 1.0)),
            loop_source="recovery",
        )
        await self._executor.execute(action)
