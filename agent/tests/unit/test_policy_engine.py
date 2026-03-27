"""
tests/unit/test_policy_engine.py — Tests for PolicyEngine hard rules.
"""
from __future__ import annotations

import pytest

from src.act.models import AgentAction, PolicyDecision
from src.policy.policy_engine import PolicyEngine
from src.policy.rules_validator import RulesSchema, load_rules


def _make_rules(
    forbidden_actions: list[str] | None = None,
    forbidden_commands: list[str] | None = None,
    protected_players: list[str] | None = None,
) -> RulesSchema:
    from src.policy.rules_validator import (
        CooldownRules,
        EscalationRules,
        ModerationRules,
        RateLimitRules,
        RecoveryRules,
    )
    return RulesSchema(
        forbidden_actions=forbidden_actions or ["op_player", "stop_server"],
        forbidden_commands=forbidden_commands or ["op", "stop"],
        rate_limits=RateLimitRules(global_max_actions_per_minute=15, per_type={}),
        cooldowns=CooldownRules(
            kick_same_player=300,
            warn_same_player=60,
            ban_same_player=3600,
            mute_same_player=300,
            broadcast_same_message=120,
        ),
        escalation=EscalationRules(
            min_warnings_before_mute=1,
            min_warnings_before_kick=2,
            min_warnings_before_ban=3,
            ban_requires_confirmation=True,
            ban_max_duration_hours=24,
            mute_warning_lookback_days=1.0,
            kick_warning_lookback_days=1.0,
            ban_warning_lookback_days=7.0,
        ),
        moderation=ModerationRules(
            chat_llm_confidence_threshold=0.7,
            grief_auto_threshold=50.0,
            grief_llm_threshold=25.0,
            max_chat_warnings_before_mute=3,
            mute_duration_minutes=5,
        ),
        recovery=RecoveryRules(
            tps_degraded=18.0,
            tps_stressed=15.0,
            tps_critical=10.0,
            max_entities_per_world=5000,
            max_loaded_chunks=10000,
            entity_overflow_escalation_seconds=60,
            tps_stressed_escalation_seconds=60,
        ),
        protected_players=protected_players or [],
        safe_mode_triggers=[],
    )


def _action(action_type: str, target: str | None = None, **params) -> AgentAction:
    return AgentAction(action_type=action_type, target=target, parameters=params)


# ── Tests ─────────────────────────────────────────────────────────────────────

def test_forbidden_action_type_is_blocked() -> None:
    engine = PolicyEngine(_make_rules(forbidden_actions=["op_player"]))
    result = engine.check(_action("op_player", target="some-uuid"))
    assert result.decision == PolicyDecision.BLOCK
    assert "forbidden" in result.reason.lower()


def test_allowed_action_type_passes() -> None:
    engine = PolicyEngine(_make_rules())
    result = engine.check(_action("kick_player", target="some-uuid"))
    assert result.decision == PolicyDecision.ALLOW


def test_forbidden_command_is_blocked() -> None:
    engine = PolicyEngine(_make_rules(forbidden_commands=["op"]))
    result = engine.check(_action("execute_command", target="op TestPlayer"))
    assert result.decision == PolicyDecision.BLOCK


def test_forbidden_command_case_insensitive() -> None:
    engine = PolicyEngine(_make_rules(forbidden_commands=["stop"]))
    result = engine.check(_action("execute_command", target="STOP"))
    assert result.decision == PolicyDecision.BLOCK


def test_safe_command_is_allowed() -> None:
    engine = PolicyEngine(_make_rules(forbidden_commands=["op"]))
    result = engine.check(_action("execute_command", target="say Hello everyone"))
    assert result.decision == PolicyDecision.ALLOW


def test_protected_player_kick_is_blocked() -> None:
    engine = PolicyEngine(_make_rules(protected_players=["admin-uuid"]))
    result = engine.check(_action("kick_player", target="admin-uuid"))
    assert result.decision == PolicyDecision.BLOCK
    assert "protected" in result.reason.lower()


def test_protected_player_warn_is_blocked() -> None:
    engine = PolicyEngine(_make_rules(protected_players=["owner-uuid"]))
    result = engine.check(_action("warn_player", target="owner-uuid"))
    assert result.decision == PolicyDecision.BLOCK


def test_non_player_action_on_protected_uuid_is_allowed() -> None:
    """execute_command is not blocked even if target happens to match a protected UUID."""
    engine = PolicyEngine(_make_rules(protected_players=["admin-uuid"]))
    result = engine.check(_action("execute_command", target="say hi"))
    assert result.decision == PolicyDecision.ALLOW


def test_add_protected_player_at_runtime() -> None:
    engine = PolicyEngine(_make_rules())
    engine.add_protected_player("runtime-op-uuid")
    result = engine.check(_action("kick_player", target="runtime-op-uuid"))
    assert result.decision == PolicyDecision.BLOCK


def test_rules_loaded_from_file(tmp_path) -> None:
    """Integration check: load actual rules.yml and construct PolicyEngine."""
    import shutil
    from pathlib import Path
    src = Path(__file__).parent.parent.parent / "config" / "rules.yml"
    dst = tmp_path / "rules.yml"
    shutil.copy(src, dst)
    rules = load_rules(dst)
    engine = PolicyEngine(rules)
    result = engine.check(_action("op_player"))
    assert result.decision == PolicyDecision.BLOCK
