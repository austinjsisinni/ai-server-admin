"""
Async HTTP client for the mcp-ai-tooling plugin REST API.
All methods return typed response models via ResponseParser.
All exceptions from httpx are translated to ApiError.
"""
from __future__ import annotations

import asyncio
from typing import Any, AsyncIterator

import httpx
import structlog

from src.client.models import (
    CatalogResponse,
    CommandResult,
    HealthResponse,
    MutationResult,
    PingResponse,
    PlayerListResponse,
    ServerStatusResponse,
    WorldListResponse,
)
from src.client.response_parser import ApiError, ApiErrorKind, ResponseParser
from src.events.models import Priority, ServerEvent
from src.interfaces import IMcpClient

log = structlog.get_logger(__name__)

_DEFAULT_TIMEOUT = 10.0
_SSE_RECONNECT_DELAY = 5.0


class McpClient(IMcpClient):
    """
    httpx-backed implementation.  Create one instance and share it across loops.

    The caller is responsible for lifecycle management:
        async with McpClient.from_config(cfg) as client: ...
    """

    def __init__(self, base_url: str, token: str, timeout: float = _DEFAULT_TIMEOUT) -> None:
        self._base = base_url.rstrip("/")
        self._token = token
        self._timeout = timeout
        self._client: httpx.AsyncClient | None = None

    # ── Context manager ───────────────────────────────────────────────────────

    async def __aenter__(self) -> "McpClient":
        self._client = httpx.AsyncClient(
            base_url=self._base,
            headers={"Authorization": f"Bearer {self._token}"},
            timeout=self._timeout,
        )
        return self

    async def __aexit__(self, *_: Any) -> None:
        if self._client:
            await self._client.aclose()

    @classmethod
    def from_config(cls, cfg: dict[str, Any]) -> "McpClient":
        mcp = cfg["mcp"]
        return cls(
            base_url=mcp["base_url"],
            token=mcp["token"],
            timeout=float(mcp.get("timeout", _DEFAULT_TIMEOUT)),
        )

    # ── IMcpClient implementation ─────────────────────────────────────────────

    async def ping(self) -> PingResponse:
        data = await self._get("/api/v1/ping")
        return ResponseParser.ping(data)

    async def health(self) -> HealthResponse:
        data = await self._get("/api/v1/health")
        return ResponseParser.health(data)

    async def server_status(self) -> ServerStatusResponse:
        data = await self._get("/api/v1/server/status")
        return ResponseParser.server_status(data)

    async def server_players(self) -> PlayerListResponse:
        data = await self._get("/api/v1/server/players")
        return ResponseParser.player_list(data)

    async def list_worlds(self) -> WorldListResponse:
        data = await self._get("/api/v1/server/worlds")
        return ResponseParser.world_list(data)

    async def catalog(self) -> CatalogResponse:
        data = await self._get("/api/v1/catalog")
        return ResponseParser.catalog(data)

    async def execute_command(self, command: str) -> CommandResult:
        data = await self._post("/api/v1/execute", {"command": command})
        return ResponseParser.command_result(data)

    async def mutate(self, tool_name: str, parameters: dict[str, Any]) -> MutationResult:
        data = await self._post(f"/api/v1/mutate/{tool_name}", parameters)
        return ResponseParser.mutation_result(data)

    async def open_sse_stream(self) -> AsyncIterator[ServerEvent]:  # type: ignore[override]
        return self._sse_iter()

    async def _sse_iter(self) -> AsyncIterator[ServerEvent]:
        """Yield ServerEvents from the SSE stream.  Reconnects on disconnect."""
        while True:
            try:
                async with self._raw_client().stream(
                    "GET", "/api/v1/events"
                ) as response:
                    response.raise_for_status()
                    async for line in response.aiter_lines():
                        event = _parse_sse_line(line)
                        if event:
                            yield event
            except (httpx.HTTPError, httpx.StreamError) as exc:
                log.warning("sse.disconnected", error=str(exc), reconnect_in=_SSE_RECONNECT_DELAY)
                await asyncio.sleep(_SSE_RECONNECT_DELAY)

    # ── Private helpers ───────────────────────────────────────────────────────

    def _raw_client(self) -> httpx.AsyncClient:
        if self._client is None:
            raise RuntimeError("McpClient not entered — use 'async with' or __aenter__")
        return self._client

    async def _get(self, path: str) -> dict[str, Any]:
        try:
            resp = await self._raw_client().get(path)
            resp.raise_for_status()
            return resp.json()
        except httpx.HTTPStatusError as exc:
            _log_http_error(exc)
            raise ApiError(
                kind=ApiErrorKind.HTTP_ERROR,
                message=str(exc),
                status_code=exc.response.status_code,
            ) from exc
        except httpx.TimeoutException as exc:
            raise ApiError(kind=ApiErrorKind.TIMEOUT, message=str(exc)) from exc
        except httpx.RequestError as exc:
            raise ApiError(kind=ApiErrorKind.NETWORK_ERROR, message=str(exc)) from exc

    async def _post(self, path: str, body: dict[str, Any]) -> dict[str, Any]:
        try:
            resp = await self._raw_client().post(path, json=body)
            resp.raise_for_status()
            return resp.json()
        except httpx.HTTPStatusError as exc:
            _log_http_error(exc)
            raise ApiError(
                kind=ApiErrorKind.HTTP_ERROR,
                message=str(exc),
                status_code=exc.response.status_code,
            ) from exc
        except httpx.TimeoutException as exc:
            raise ApiError(kind=ApiErrorKind.TIMEOUT, message=str(exc)) from exc
        except httpx.RequestError as exc:
            raise ApiError(kind=ApiErrorKind.NETWORK_ERROR, message=str(exc)) from exc


# ── SSE parsing ───────────────────────────────────────────────────────────────

import json
import time


def _parse_sse_line(line: str) -> ServerEvent | None:
    """
    Parse a single SSE data line into a ServerEvent.
    Returns None for comment lines, empty lines, or parse failures.
    """
    line = line.strip()
    if not line or line.startswith(":"):
        return None
    if line.startswith("data:"):
        raw = line[5:].strip()
        try:
            payload = json.loads(raw)
        except json.JSONDecodeError:
            log.warning("sse.parse_error", raw=raw[:200])
            return None

        event_type = payload.get("type", "unknown")
        priority = _infer_priority(event_type)
        return ServerEvent(
            event_type=event_type,
            priority=priority,
            payload=payload,
            source="sse",
            timestamp=float(payload.get("timestamp", time.time())),
            sequence_id=payload.get("id"),
        )
    return None


def _infer_priority(event_type: str) -> Priority:
    if event_type in ("block_break", "explosion", "grief_detected"):
        return Priority.HIGH
    if event_type in ("player_join", "player_leave", "chat"):
        return Priority.NORMAL
    return Priority.LOW


def _log_http_error(exc: httpx.HTTPStatusError) -> None:
    log.warning(
        "mcp_client.http_error",
        status=exc.response.status_code,
        url=str(exc.request.url),
    )
