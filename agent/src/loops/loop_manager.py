"""
Loop manager — creates, starts, and gracefully shuts down all 6 async loops.
"""
from __future__ import annotations

import asyncio
from typing import TYPE_CHECKING

import structlog

from src.loops.observe_loop import ObserveLoop
from src.loops.recovery_loop import RecoveryLoop
from src.loops.moderation_loop import ModerationLoop
from src.loops.admin_loop import AdminLoop
from src.loops.verify_loop import VerifyLoop
from src.loops.memory_loop import MemoryLoop

if TYPE_CHECKING:
    from src.act.action_executor import ActionExecutor
    from src.events.event_bus import EventBus
    from src.interfaces import ILlmEngine, IMcpClient, IStateStore
    from src.memory.hot_memory import HotMemory
    from src.policy.rules_validator import RulesSchema

log = structlog.get_logger(__name__)

_STOP_TIMEOUT = 10.0  # seconds to wait for graceful shutdown


class LoopManager:
    """
    Owns all six async coroutine loops.  Call `start()` to launch them as
    asyncio Tasks, and `stop()` to cancel them gracefully.
    """

    def __init__(
        self,
        mcp: "IMcpClient",
        llm: "ILlmEngine",
        executor: "ActionExecutor",
        store: "IStateStore",
        hot_memory: "HotMemory",
        event_bus: "EventBus",
        rules: "RulesSchema",
        intervals: dict[str, float] | None = None,
    ) -> None:
        iv = intervals or {}

        self._observe = ObserveLoop(
            client=mcp,
            hot_memory=hot_memory,
            event_bus=event_bus,
            interval=iv.get("observe", 5.0),
        )
        self._recovery = RecoveryLoop(
            hot_memory=hot_memory,
            llm=llm,
            executor=executor,
            interval=iv.get("recovery", 10.0),
        )
        self._moderation = ModerationLoop(
            hot_memory=hot_memory,
            llm=llm,
            executor=executor,
            store=store,
            rules=rules.moderation,
            interval=iv.get("moderation", 1.0),
        )
        self._admin = AdminLoop(
            hot_memory=hot_memory,
            llm=llm,
            executor=executor,
            store=store,
            event_bus=event_bus,
            interval=iv.get("admin", 30.0),
        )
        self._verify = VerifyLoop(
            mcp=mcp,
            executor=executor,
            store=store,
            event_bus=event_bus,
        )
        self._memory = MemoryLoop(
            store=store,
            interval=iv.get("memory", 60.0),
        )

        self._tasks: list[asyncio.Task] = []

    async def start(self) -> None:
        """Launch all loops as asyncio Tasks."""
        loops = [
            ("observe", self._observe.run()),
            ("recovery", self._recovery.run()),
            ("moderation", self._moderation.run()),
            ("admin", self._admin.run()),
            ("verify", self._verify.run()),
            ("memory", self._memory.run()),
        ]
        for name, coro in loops:
            task = asyncio.create_task(coro, name=name)
            self._tasks.append(task)
        log.info("loop_manager.started", loop_count=len(self._tasks))

    async def stop(self) -> None:
        """Cancel all tasks and wait up to _STOP_TIMEOUT seconds."""
        log.info("loop_manager.stopping")
        for task in self._tasks:
            task.cancel()
        try:
            await asyncio.wait_for(
                asyncio.gather(*self._tasks, return_exceptions=True),
                timeout=_STOP_TIMEOUT,
            )
        except asyncio.TimeoutError:
            log.warning("loop_manager.stop_timeout")
        self._tasks.clear()
        log.info("loop_manager.stopped")

    @property
    def tasks(self) -> list[asyncio.Task]:
        return list(self._tasks)



