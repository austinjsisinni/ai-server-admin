"""
ContextBuilder — assembles the context dict passed to LLM skills.

Takes the latest snapshot, player records, and recent events and formats
them into a JSON-serialisable dict that fits within the LLM token budget.
"""
from __future__ import annotations

from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from src.memory.models import PlayerRecord, WarningRecord
    from src.observe.models import ServerSnapshot


class ContextBuilder:
    """Builds lean LLM context dicts from structured agent state."""

    @staticmethod
    def for_chat_moderation(
        message: str,
        player_name: str,
        player_uuid: str,
        recent_warnings: list["WarningRecord"],
        trust_score: float,
        world: str,
    ) -> dict[str, Any]:
        return {
            "message": message,
            "player": {
                "uuid": player_uuid,
                "name": player_name,
                "trust_score": round(trust_score, 1),
                "recent_warnings": len(recent_warnings),
                "world": world,
            },
        }

    @staticmethod
    def for_grief_assessment(
        player_uuid: str,
        player_name: str,
        grief_score: float,
        block_log: list[dict[str, Any]],
        trust_score: float,
        recent_warnings: list["WarningRecord"],
    ) -> dict[str, Any]:
        return {
            "grief_score": round(grief_score, 2),
            "player": {
                "uuid": player_uuid,
                "name": player_name,
                "trust_score": round(trust_score, 1),
                "recent_warnings": len(recent_warnings),
            },
            "recent_block_breaks": block_log[:20],  # cap context size
        }

    @staticmethod
    def for_tps_recovery(snapshot: "ServerSnapshot") -> dict[str, Any]:
        return {
            "tps_1m": snapshot.tps_1m,
            "tps_5m": snapshot.tps_5m,
            "tps_15m": snapshot.tps_15m,
            "tps_state": snapshot.tps_state.value if snapshot.tps_state else "unknown",
            "tps_trend": snapshot.tps_trend.value if snapshot.tps_trend else "stable",
            "memory_used_mb": snapshot.memory_used_mb,
            "memory_max_mb": snapshot.memory_max_mb,
            "online_players": snapshot.online_player_count,
            "worlds": [
                {
                    "name": w.name,
                    "entity_count": w.entity_count,
                    "loaded_chunks": w.loaded_chunks,
                }
                for w in snapshot.worlds
            ],
        }

    @staticmethod
    def for_server_diagnostics(
        snapshot: "ServerSnapshot",
        recent_action_count: int,
    ) -> dict[str, Any]:
        ctx = ContextBuilder.for_tps_recovery(snapshot)
        ctx["recent_agent_actions"] = recent_action_count
        ctx["uptime_seconds"] = snapshot.uptime_seconds
        return ctx

    @staticmethod
    def for_player_interaction(
        event_type: str,
        player_name: str,
        player_uuid: str,
        is_new_player: bool,
        days_since_last_seen: float | None,
    ) -> dict[str, Any]:
        return {
            "event_type": event_type,
            "player": {
                "uuid": player_uuid,
                "name": player_name,
                "is_new": is_new_player,
                "days_since_last_seen": round(days_since_last_seen, 1) if days_since_last_seen else None,
            },
        }
