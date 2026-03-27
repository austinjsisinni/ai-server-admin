"""
ResponseParser — converts raw JSON dicts from the MCP plugin REST API
into typed dataclasses.  All errors are surfaced via ApiError.

Design rule: Never raises on an HTTP error code — callers receive an
ApiError dataclass so they can decide how to handle it.
"""
from __future__ import annotations

from dataclasses import dataclass
from enum import Enum
from typing import Any, TypeVar

from src.client.models import (
    AuditEntry,
    AuditLogResponse,
    CatalogResponse,
    CommandResult,
    EntityInfo,
    EntityListResponse,
    HealthResponse,
    MutationResult,
    OnlinePlayer,
    PingResponse,
    PlayerListResponse,
    PlayerWarning,
    PlayerWarningsResponse,
    ServerStatusResponse,
    SnapshotInfo,
    ToolEntry,
    WorldInfo,
    WorldListResponse,
)

T = TypeVar("T")


class ApiErrorKind(Enum):
    HTTP_ERROR = "http_error"
    PARSE_ERROR = "parse_error"
    NETWORK_ERROR = "network_error"
    TIMEOUT = "timeout"
    AUTH_ERROR = "auth_error"


@dataclass(frozen=True)
class ApiError(Exception):
    kind: ApiErrorKind
    message: str
    status_code: int | None = None
    raw: Any = None


class ResponseParser:
    """
    Stateless parser.  Each method takes the JSON dict (already decoded)
    and returns either a typed model or raises ValueError with a clear message.

    Callers that want a Result-style API should wrap calls in _parse_safe().
    """

    # ── Ping ──────────────────────────────────────────────────────────────────

    @staticmethod
    def ping(data: dict[str, Any]) -> PingResponse:
        return PingResponse(
            status=_req_str(data, "status"),
            version=_req_str(data, "version"),
        )

    # ── Health ────────────────────────────────────────────────────────────────

    @staticmethod
    def health(data: dict[str, Any]) -> HealthResponse:
        return HealthResponse(
            status=_req_str(data, "status"),
            tps=_req_float(data, "tps"),
            online_players=_req_int(data, "online_players"),
            max_players=_req_int(data, "max_players"),
            uptime_seconds=_req_int(data, "uptime_seconds"),
        )

    # ── Server status ─────────────────────────────────────────────────────────

    @staticmethod
    def server_status(data: dict[str, Any]) -> ServerStatusResponse:
        return ServerStatusResponse(
            server_name=_req_str(data, "server_name"),
            version=_req_str(data, "version"),
            online_players=_req_int(data, "online_players"),
            max_players=_req_int(data, "max_players"),
            tps_1m=_req_float(data, "tps_1m"),
            tps_5m=_req_float(data, "tps_5m"),
            tps_15m=_req_float(data, "tps_15m"),
            uptime_seconds=_req_int(data, "uptime_seconds"),
            memory_used_mb=_req_int(data, "memory_used_mb"),
            memory_max_mb=_req_int(data, "memory_max_mb"),
        )

    # ── Player list ───────────────────────────────────────────────────────────

    @staticmethod
    def player_list(data: dict[str, Any]) -> PlayerListResponse:
        raw_players = _req_list(data, "players")
        players = [
            OnlinePlayer(
                uuid=_req_str(p, "uuid"),
                name=_req_str(p, "name"),
                world=_req_str(p, "world"),
                latency_ms=_req_int(p, "latency_ms"),
                game_mode=_req_str(p, "game_mode"),
            )
            for p in raw_players
        ]
        return PlayerListResponse(
            count=_req_int(data, "count"),
            players=players,
        )

    # ── World list ────────────────────────────────────────────────────────────

    @staticmethod
    def world_list(data: dict[str, Any]) -> WorldListResponse:
        raw_worlds = _req_list(data, "worlds")
        worlds = [
            WorldInfo(
                name=_req_str(w, "name"),
                environment=_req_str(w, "environment"),
                loaded_chunks=_req_int(w, "loaded_chunks"),
                entity_count=_req_int(w, "entity_count"),
                players_in_world=_req_int(w, "players_in_world"),
            )
            for w in raw_worlds
        ]
        return WorldListResponse(worlds=worlds)

    # ── Catalog ───────────────────────────────────────────────────────────────

    @staticmethod
    def catalog(data: dict[str, Any]) -> CatalogResponse:
        raw_tools = _req_list(data, "tools")
        tools = [
            ToolEntry(
                name=_req_str(t, "name"),
                description=_req_str(t, "description"),
                parameters=t.get("parameters", {}),
            )
            for t in raw_tools
        ]
        return CatalogResponse(tools=tools)

    # ── Command result ────────────────────────────────────────────────────────

    @staticmethod
    def command_result(data: dict[str, Any]) -> CommandResult:
        return CommandResult(
            success=_req_bool(data, "success"),
            output=_req_str(data, "output"),
            exit_code=_req_int(data, "exit_code"),
        )

    # ── Mutation result ───────────────────────────────────────────────────────

    @staticmethod
    def mutation_result(data: dict[str, Any]) -> MutationResult:
        return MutationResult(
            success=_req_bool(data, "success"),
            message=_req_str(data, "message"),
        )

    # ── Entity list ───────────────────────────────────────────────────────────

    @staticmethod
    def entity_list(data: dict[str, Any]) -> EntityListResponse:
        raw = _req_list(data, "entities")
        entities = [
            EntityInfo(
                type=_req_str(e, "type"),
                count=_req_int(e, "count"),
                world=_req_str(e, "world"),
            )
            for e in raw
        ]
        return EntityListResponse(entities=entities)

    # ── Snapshot info ─────────────────────────────────────────────────────────

    @staticmethod
    def snapshot_info(data: dict[str, Any]) -> SnapshotInfo:
        return SnapshotInfo(
            snapshot_id=_req_str(data, "snapshot_id"),
            created_at=_req_str(data, "created_at"),
            world=_req_str(data, "world"),
            size_bytes=_req_int(data, "size_bytes"),
        )

    # ── Audit log ─────────────────────────────────────────────────────────────

    @staticmethod
    def audit_log(data: dict[str, Any]) -> AuditLogResponse:
        raw = _req_list(data, "entries")
        entries = [
            AuditEntry(
                id=_req_str(e, "id"),
                timestamp=_req_str(e, "timestamp"),
                action=_req_str(e, "action"),
                actor=_req_str(e, "actor"),
                target=e.get("target"),
                result=_req_str(e, "result"),
                detail=_req_str(e, "detail"),
            )
            for e in raw
        ]
        return AuditLogResponse(entries=entries)

    # ── Player warnings ───────────────────────────────────────────────────────

    @staticmethod
    def player_warnings(data: dict[str, Any]) -> PlayerWarningsResponse:
        raw = _req_list(data, "warnings")
        warnings = [
            PlayerWarning(
                id=_req_str(w, "id"),
                timestamp=_req_str(w, "timestamp"),
                reason=_req_str(w, "reason"),
                issued_by=_req_str(w, "issued_by"),
            )
            for w in raw
        ]
        return PlayerWarningsResponse(
            uuid=_req_str(data, "uuid"),
            name=_req_str(data, "name"),
            warnings=warnings,
        )


# ── Private helpers ───────────────────────────────────────────────────────────

def _req_str(d: dict[str, Any], key: str) -> str:
    val = d.get(key)
    if val is None:
        raise ValueError(f"Missing required string field: '{key}'")
    return str(val)


def _req_int(d: dict[str, Any], key: str) -> int:
    val = d.get(key)
    if val is None:
        raise ValueError(f"Missing required int field: '{key}'")
    try:
        return int(val)
    except (TypeError, ValueError) as exc:
        raise ValueError(f"Field '{key}' is not an int: {val!r}") from exc


def _req_float(d: dict[str, Any], key: str) -> float:
    val = d.get(key)
    if val is None:
        raise ValueError(f"Missing required float field: '{key}'")
    try:
        return float(val)
    except (TypeError, ValueError) as exc:
        raise ValueError(f"Field '{key}' is not a float: {val!r}") from exc


def _req_bool(d: dict[str, Any], key: str) -> bool:
    val = d.get(key)
    if val is None:
        raise ValueError(f"Missing required bool field: '{key}'")
    if not isinstance(val, bool):
        raise ValueError(f"Field '{key}' is not a bool: {val!r}")
    return val


def _req_list(d: dict[str, Any], key: str) -> list[Any]:
    val = d.get(key)
    if val is None:
        raise ValueError(f"Missing required list field: '{key}'")
    if not isinstance(val, list):
        raise ValueError(f"Field '{key}' is not a list: {val!r}")
    return val
