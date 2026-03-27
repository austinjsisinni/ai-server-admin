"""
Response model dataclasses for every MCP plugin REST endpoint.
All fields are typed; optional fields use Optional[T] with None default.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any


# ── /api/v1/ping ──────────────────────────────────────────────────────────────

@dataclass(frozen=True)
class PingResponse:
    status: str           # "ok"
    version: str


# ── /api/v1/health ────────────────────────────────────────────────────────────

@dataclass(frozen=True)
class HealthResponse:
    status: str           # "ok" | "degraded" | "critical"
    tps: float
    online_players: int
    max_players: int
    uptime_seconds: int


# ── /api/v1/server/status ─────────────────────────────────────────────────────

@dataclass(frozen=True)
class ServerStatusResponse:
    server_name: str
    version: str
    online_players: int
    max_players: int
    tps_1m: float
    tps_5m: float
    tps_15m: float
    uptime_seconds: int
    memory_used_mb: int
    memory_max_mb: int


# ── /api/v1/server/players ────────────────────────────────────────────────────

@dataclass(frozen=True)
class OnlinePlayer:
    uuid: str
    name: str
    world: str
    latency_ms: int
    game_mode: str          # "survival" | "creative" | "adventure" | "spectator"


@dataclass(frozen=True)
class PlayerListResponse:
    count: int
    players: list[OnlinePlayer]

    def __post_init__(self) -> None:
        # dataclass frozen + list: replace the list field with a tuple-like
        # approach by keeping it as list (lists are standard in JSON payloads)
        object.__setattr__(self, "players", list(self.players))


# ── /api/v1/server/worlds ─────────────────────────────────────────────────────

@dataclass(frozen=True)
class WorldInfo:
    name: str
    environment: str        # "normal" | "nether" | "the_end"
    loaded_chunks: int
    entity_count: int
    players_in_world: int


@dataclass(frozen=True)
class WorldListResponse:
    worlds: list[WorldInfo]

    def __post_init__(self) -> None:
        object.__setattr__(self, "worlds", list(self.worlds))


# ── /api/v1/catalog ───────────────────────────────────────────────────────────

@dataclass(frozen=True)
class ToolEntry:
    name: str
    description: str
    parameters: dict[str, Any]


@dataclass(frozen=True)
class CatalogResponse:
    tools: list[ToolEntry]

    def __post_init__(self) -> None:
        object.__setattr__(self, "tools", list(self.tools))


# ── /api/v1/execute (POST) ────────────────────────────────────────────────────

@dataclass(frozen=True)
class CommandResult:
    success: bool
    output: str
    exit_code: int


# ── /api/v1/mutate/* (POST) ───────────────────────────────────────────────────

@dataclass(frozen=True)
class MutationResult:
    success: bool
    message: str


# ── /api/v1/server/entities ───────────────────────────────────────────────────

@dataclass(frozen=True)
class EntityInfo:
    type: str
    count: int
    world: str


@dataclass(frozen=True)
class EntityListResponse:
    entities: list[EntityInfo]

    def __post_init__(self) -> None:
        object.__setattr__(self, "entities", list(self.entities))


# ── /api/v1/snapshot ─────────────────────────────────────────────────────────

@dataclass(frozen=True)
class SnapshotInfo:
    snapshot_id: str
    created_at: str         # ISO-8601
    world: str
    size_bytes: int


# ── /api/v1/audit ─────────────────────────────────────────────────────────────

@dataclass(frozen=True)
class AuditEntry:
    id: str
    timestamp: str          # ISO-8601
    action: str
    actor: str
    target: str | None
    result: str
    detail: str


@dataclass(frozen=True)
class AuditLogResponse:
    entries: list[AuditEntry]

    def __post_init__(self) -> None:
        object.__setattr__(self, "entries", list(self.entries))


# ── /api/v1/player/{uuid}/warnings ────────────────────────────────────────────

@dataclass(frozen=True)
class PlayerWarning:
    id: str
    timestamp: str          # ISO-8601
    reason: str
    issued_by: str


@dataclass(frozen=True)
class PlayerWarningsResponse:
    uuid: str
    name: str
    warnings: list[PlayerWarning]

    def __post_init__(self) -> None:
        object.__setattr__(self, "warnings", list(self.warnings))
