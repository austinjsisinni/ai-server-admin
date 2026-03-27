"""
PolicyEngine — enforces the hard rules from rules.yml.
Returns a PolicyResult without side effects.
"""
from __future__ import annotations

import re
from typing import TYPE_CHECKING

import structlog

from src.act.models import AgentAction, PolicyDecision, PolicyResult
from src.interfaces import IPolicyEngine
from src.policy.rules_validator import RulesSchema

if TYPE_CHECKING:
    pass

log = structlog.get_logger(__name__)


class PolicyEngine(IPolicyEngine):
    """
    Checks an AgentAction against the hard rules in RulesSchema.

    Rules applied in order:
      1. Forbidden action types (always block, no exception)
      2. Forbidden command patterns (for execute_command actions)
      3. Protected player check (for player-targeting actions)
    """

    def __init__(self, rules: RulesSchema, protected_ops: list[str] | None = None) -> None:
        self._rules = rules
        # Runtime-built set of protected UUIDs (ops are added at startup)
        self._protected: set[str] = set(rules.protected_players)
        if protected_ops:
            self._protected.update(protected_ops)
        # Pre-compile forbidden command patterns
        self._forbidden_cmd_re = [
            re.compile(p, re.IGNORECASE) for p in rules.forbidden_commands
        ]

    def add_protected_player(self, uuid_or_name: str) -> None:
        """Register an op or server owner as protected at runtime."""
        self._protected.add(uuid_or_name)

    def check(self, action: AgentAction) -> PolicyResult:
        # 1. Forbidden action types
        if action.action_type in self._rules.forbidden_actions:
            reason = f"Action '{action.action_type}' is unconditionally forbidden"
            log.warning("policy.blocked", action_type=action.action_type, reason=reason)
            return PolicyResult(decision=PolicyDecision.BLOCK, reason=reason)

        # 2. Forbidden command patterns (only for execute_command)
        if action.action_type == "execute_command":
            cmd = action.target or action.parameters.get("command", "")
            for pattern in self._forbidden_cmd_re:
                if pattern.search(cmd):
                    reason = f"Command matches forbidden pattern '{pattern.pattern}'"
                    log.warning("policy.blocked_command", command=cmd, pattern=pattern.pattern)
                    return PolicyResult(decision=PolicyDecision.BLOCK, reason=reason)

        # 3. Protected players
        target = action.target or action.parameters.get("player_uuid", "")
        if target and target in self._protected:
            if action.action_type in ("kick_player", "ban_player", "mute_player", "warn_player"):
                reason = f"Player '{target}' is protected"
                log.warning("policy.protected_player", target=target, action=action.action_type)
                return PolicyResult(decision=PolicyDecision.BLOCK, reason=reason)

        return PolicyResult(decision=PolicyDecision.ALLOW, reason="passes all policy checks")
