"""
tests/unit/test_response_parser.py — Tests for ResponseParser.
"""
from __future__ import annotations

import pytest

from src.client.response_parser import ResponseParser


# ── Ping ──────────────────────────────────────────────────────────────────────

def test_ping_parses_valid() -> None:
    data = {"status": "ok", "version": "1.0.0"}
    result = ResponseParser.ping(data)
    assert result.status == "ok"
    assert result.version == "1.0.0"


def test_ping_missing_field_raises() -> None:
    with pytest.raises(ValueError, match="status"):
        ResponseParser.ping({"version": "1.0.0"})


# ── Health ────────────────────────────────────────────────────────────────────

def test_health_parses_valid() -> None:
    data = {
        "status": "ok",
        "tps": 19.8,
        "online_players": 5,
        "max_players": 20,
        "uptime_seconds": 7200,
    }
    result = ResponseParser.health(data)
    assert result.tps == 19.8
    assert result.online_players == 5


def test_health_missing_tps_raises() -> None:
    with pytest.raises(ValueError, match="tps"):
        ResponseParser.health(
            {"status": "ok", "online_players": 1, "max_players": 20, "uptime_seconds": 0}
        )


# ── Server status ─────────────────────────────────────────────────────────────

def test_server_status_parses_all_fields() -> None:
    data = {
        "server_name": "MyServer",
        "version": "1.20.4",
        "online_players": 3,
        "max_players": 20,
        "tps_1m": 20.0,
        "tps_5m": 19.5,
        "tps_15m": 18.9,
        "uptime_seconds": 3600,
        "memory_used_mb": 2048,
        "memory_max_mb": 8192,
    }
    result = ResponseParser.server_status(data)
    assert result.server_name == "MyServer"
    assert result.tps_1m == 20.0


# ── Player list ───────────────────────────────────────────────────────────────

def test_player_list_empty() -> None:
    data = {"count": 0, "players": []}
    result = ResponseParser.player_list(data)
    assert result.count == 0
    assert result.players == []


def test_player_list_one_player() -> None:
    data = {
        "count": 1,
        "players": [
            {
                "uuid": "abc-123",
                "name": "Alice",
                "world": "world",
                "latency_ms": 30,
                "game_mode": "survival",
            }
        ],
    }
    result = ResponseParser.player_list(data)
    assert result.count == 1
    assert result.players[0].name == "Alice"


# ── Command result ────────────────────────────────────────────────────────────

def test_command_result_success() -> None:
    data = {"success": True, "output": "Done", "exit_code": 0}
    result = ResponseParser.command_result(data)
    assert result.success is True
    assert result.output == "Done"


def test_command_result_non_bool_raises() -> None:
    with pytest.raises(ValueError, match="bool"):
        ResponseParser.command_result({"success": 1, "output": "", "exit_code": 0})


# ── Mutation result ───────────────────────────────────────────────────────────

def test_mutation_result_success() -> None:
    data = {"success": True, "message": "Player kicked"}
    result = ResponseParser.mutation_result(data)
    assert result.success is True
    assert result.message == "Player kicked"


# ── World list ────────────────────────────────────────────────────────────────

def test_world_list_with_worlds() -> None:
    data = {
        "worlds": [
            {
                "name": "world",
                "environment": "normal",
                "loaded_chunks": 500,
                "entity_count": 200,
                "players_in_world": 2,
            }
        ]
    }
    result = ResponseParser.world_list(data)
    assert len(result.worlds) == 1
    assert result.worlds[0].name == "world"


# ── Catalog ───────────────────────────────────────────────────────────────────

def test_catalog_parses_tools() -> None:
    data = {
        "tools": [
            {
                "name": "kick_player",
                "description": "Kick a player",
                "parameters": {"player_uuid": "string"},
            }
        ]
    }
    result = ResponseParser.catalog(data)
    assert result.tools[0].name == "kick_player"
