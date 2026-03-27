"""
Event bus models — ServerEvent, Priority, ChatMessage, and subtypes.
Every piece of information flowing through the agent is wrapped in a ServerEvent.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from enum import IntEnum
from typing import Any


class Priority(IntEnum):
    CRITICAL = 0
    HIGH = 1
    NORMAL = 2
    LOW = 3


@dataclass(frozen=True)
class ChatMessage:
    player_uuid: str
    player_name: str
    message: str
    world: str
    timestamp: float        # Unix epoch seconds


@dataclass
class ServerEvent:
    """
    A single event sourced from the SSE stream, an internal loop, or a
    synthesised observation. The payload is untyped; each consumer narrows it.
    """
    event_type: str         # "chat", "player_join", "player_leave", "block_break", etc.
    priority: Priority
    payload: dict[str, Any]
    source: str             # "sse" | "observe" | "internal"
    timestamp: float        # Unix epoch seconds

    # Optional: SSE sequence number for deduplication
    sequence_id: str | None = field(default=None)
