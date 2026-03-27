"""
EventBus — priority-based async event dispatching.

Events are queued by Priority (CRITICAL=0, HIGH=1, NORMAL=2, LOW=3).
Consumers register handlers by event_type.  The bus fan-outs to all
matching handlers in priority order, then arrival order.
"""
from __future__ import annotations

import asyncio
from collections import defaultdict
from typing import Awaitable, Callable

import structlog

from src.events.models import Priority, ServerEvent

log = structlog.get_logger(__name__)

Handler = Callable[[ServerEvent], Awaitable[None]]


class EventBus:
    """
    One asyncio.PriorityQueue shared across all loops.

    Priority tuple: (Priority.value, counter, event) — counter breaks ties
    so the queue never compares ServerEvent objects.
    """

    def __init__(self) -> None:
        self._queue: asyncio.PriorityQueue = asyncio.PriorityQueue()
        self._handlers: dict[str, list[Handler]] = defaultdict(list)
        self._counter = 0
        self._running = False

    def subscribe(self, event_type: str, handler: Handler) -> None:
        """Register *handler* to be called for events of *event_type*."""
        self._handlers[event_type].append(handler)

    async def publish(self, event: ServerEvent) -> None:
        """Non-blocking publish; event is queued immediately."""
        self._counter += 1
        await self._queue.put((event.priority.value, self._counter, event))

    def publish_nowait(self, event: ServerEvent) -> None:
        """Thread-safe publish without await (for watchdog thread)."""
        self._counter += 1
        self._queue.put_nowait((event.priority.value, self._counter, event))

    async def dispatch_loop(self) -> None:
        """
        Run indefinitely, dispatching queued events to registered handlers.
        Should be run as a background task: asyncio.create_task(bus.dispatch_loop())
        """
        self._running = True
        while self._running:
            try:
                _priority, _counter, event = await asyncio.wait_for(
                    self._queue.get(), timeout=1.0
                )
                await self._dispatch(event)
                self._queue.task_done()
            except asyncio.TimeoutError:
                continue
            except asyncio.CancelledError:
                break

    async def _dispatch(self, event: ServerEvent) -> None:
        handlers = self._handlers.get(event.event_type, [])
        wildcard = self._handlers.get("*", [])
        all_handlers = handlers + wildcard
        if not all_handlers:
            return
        for handler in all_handlers:
            try:
                await handler(event)
            except Exception as exc:
                log.error(
                    "event_bus.handler_error",
                    event_type=event.event_type,
                    handler=getattr(handler, "__name__", repr(handler)),
                    error=str(exc),
                )

    def stop(self) -> None:
        self._running = False
