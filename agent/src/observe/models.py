"""
Observe-layer models: snapshots and derived analytics structs.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum


class TpsTrend(Enum):
    STABLE = "stable"
    FALLING = "falling"
    RISING = "rising"


class TpsState(Enum):
    HEALTHY = "healthy"      # ≥ 18.0
    DEGRADED = "degraded"    # 15.0 – 17.99
    STRESSED = "stressed"    # 10.0 – 14.99
    CRITICAL = "critical"    # < 10.0


@dataclass(frozen=True)
class PlayerState:
    uuid: str
    name: str
    world: str
    latency_ms: int
    game_mode: str


@dataclass(frozen=True)
class WorldState:
    name: str
    environment: str
    loaded_chunks: int
    entity_count: int
    players_in_world: int


@dataclass
class ServerSnapshot:
    """
    A point-in-time picture of the server, produced once per observe cycle.
    Fields may be None if the underlying API call failed.
    """
    timestamp: float                            # Unix epoch seconds
    tps_1m: float | None = None
    tps_5m: float | None = None
    tps_15m: float | None = None
    online_player_count: int | None = None
    max_player_count: int | None = None
    memory_used_mb: int | None = None
    memory_max_mb: int | None = None
    uptime_seconds: int | None = None
    players: list[PlayerState] = field(default_factory=list)
    worlds: list[WorldState] = field(default_factory=list)
    tps_state: TpsState | None = None
    tps_trend: TpsTrend | None = None

    @property
    def healthy(self) -> bool:
        """True only when every critical field was successfully gathered."""
        return (
            self.tps_1m is not None
            and self.online_player_count is not None
            and self.tps_state is not None
        )
