"""
tests/unit/test_mcp_client.py — unit tests for McpClient and helper functions.
Uses respx to intercept httpx requests without real network calls.
"""
from __future__ import annotations

import json
import time

import pytest
import respx
import httpx

from src.client.mcp_client import McpClient, _parse_sse_line, _infer_priority
from src.client.response_parser import ApiError
from src.events.models import Priority


# ── _infer_priority ────────────────────────────────────────────────────────────

class TestInferPriority:

    def test_block_break_is_high(self) -> None:
        assert _infer_priority("block_break") == Priority.HIGH

    def test_explosion_is_high(self) -> None:
        assert _infer_priority("explosion") == Priority.HIGH

    def test_grief_detected_is_high(self) -> None:
        assert _infer_priority("grief_detected") == Priority.HIGH

    def test_player_join_is_normal(self) -> None:
        assert _infer_priority("player_join") == Priority.NORMAL

    def test_player_leave_is_normal(self) -> None:
        assert _infer_priority("player_leave") == Priority.NORMAL

    def test_chat_is_normal(self) -> None:
        assert _infer_priority("chat") == Priority.NORMAL

    def test_unknown_event_is_low(self) -> None:
        assert _infer_priority("some_unknown_event") == Priority.LOW


# ── _parse_sse_line ────────────────────────────────────────────────────────────

class TestParseSseLine:

    def test_empty_line_returns_none(self) -> None:
        assert _parse_sse_line("") is None

    def test_comment_line_returns_none(self) -> None:
        assert _parse_sse_line(": this is a comment") is None

    def test_non_data_line_returns_none(self) -> None:
        assert _parse_sse_line("event: some_event") is None

    def test_valid_data_line_returns_event(self) -> None:
        payload = {"type": "chat", "message": "hello", "timestamp": 1000.0}
        line = f"data: {json.dumps(payload)}"
        event = _parse_sse_line(line)
        assert event is not None
        assert event.event_type == "chat"
        assert event.priority == Priority.NORMAL
        assert event.source == "sse"
        assert event.timestamp == 1000.0

    def test_invalid_json_returns_none(self) -> None:
        event = _parse_sse_line("data: {not valid json}")
        assert event is None

    def test_sequence_id_parsed(self) -> None:
        payload = {"type": "player_join", "id": "seq-42"}
        event = _parse_sse_line(f"data: {json.dumps(payload)}")
        assert event is not None
        assert event.sequence_id == "seq-42"

    def test_no_timestamp_in_payload_uses_current_time(self) -> None:
        payload = {"type": "chat"}
        before = time.time()
        event = _parse_sse_line(f"data: {json.dumps(payload)}")
        after = time.time()
        assert event is not None
        assert before <= event.timestamp <= after

    def test_whitespace_around_data_stripped(self) -> None:
        payload = {"type": "block_break"}
        # Extra whitespace after "data:"
        event = _parse_sse_line(f"data:   {json.dumps(payload)}  ")
        assert event is not None
        assert event.event_type == "block_break"
        assert event.priority == Priority.HIGH


# ── McpClient HTTP methods ─────────────────────────────────────────────────────

BASE = "http://test-server:8190"


@respx.mock
async def test_ping_calls_correct_endpoint() -> None:
    respx.get(f"{BASE}/api/v1/ping").mock(
        return_value=httpx.Response(200, json={"status": "ok", "version": "1.0.0"})
    )
    async with McpClient(base_url=BASE, token="secret") as client:
        result = await client.ping()
    assert result.status == "ok"
    assert result.version == "1.0.0"


@respx.mock
async def test_health_calls_correct_endpoint() -> None:
    respx.get(f"{BASE}/api/v1/health").mock(
        return_value=httpx.Response(200, json={
            "status": "ok", "tps": 19.5,
            "online_players": 3, "max_players": 20, "uptime_seconds": 1200,
        })
    )
    async with McpClient(base_url=BASE, token="secret") as client:
        result = await client.health()
    assert result.status == "ok"
    assert result.tps == 19.5


@respx.mock
async def test_server_players_returns_list() -> None:
    respx.get(f"{BASE}/api/v1/server/players").mock(
        return_value=httpx.Response(200, json={"count": 0, "players": []})
    )
    async with McpClient(base_url=BASE, token="secret") as client:
        result = await client.server_players()
    assert result.count == 0


@respx.mock
async def test_execute_command_posts_body() -> None:
    respx.post(f"{BASE}/api/v1/execute").mock(
        return_value=httpx.Response(200, json={"success": True, "output": "done", "exit_code": 0})
    )
    async with McpClient(base_url=BASE, token="secret") as client:
        result = await client.execute_command("say Hello")
    assert result.success is True


@respx.mock
async def test_mutate_posts_to_correct_endpoint() -> None:
    respx.post(f"{BASE}/api/v1/mutate/kick_player").mock(
        return_value=httpx.Response(200, json={"success": True, "message": "kicked"})
    )
    async with McpClient(base_url=BASE, token="secret") as client:
        result = await client.mutate("kick_player", {"player_uuid": "abc"})
    assert result.success is True


@respx.mock
async def test_http_error_raises_api_error() -> None:
    respx.get(f"{BASE}/api/v1/ping").mock(
        return_value=httpx.Response(500, json={"error": "server error"})
    )
    async with McpClient(base_url=BASE, token="secret") as client:
        with pytest.raises(ApiError):
            await client.ping()


@respx.mock
async def test_from_config_creates_client() -> None:
    """from_config() reads mcp.base_url and mcp.token."""
    cfg = {"mcp": {"base_url": BASE, "token": "mytoken", "timeout": 15.0}}
    respx.get(f"{BASE}/api/v1/ping").mock(
        return_value=httpx.Response(200, json={"status": "ok", "version": "2.0.0"})
    )
    async with McpClient.from_config(cfg) as client:
        result = await client.ping()
    assert result.version == "2.0.0"


async def test_raw_client_raises_if_not_entered() -> None:
    """Calling a method without using 'async with' raises RuntimeError."""
    client = McpClient(base_url=BASE, token="secret")
    with pytest.raises(RuntimeError, match="not entered"):
        await client.ping()


@respx.mock
async def test_server_status_returns_response() -> None:
    respx.get(f"{BASE}/api/v1/server/status").mock(
        return_value=httpx.Response(200, json={
            "server_name": "Test", "version": "1.20.1",
            "online_players": 2, "max_players": 20,
            "tps_1m": 20.0, "tps_5m": 19.8, "tps_15m": 19.5,
            "uptime_seconds": 1000, "memory_used_mb": 1024, "memory_max_mb": 4096,
        })
    )
    async with McpClient(base_url=BASE, token="secret") as client:
        result = await client.server_status()
    assert result.server_name == "Test"


@respx.mock
async def test_list_worlds_returns_response() -> None:
    respx.get(f"{BASE}/api/v1/server/worlds").mock(
        return_value=httpx.Response(200, json={"worlds": []})
    )
    async with McpClient(base_url=BASE, token="secret") as client:
        result = await client.list_worlds()
    assert result.worlds == []


@respx.mock
async def test_catalog_returns_response() -> None:
    respx.get(f"{BASE}/api/v1/catalog").mock(
        return_value=httpx.Response(200, json={"tools": []})
    )
    async with McpClient(base_url=BASE, token="secret") as client:
        result = await client.catalog()
    assert result.tools == []


@respx.mock
async def test_get_timeout_raises_api_error() -> None:
    respx.get(f"{BASE}/api/v1/ping").mock(side_effect=httpx.TimeoutException("timed out"))
    async with McpClient(base_url=BASE, token="secret") as client:
        with pytest.raises(ApiError) as exc_info:
            await client.ping()
    from src.client.response_parser import ApiErrorKind
    assert exc_info.value.kind == ApiErrorKind.TIMEOUT


@respx.mock
async def test_get_network_error_raises_api_error() -> None:
    respx.get(f"{BASE}/api/v1/ping").mock(side_effect=httpx.ConnectError("refused"))
    async with McpClient(base_url=BASE, token="secret") as client:
        with pytest.raises(ApiError) as exc_info:
            await client.ping()
    from src.client.response_parser import ApiErrorKind
    assert exc_info.value.kind == ApiErrorKind.NETWORK_ERROR


@respx.mock
async def test_post_timeout_raises_api_error() -> None:
    respx.post(f"{BASE}/api/v1/execute").mock(side_effect=httpx.TimeoutException("timed out"))
    async with McpClient(base_url=BASE, token="secret") as client:
        with pytest.raises(ApiError) as exc_info:
            await client.execute_command("stop")
    from src.client.response_parser import ApiErrorKind
    assert exc_info.value.kind == ApiErrorKind.TIMEOUT


@respx.mock
async def test_post_network_error_raises_api_error() -> None:
    respx.post(f"{BASE}/api/v1/execute").mock(side_effect=httpx.ConnectError("refused"))
    async with McpClient(base_url=BASE, token="secret") as client:
        with pytest.raises(ApiError) as exc_info:
            await client.execute_command("stop")
    from src.client.response_parser import ApiErrorKind
    assert exc_info.value.kind == ApiErrorKind.NETWORK_ERROR
