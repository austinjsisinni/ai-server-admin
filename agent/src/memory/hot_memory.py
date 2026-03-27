"""
HotMemory — in-memory sliding-window deques for fast recent-event lookup.

Stores the last N events/chat-messages/snapshots in a fixed-length deque.
No disk persistence; data is ephemeral across agent restarts.
"""
from __future__ import annotations

from collections import deque
from typing import Generic, TypeVar

from src.events.models import ServerEvent
from src.observe.models import ServerSnapshot

T = TypeVar("T")


class SlidingWindow(Generic[T]):
    """Generic fixed-length deque with append and snapshot access."""

    def __init__(self, maxlen: int) -> None:
        self._buf: deque[T] = deque(maxlen=maxlen)

    def append(self, item: T) -> None:
        self._buf.append(item)

    def snapshot(self) -> list[T]:
        """Return a shallow copy of the current window, oldest first."""
        return list(self._buf)

    def latest(self) -> T | None:
        """Return the most-recently appended item, or None if empty."""
        return self._buf[-1] if self._buf else None

    def __len__(self) -> int:
        return len(self._buf)


class HotMemory:
    """
    Fast, in-memory hot tier for the three live streams:
    - recent_events: SSE events and synthesised internal events
    - recent_snapshots: ServerSnapshot objects from the observe loop
    - recent_chats: raw chat messages (payload dicts) for the moderation loop
    """

    def __init__(
        self,
        max_events: int = 200,
        max_snapshots: int = 30,
        max_chats: int = 100,
    ) -> None:
        self.events: SlidingWindow[ServerEvent] = SlidingWindow(max_events)
        self.snapshots: SlidingWindow[ServerSnapshot] = SlidingWindow(max_snapshots)
        self.chats: SlidingWindow[dict] = SlidingWindow(max_chats)

    def record_event(self, event: ServerEvent) -> None:
        self.events.append(event)
        if event.event_type == "chat":
            self.chats.append(event.payload)

    def record_snapshot(self, snapshot: ServerSnapshot) -> None:
        self.snapshots.append(snapshot)

    def latest_snapshot(self) -> ServerSnapshot | None:
        return self.snapshots.latest()

    def recent_event_window(self) -> list[ServerEvent]:
        return self.events.snapshot()

    def recent_chats(self, limit: int = 20) -> list[dict]:
        items = self.chats.snapshot()
        return items[-limit:]
