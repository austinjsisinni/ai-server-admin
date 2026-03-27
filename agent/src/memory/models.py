"""
Persistent memory models — PlayerRecord, WarningRecord, AgentActionRecord,
RecoveryEventRecord.  All dataclasses are JSON-serialisable via dataclasses.asdict.
"""
from __future__ import annotations

from dataclasses import dataclass, field


@dataclass
class WarningRecord:
    id: str                 # UUID string
    player_uuid: str
    player_name: str
    reason: str
    issued_by: str          # "agent" | human operator name
    timestamp: float        # Unix epoch seconds
    action_type: str        # "warn" | "mute" | "kick" | "ban"


@dataclass
class PlayerRecord:
    uuid: str
    name: str
    first_seen: float       # Unix epoch seconds
    last_seen: float
    play_seconds: int
    warning_count: int = 0
    is_trusted: bool = False
    trust_score: float = 50.0
    notes: str = ""
    warnings: list[WarningRecord] = field(default_factory=list)


@dataclass
class AgentActionRecord:
    id: str                 # UUID string
    timestamp: float        # Unix epoch seconds
    action_type: str        # e.g. "kick_player", "execute_command"
    target: str | None      # player UUID / world name / None
    detail: str             # human-readable summary
    success: bool
    result_summary: str     # short outcome description
    loop_source: str        # which loop triggered this ("observe", "moderation", …)


@dataclass
class RecoveryEventRecord:
    id: str                 # UUID string
    timestamp: float        # Unix epoch seconds
    tps_at_start: float
    tps_at_end: float | None
    trigger: str            # "tps_degraded" | "tps_stressed" | "tps_critical"
    actions_taken: list[str]
    resolved: bool
    duration_seconds: float | None
