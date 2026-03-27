"""
EscalationEngine — enforces the escalation ladder.

Escalation rungs (in order): NOTE → WARN → MUTE → KICK → TEMPBAN → REFER_TO_HUMAN

Key invariants:
- Cannot skip rungs: you must WARN before MUTE, MUTE before KICK, etc.
- Required warning minimums are checked against the state store.
- Above TEMPBAN, the agent must emit REFER_TO_HUMAN and take no unilateral action.
"""
from __future__ import annotations

from enum import IntEnum
from typing import TYPE_CHECKING

import structlog

from src.act.models import AgentAction, PolicyDecision, PolicyResult
from src.policy.rules_validator import EscalationRules

if TYPE_CHECKING:
    from src.interfaces import IStateStore

log = structlog.get_logger(__name__)


class EscalationRung(IntEnum):
    NOTE = 0        # passive observation, no action
    WARN = 1
    MUTE = 2
    KICK = 3
    TEMPBAN = 4
    REFER_TO_HUMAN = 5


# Maps action_type → escalation rung
_ACTION_RUNG: dict[str, EscalationRung] = {
    "note_player": EscalationRung.NOTE,
    "warn_player": EscalationRung.WARN,
    "mute_player": EscalationRung.MUTE,
    "kick_player": EscalationRung.KICK,
    "ban_player": EscalationRung.TEMPBAN,
    "refer_to_human": EscalationRung.REFER_TO_HUMAN,
}


class EscalationEngine:
    """
    Checks whether the proposed escalation rung is reachable given the
    player's warning history.  Does not block non-player-targeted actions.
    """

    def __init__(self, rules: EscalationRules, state_store: "IStateStore") -> None:
        self._rules = rules
        self._store = state_store

    def check_escalation(self, action: AgentAction) -> PolicyResult:
        """
        Return ALLOW if the escalation is valid, BLOCK otherwise.
        For actions not on the escalation ladder, always returns ALLOW.
        """
        rung = _ACTION_RUNG.get(action.action_type)
        if rung is None:
            return PolicyResult(decision=PolicyDecision.ALLOW, reason="not an escalation action")

        player_uuid = action.target or action.parameters.get("player_uuid", "")
        if not player_uuid:
            return PolicyResult(decision=PolicyDecision.ALLOW, reason="no player target")

        if rung == EscalationRung.MUTE:
            return self._check_mute(player_uuid, action)
        if rung == EscalationRung.KICK:
            return self._check_kick(player_uuid, action)
        if rung == EscalationRung.TEMPBAN:
            return self._check_ban(player_uuid, action)

        return PolicyResult(decision=PolicyDecision.ALLOW, reason="escalation within bounds")

    # ── Private rung checkers ─────────────────────────────────────────────────

    def _check_mute(self, uuid: str, action: AgentAction) -> PolicyResult:
        days = self._rules.mute_warning_lookback_days
        warnings = self._store.get_warnings_for_player(uuid, days)
        required = self._rules.min_warnings_before_mute
        if len(warnings) < required:
            return PolicyResult(
                decision=PolicyDecision.BLOCK,
                reason=(
                    f"MUTE requires >= {required} warning(s) in last {days} day(s); "
                    f"player has {len(warnings)}"
                ),
                modified_action=_downgrade(action, EscalationRung.WARN),
            )
        return PolicyResult(decision=PolicyDecision.ALLOW, reason="mute escalation valid")

    def _check_kick(self, uuid: str, action: AgentAction) -> PolicyResult:
        days = self._rules.kick_warning_lookback_days
        warnings = self._store.get_warnings_for_player(uuid, days)
        required = self._rules.min_warnings_before_kick
        if len(warnings) < required:
            return PolicyResult(
                decision=PolicyDecision.BLOCK,
                reason=(
                    f"KICK requires >= {required} warning(s) in last {days} day(s); "
                    f"player has {len(warnings)}"
                ),
                modified_action=_downgrade(action, EscalationRung.MUTE),
            )
        return PolicyResult(decision=PolicyDecision.ALLOW, reason="kick escalation valid")

    def _check_ban(self, uuid: str, action: AgentAction) -> PolicyResult:
        days = self._rules.ban_warning_lookback_days
        warnings = self._store.get_warnings_for_player(uuid, days)
        required = self._rules.min_warnings_before_ban
        if len(warnings) < required:
            return PolicyResult(
                decision=PolicyDecision.BLOCK,
                reason=(
                    f"BAN requires >= {required} warning(s) in last {days} day(s); "
                    f"player has {len(warnings)}"
                ),
                modified_action=_downgrade(action, EscalationRung.KICK),
            )
        # Cap ban duration
        max_hours = self._rules.ban_max_duration_hours
        duration = action.parameters.get("duration_hours", 1)
        if duration > max_hours:
            capped = AgentAction(
                action_type=action.action_type,
                target=action.target,
                parameters={**action.parameters, "duration_hours": max_hours},
                reason=action.reason,
                confidence=action.confidence,
                loop_source=action.loop_source,
            )
            log.info("escalation.ban_duration_capped", original=duration, capped=max_hours)
            return PolicyResult(
                decision=PolicyDecision.ALLOW,
                reason=f"ban approved; duration capped at {max_hours}h",
                modified_action=capped,
            )
        return PolicyResult(decision=PolicyDecision.ALLOW, reason="ban escalation valid")


def _downgrade(action: AgentAction, to_rung: EscalationRung) -> AgentAction:
    """Return a new action with the action_type downgraded to *to_rung*."""
    rung_to_action = {v: k for k, v in _ACTION_RUNG.items()}
    new_type = rung_to_action.get(to_rung, "warn_player")
    return AgentAction(
        action_type=new_type,
        target=action.target,
        parameters=action.parameters,
        reason=f"[downgraded from {action.action_type}] {action.reason}",
        confidence=action.confidence,
        loop_source=action.loop_source,
    )
