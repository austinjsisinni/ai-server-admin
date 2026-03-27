"""
Admin loop — 30-second polling cycle for server diagnostics and
player join welcome messages.
"""
from __future__ import annotations

import asyncio
from typing import TYPE_CHECKING

import structlog

from src.act.models import AgentAction
from src.reason.context_builder import ContextBuilder

if TYPE_CHECKING:
    from src.act.action_executor import ActionExecutor
    from src.events.event_bus import EventBus
    from src.interfaces import ILlmEngine, IStateStore
    from src.memory.hot_memory import HotMemory
    from src.observe.models import ServerSnapshot

log = structlog.get_logger(__name__)


class AdminLoop:
    """
    Runs server diagnostics on a 30-second cadence.
    Also reacts to "player_join" events for welcome messages.
    """

    def __init__(
        self,
        hot_memory: "HotMemory",
        llm: "ILlmEngine",
        executor: "ActionExecutor",
        store: "IStateStore",
        event_bus: "EventBus | None" = None,
        interval: float = 30.0,
    ) -> None:
        self._hot = hot_memory
        self._llm = llm
        self._executor = executor
        self._store = store
        self._event_bus = event_bus
        self._interval = interval

        if event_bus is not None:
            event_bus.subscribe("player_join", self._handle_join)

    async def run(self) -> None:
        log.info("admin_loop.started")
        while True:
            try:
                await self._tick()
            except asyncio.CancelledError:
                log.info("admin_loop.cancelled")
                break
            except Exception as exc:
                log.error("admin_loop.error", error=str(exc))
            await asyncio.sleep(self._interval)

    async def _tick(self) -> None:
        snapshot: "ServerSnapshot | None" = self._hot.latest_snapshot()
        if snapshot is None:
            return

        recent_actions = self._store.recent_actions(limit=100)
        context = ContextBuilder.for_server_diagnostics(
            snapshot=snapshot,
            recent_action_count=len(recent_actions),
        )
        try:
            result = await self._llm.invoke_skill("server_diagnostics", context)
        except Exception as exc:
            log.error("admin_loop.llm_error", error=str(exc))
            return

        action_type = result.get("action", "no_action")
        if action_type == "no_action":
            return

        action = AgentAction(
            action_type=action_type,
            target=result.get("target", ""),
            parameters=result,
            reason=result.get("reason", "server diagnostics"),
            confidence=float(result.get("confidence", 1.0)),
            loop_source="admin",
        )
        await self._executor.execute(action)

    async def _handle_join(self, event_payload: dict) -> None:
        player_uuid = event_payload.get("player_uuid", "")
        player_name = event_payload.get("player_name", "unknown")
        if not player_uuid:
            return

        record = self._store.get_player(player_uuid)
        is_new = record is None
        days_since = None
        if record is not None and record.last_seen:
            import time
            days_since = (time.time() - record.last_seen) / 86400.0
        context = ContextBuilder.for_player_interaction(
            event_type="player_join",
            player_name=player_name,
            player_uuid=player_uuid,
            is_new_player=is_new,
            days_since_last_seen=days_since,
        )
        try:
            result = await self._llm.invoke_skill("welcome_messages", context)
        except Exception as exc:
            log.error("admin_loop.welcome_error", player=player_name, error=str(exc))
            return

        action_type = result.get("action", "no_action")
        if action_type == "no_action":
            return

        action = AgentAction(
            action_type=action_type,
            target=player_uuid,
            parameters=result,
            reason="welcome new player",
            confidence=float(result.get("confidence", 1.0)),
            loop_source="admin",
        )
        await self._executor.execute(action)
