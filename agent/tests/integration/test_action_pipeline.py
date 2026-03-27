"""
tests/integration/test_action_pipeline.py — end-to-end action execution tests.

Wires together: PolicyEngine + EscalationEngine + ActionGovernor + ActionExecutor
using MockMcpClient and a temporary StateStore (no real API calls).
"""
from __future__ import annotations

import pytest

from src.act.action_executor import ActionExecutor
from src.act.action_governor import ActionGovernor
from src.act.models import AgentAction, PolicyDecision
from src.policy.escalation import EscalationEngine
from src.policy.policy_engine import PolicyEngine
from src.policy.rules_validator import (
    CooldownRules,
    EscalationRules,
    ModerationRules,
    RateLimitRules,
    RecoveryRules,
    RulesSchema,
)
from tests.conftest import MockMcpClient


# ── Helpers ────────────────────────────────────────────────────────────────────

def _rules(
    forbidden_actions: list[str] | None = None,
    global_limit: int = 15,
    min_warnings_before_kick: int = 0,
) -> RulesSchema:
    return RulesSchema(
        forbidden_actions=forbidden_actions or [],
        forbidden_commands=[],
        rate_limits=RateLimitRules(
            global_max_actions_per_minute=global_limit,
            per_type={},
        ),
        cooldowns=CooldownRules(
            kick_same_player=0,
            warn_same_player=0,
            ban_same_player=0,
            mute_same_player=0,
            broadcast_same_message=0,
        ),
        escalation=EscalationRules(
            min_warnings_before_mute=0,
            min_warnings_before_kick=min_warnings_before_kick,
            min_warnings_before_ban=0,
            ban_requires_confirmation=False,
            ban_max_duration_hours=720,
            mute_warning_lookback_days=7.0,
            kick_warning_lookback_days=7.0,
            ban_warning_lookback_days=30.0,
        ),
        moderation=ModerationRules(
            chat_llm_confidence_threshold=0.7,
            grief_auto_threshold=50.0,
            grief_llm_threshold=25.0,
            max_chat_warnings_before_mute=3,
            mute_duration_minutes=30,
        ),
        recovery=RecoveryRules(
            tps_degraded=18.0,
            tps_stressed=15.0,
            tps_critical=10.0,
            max_entities_per_world=500,
            max_loaded_chunks=5000,
            entity_overflow_escalation_seconds=60,
            tps_stressed_escalation_seconds=60,
        ),
        protected_players=[],
        safe_mode_triggers=["feedback_loop"],
    )


async def _executor(tmp_path, rules: RulesSchema, mcp: MockMcpClient | None = None):
    from src.memory.state_store import StateStore
    store = StateStore(tmp_path)
    await store.load_from_disk()

    if mcp is None:
        mcp = MockMcpClient()

    policy = PolicyEngine(rules=rules)
    escalation = EscalationEngine(rules=rules.escalation, state_store=store)
    governor = ActionGovernor(rate_limits=rules.rate_limits, cooldowns=rules.cooldowns)
    return ActionExecutor(
        client=mcp, policy=policy, escalation=escalation,
        governor=governor, store=store,
    ), store, mcp


# ── Tests ─────────────────────────────────────────────────────────────────────

async def test_valid_action_executes(tmp_path) -> None:
    """A warn action against a normal player should hit the API."""
    exc, store, mcp = await _executor(tmp_path, _rules())
    action = AgentAction(
        action_type="warn_player",
        target="player-uuid-1",
        parameters={"reason": "spam"},
        reason="integration test",
        loop_source="test",
    )
    result = await exc.execute(action)
    assert result.success
    assert mcp.mutate_calls  # mutate was called


async def test_policy_block_prevents_execution(tmp_path) -> None:
    """An action in the forbidden_actions list must be blocked, no API call."""
    rules = _rules(forbidden_actions=["op_player"])
    exc, store, mcp = await _executor(tmp_path, rules)
    action = AgentAction(
        action_type="op_player",
        target="griefer",
        parameters={},
        reason="test",
        loop_source="test",
    )
    result = await exc.execute(action)
    assert not result.success
    assert result.policy_result.decision == PolicyDecision.BLOCK
    assert not mcp.mutate_calls  # API was not called


async def test_governor_block_prevents_execution(tmp_path) -> None:
    """After exhausting the global rate limit, the next action is blocked."""
    rules = _rules(global_limit=2)
    exc, store, mcp = await _executor(tmp_path, rules)
    action = AgentAction(
        action_type="warn_player",
        target="p1",
        parameters={},
        reason="test",
        loop_source="test",
    )
    # Fill limit
    await exc.execute(action)
    await exc.execute(action)
    # Third is blocked
    action3 = AgentAction(
        action_type="warn_player",
        target="p2",
        parameters={},
        reason="test",
        loop_source="test",
    )
    result = await exc.execute(action3)
    assert not result.success
    assert "rate" in result.output.lower() or "limit" in result.output.lower() or "blocked" in result.output.lower()


async def test_execute_command_uses_command_field(tmp_path) -> None:
    """execute_command uses the target field as the command string."""
    exc, store, mcp = await _executor(tmp_path, _rules())
    cmd = "say hello world"
    action = AgentAction(
        action_type="execute_command",
        target=cmd,
        parameters={},
        reason="test",
        loop_source="test",
    )
    result = await exc.execute(action)
    assert result.success
    assert cmd in mcp.execute_calls


async def test_action_recorded_in_state(tmp_path) -> None:
    """A completed (allowed) action is persisted to the StateStore."""
    exc, store, mcp = await _executor(tmp_path, _rules())
    action = AgentAction(
        action_type="warn_player",
        target="player-uuid-2",
        parameters={"reason": "griefing"},
        reason="test record",
        loop_source="test",
    )
    await exc.execute(action)
    records = store.recent_actions(limit=10)
    assert len(records) >= 1
    assert records[-1].action_type == "warn_player"


async def test_blocked_action_still_recorded(tmp_path) -> None:
    """Blocked actions are also written to the audit log (for review)."""
    rules = _rules(forbidden_actions=["op_player"])
    exc, store, mcp = await _executor(tmp_path, rules)
    action = AgentAction(
        action_type="op_player",
        target="bad-uuid",
        parameters={},
        reason="test",
        loop_source="test",
    )
    await exc.execute(action)
    records = store.recent_actions(limit=10)
    assert any(r.action_type == "op_player" for r in records)
    assert any(not r.success for r in records)
