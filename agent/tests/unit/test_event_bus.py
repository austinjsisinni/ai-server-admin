"""
tests/unit/test_event_bus.py — unit tests for EventBus.
"""
from __future__ import annotations

import asyncio

import pytest

from src.events.event_bus import EventBus
from src.events.models import Priority, ServerEvent


def _event(event_type: str = "chat", priority: Priority = Priority.NORMAL) -> ServerEvent:
    return ServerEvent(event_type=event_type, priority=priority, payload={"msg": "hi"}, source="test", timestamp=0.0)


class TestEventBus:

    async def test_subscribe_and_publish_dispatches(self) -> None:
        """Publishing an event calls the registered handler."""
        bus = EventBus()
        received: list[ServerEvent] = []

        async def handler(event: ServerEvent) -> None:
            received.append(event)

        bus.subscribe("chat", handler)
        evt = _event("chat")
        await bus.publish(evt)

        # drain via dispatch_loop for one cycle
        task = asyncio.create_task(bus.dispatch_loop())
        await asyncio.sleep(0.05)
        bus.stop()
        task.cancel()
        try:
            await task
        except asyncio.CancelledError:
            pass

        assert len(received) == 1
        assert received[0] is evt

    async def test_wildcard_handler_receives_all(self) -> None:
        """A '*' handler receives events of any type."""
        bus = EventBus()
        received: list[ServerEvent] = []

        async def handler(e: ServerEvent) -> None:
            received.append(e)

        bus.subscribe("*", handler)
        await bus.publish(_event("tps_update"))
        await bus.publish(_event("player_join"))

        task = asyncio.create_task(bus.dispatch_loop())
        await asyncio.sleep(0.1)
        bus.stop()
        task.cancel()
        try:
            await task
        except asyncio.CancelledError:
            pass

        assert len(received) == 2

    async def test_no_handler_no_crash(self) -> None:
        """Publishing an event with no handler does not crash."""
        bus = EventBus()
        await bus.publish(_event("orphan"))
        task = asyncio.create_task(bus.dispatch_loop())
        await asyncio.sleep(0.05)
        bus.stop()
        task.cancel()
        try:
            await task
        except asyncio.CancelledError:
            pass

    async def test_publish_nowait_works(self) -> None:
        """publish_nowait puts the event on the queue without await."""
        bus = EventBus()
        received: list[ServerEvent] = []

        async def handler(e: ServerEvent) -> None:
            received.append(e)

        bus.subscribe("chat", handler)
        bus.publish_nowait(_event("chat"))

        task = asyncio.create_task(bus.dispatch_loop())
        await asyncio.sleep(0.05)
        bus.stop()
        task.cancel()
        try:
            await task
        except asyncio.CancelledError:
            pass

        assert len(received) == 1

    async def test_handler_exception_does_not_stop_bus(self) -> None:
        """A crashing handler doesn't kill the event bus."""
        bus = EventBus()
        good_received: list = []

        async def bad_handler(e: ServerEvent) -> None:
            raise RuntimeError("handler crash")

        async def good_handler(e: ServerEvent) -> None:
            good_received.append(e)

        bus.subscribe("chat", bad_handler)
        bus.subscribe("chat", good_handler)
        await bus.publish(_event("chat"))

        task = asyncio.create_task(bus.dispatch_loop())
        await asyncio.sleep(0.05)
        bus.stop()
        task.cancel()
        try:
            await task
        except asyncio.CancelledError:
            pass

        assert len(good_received) == 1

    async def test_priority_order_in_queue(self) -> None:
        """Lower-priority-value events (CRITICAL) are dequeued first."""
        bus = EventBus()
        order: list[str] = []

        async def handler(e: ServerEvent) -> None:
            order.append(e.event_type)

        bus.subscribe("*", handler)
        # Put NORMAL before CRITICAL — CRITICAL should come out first
        bus.publish_nowait(_event("normal_event", Priority.NORMAL))
        bus.publish_nowait(_event("critical_event", Priority.CRITICAL))

        task = asyncio.create_task(bus.dispatch_loop())
        await asyncio.sleep(0.1)
        bus.stop()
        task.cancel()
        try:
            await task
        except asyncio.CancelledError:
            pass

        assert order[0] == "critical_event"
