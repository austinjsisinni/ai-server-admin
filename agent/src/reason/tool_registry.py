"""
Tool registry — defines the structured tool schemas provided to the Anthropic API.
The LLM must respond using one of these tool calls; free text is rejected.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Any


@dataclass(frozen=True)
class ToolSchema:
    name: str
    description: str
    input_schema: dict[str, Any]


_TOOLS: list[ToolSchema] = [
    ToolSchema(
        name="no_action",
        description="Take no action.  Optionally provide a reasoning note.",
        input_schema={
            "type": "object",
            "properties": {
                "reasoning": {"type": "string", "description": "Why no action is needed"},
                "confidence": {"type": "number", "description": "0.0–1.0"},
            },
            "required": ["reasoning"],
        },
    ),
    ToolSchema(
        name="warn_player",
        description="Issue a formal warning to a player.",
        input_schema={
            "type": "object",
            "properties": {
                "player_uuid": {"type": "string"},
                "reason": {"type": "string"},
                "confidence": {"type": "number"},
            },
            "required": ["player_uuid", "reason"],
        },
    ),
    ToolSchema(
        name="mute_player",
        description="Mute a player for a specified number of minutes.",
        input_schema={
            "type": "object",
            "properties": {
                "player_uuid": {"type": "string"},
                "duration_minutes": {"type": "integer", "minimum": 1, "maximum": 60},
                "reason": {"type": "string"},
                "confidence": {"type": "number"},
            },
            "required": ["player_uuid", "duration_minutes", "reason"],
        },
    ),
    ToolSchema(
        name="kick_player",
        description="Kick a player from the server.",
        input_schema={
            "type": "object",
            "properties": {
                "player_uuid": {"type": "string"},
                "reason": {"type": "string"},
                "confidence": {"type": "number"},
            },
            "required": ["player_uuid", "reason"],
        },
    ),
    ToolSchema(
        name="ban_player",
        description="Temporarily ban a player.  Maximum 24 hours.",
        input_schema={
            "type": "object",
            "properties": {
                "player_uuid": {"type": "string"},
                "duration_hours": {"type": "integer", "minimum": 1, "maximum": 24},
                "reason": {"type": "string"},
                "confidence": {"type": "number"},
            },
            "required": ["player_uuid", "duration_hours", "reason"],
        },
    ),
    ToolSchema(
        name="execute_command",
        description="Execute a server command.  Only approved commands are permitted.",
        input_schema={
            "type": "object",
            "properties": {
                "command": {"type": "string", "description": "The command string (no leading /)"},
                "reasoning": {"type": "string"},
                "confidence": {"type": "number"},
            },
            "required": ["command"],
        },
    ),
    ToolSchema(
        name="broadcast_message",
        description="Send a message to all players on the server.",
        input_schema={
            "type": "object",
            "properties": {
                "message": {"type": "string", "maxLength": 256},
                "reasoning": {"type": "string"},
                "confidence": {"type": "number"},
            },
            "required": ["message"],
        },
    ),
    ToolSchema(
        name="refer_to_human",
        description="Escalate the situation to a human administrator.",
        input_schema={
            "type": "object",
            "properties": {
                "summary": {"type": "string"},
                "severity": {"type": "string", "enum": ["low", "medium", "high", "critical"]},
                "confidence": {"type": "number"},
            },
            "required": ["summary", "severity"],
        },
    ),
]

_TOOL_MAP: dict[str, ToolSchema] = {t.name: t for t in _TOOLS}


class ToolRegistry:
    """Lookup and enumerate tool schemas for Anthropic API calls."""

    @staticmethod
    def get(name: str) -> ToolSchema:
        if name not in _TOOL_MAP:
            raise KeyError(f"Unknown tool: '{name}'")
        return _TOOL_MAP[name]

    @staticmethod
    def for_skill(allowed_tools: list[str]) -> list[dict[str, Any]]:
        """Return the Anthropic-format tool dicts for the given allowed_tools list."""
        result = []
        for name in allowed_tools:
            if name in _TOOL_MAP:
                t = _TOOL_MAP[name]
                result.append(
                    {
                        "name": t.name,
                        "description": t.description,
                        "input_schema": t.input_schema,
                    }
                )
        return result

    @staticmethod
    def all_names() -> list[str]:
        return list(_TOOL_MAP.keys())
