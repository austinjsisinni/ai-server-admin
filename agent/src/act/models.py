"""
Action-layer models — AgentAction, CompletedAction, PolicyResult.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum
from typing import Any


class PolicyDecision(Enum):
    ALLOW = "allow"
    BLOCK = "block"


@dataclass
class AgentAction:
    """
    A proposed action returned by the LLM (via structured tool call).
    The action has NOT yet been executed when this object is created.
    """
    action_type: str                    # e.g. "kick_player", "execute_command"
    target: str | None                  # player UUID, world name, raw cmd, etc.
    parameters: dict[str, Any] = field(default_factory=dict)
    reason: str = ""                    # human-readable justification
    confidence: float = 1.0            # LLM confidence 0.0-1.0
    loop_source: str = "unknown"        # which loop proposed this


@dataclass
class PolicyResult:
    decision: PolicyDecision
    reason: str                         # explanation for the decision
    modified_action: AgentAction | None = None  # substituted action if modified


@dataclass
class CompletedAction:
    """
    The result of executing an AgentAction through the full pipeline.
    """
    action: AgentAction
    policy_result: PolicyResult
    success: bool
    output: str                         # raw output text from the plugin
    timestamp: float                    # Unix epoch seconds when completed
    snapshot_id: str | None = None      # pre-execution snapshot, if taken
