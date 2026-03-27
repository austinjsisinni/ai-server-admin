"""
tests/integration/test_recovery_loop.py — integration tests for RecoveryLoop.

Drives the recovery loop by pre-loading snapshots into HotMemory and calling
_tick() directly.  All LLM calls use MockLlmEngine.
"""
from __future__ import annotations

import asyncio
import time

import pytest

from src.act.models import AgentAction, PolicyDecision
from src.loops.recovery_loop import RecoveryLoop
from src.observe.models import ServerSnapshot, TpsState, TpsTrend
from tests.conftest import MockActionGovernor, MockLlmEngine, MockMcpClient, MockPolicyEngine


# ── Helpers ────────────────────────────────────────────────────────────────────

def _snap(tps: float, state: TpsState) -> ServerSnapshot:
    return ServerSnapshot(
        timestamp=time.time(),
        tps_1m=tps,
        tps_5m=tps,
        tps_15m=tps,
        online_player_count=5,
        tps_state=state,
        tps_trend=TpsTrend.STABLE,
    )


async def _loop_and_executor(llm: MockLlmEngine, tmp_path, mcp: MockMcpClient | None = None):
    from src.act.action_executor import ActionExecutor
    from src.act.action_governor import ActionGovernor
    from src.memory.hot_memory import HotMemory
    from src.memory.state_store import StateStore
    from src.policy.escalation import EscalationEngine
    from src.policy.policy_engine import PolicyEngine
    from src.policy.rules_validator import (
        CooldownRules, EscalationRules, ModerationRules,
        RateLimitRules, RecoveryRules, RulesSchema,
    )

    if mcp is None:
        mcp = MockMcpClient()

    hot = HotMemory()
    store = StateStore(tmp_path)
    await store.load_from_disk()

    rules = RulesSchema(
        forbidden_actions=[],
        forbidden_commands=[],
        rate_limits=RateLimitRules(global_max_actions_per_minute=50, per_type={}),
        cooldowns=CooldownRules(
            kick_same_player=0, warn_same_player=0, ban_same_player=0,
            mute_same_player=0, broadcast_same_message=0,
        ),
        escalation=EscalationRules(
            min_warnings_before_mute=0, min_warnings_before_kick=0, min_warnings_before_ban=0,
            ban_requires_confirmation=False, ban_max_duration_hours=720,
            mute_warning_lookback_days=7.0, kick_warning_lookback_days=7.0,
            ban_warning_lookback_days=30.0,
        ),
        moderation=ModerationRules(
            chat_llm_confidence_threshold=0.7, grief_auto_threshold=50.0,
            grief_llm_threshold=25.0, max_chat_warnings_before_mute=3,
            mute_duration_minutes=30,
        ),
        recovery=RecoveryRules(
            tps_degraded=18.0, tps_stressed=15.0, tps_critical=10.0,
            max_entities_per_world=500, max_loaded_chunks=5000,
            entity_overflow_escalation_seconds=60, tps_stressed_escalation_seconds=60,
        ),
        protected_players=[],
        safe_mode_triggers=["feedback_loop"],
    )

    policy = PolicyEngine(rules=rules)
    esc = EscalationEngine(rules=rules.escalation, state_store=store)
    gov = ActionGovernor(rate_limits=rules.rate_limits, cooldowns=rules.cooldowns)
    executor = ActionExecutor(client=mcp, policy=policy, escalation=esc, governor=gov, store=store)

    rec_loop = RecoveryLoop(hot_memory=hot, llm=llm, executor=executor, interval=0.01)
    return rec_loop, hot, mcp, store


# ── Tests ─────────────────────────────────────────────────────────────────────

async def test_stays_healthy(tmp_path) -> None:
    """Healthy TPS → no actions taken."""
    llm = MockLlmEngine()
    rl, hot, mcp, _ = await _loop_and_executor(llm, tmp_path)
    hot.record_snapshot(_snap(20.0, TpsState.HEALTHY))
    await rl._tick()
    assert len(llm.calls) == 0
    assert not mcp.mutate_calls


async def test_degraded_logs_but_no_action(tmp_path) -> None:
    """DEGRADED TPS gets logged, but no LLM/action happens."""
    llm = MockLlmEngine()
    rl, hot, mcp, _ = await _loop_and_executor(llm, tmp_path)
    hot.record_snapshot(_snap(17.0, TpsState.DEGRADED))
    await rl._tick()
    assert len(llm.calls) == 0
    assert not mcp.mutate_calls


async def test_stressed_triggers_llm_after_escalation(tmp_path) -> None:
    """If STRESSED for >= escalation window, LLM is asked for recovery."""
    import src.loops.recovery_loop as rl_module

    orig = rl_module._STRESSED_ESCALATION_SECONDS
    rl_module._STRESSED_ESCALATION_SECONDS = 0  # trigger immediately
    try:
        llm = MockLlmEngine()
        llm.responses["tps_recovery"] = {
            "action": "execute_command",
            "command": "say TPS recovery in progress",
            "confidence": 0.9,
        }
        rl, hot, mcp, _ = await _loop_and_executor(llm, tmp_path)
        # Simulate stressed since far in the past
        rl._stressed_since = 0.0
        rl._last_recovery = 0.0
        hot.record_snapshot(_snap(13.0, TpsState.STRESSED))
        await rl._tick()
        assert len(llm.calls) >= 1
        assert llm.calls[0][0] == "tps_recovery"
    finally:
        rl_module._STRESSED_ESCALATION_SECONDS = orig


async def test_critical_triggers_immediate_recovery(tmp_path) -> None:
    """CRITICAL TPS triggers recovery on first tick."""
    llm = MockLlmEngine()
    llm.responses["tps_recovery"] = {
        "action": "execute_command",
        "command": "gamerule entityCramming 2",
        "confidence": 1.0,
    }
    rl, hot, mcp, _ = await _loop_and_executor(llm, tmp_path)
    rl._last_recovery = 0.0  # reset debounce
    hot.record_snapshot(_snap(8.0, TpsState.CRITICAL))
    await rl._tick()
    assert len(llm.calls) == 1


async def test_llm_no_action_means_no_api_call(tmp_path) -> None:
    """When LLM returns no_action, no MCP call is made."""
    llm = MockLlmEngine()
    llm.responses["tps_recovery"] = {"action": "no_action", "reasoning": "wait and see"}
    rl, hot, mcp, _ = await _loop_and_executor(llm, tmp_path)
    rl._last_recovery = 0.0
    hot.record_snapshot(_snap(8.0, TpsState.CRITICAL))
    await rl._tick()
    assert not mcp.execute_calls
    assert not mcp.mutate_calls


async def test_recovery_debounced(tmp_path) -> None:
    """Recovery is not triggered again within 120s."""
    llm = MockLlmEngine()
    llm.responses["tps_recovery"] = {
        "action": "execute_command",
        "command": "say recover",
        "confidence": 1.0,
    }
    rl, hot, mcp, _ = await _loop_and_executor(llm, tmp_path)
    rl._last_recovery = 0.0

    hot.record_snapshot(_snap(8.0, TpsState.CRITICAL))
    await rl._tick()

    first_call_count = len(llm.calls)
    # Debounce: _last_recovery was just set to now, should NOT trigger again
    await rl._tick()
    assert len(llm.calls) == first_call_count  # no extra calls


async def test_llm_error_does_not_crash_loop(tmp_path) -> None:
    """If LLM raises an exception, the loop swallows it and continues."""
    from unittest.mock import AsyncMock

    llm = MockLlmEngine()
    llm.invoke_skill = AsyncMock(side_effect=RuntimeError("LLM down"))

    rl, hot, mcp, _ = await _loop_and_executor(llm, tmp_path)
    rl._last_recovery = 0.0
    hot.record_snapshot(_snap(8.0, TpsState.CRITICAL))
    # Should NOT raise
    await rl._tick()


async def test_no_snapshot_no_action(tmp_path) -> None:
    """If HotMemory has no snapshots, recovery loop does nothing."""
    llm = MockLlmEngine()
    rl, hot, mcp, _ = await _loop_and_executor(llm, tmp_path)
    await rl._tick()
    assert not llm.calls
