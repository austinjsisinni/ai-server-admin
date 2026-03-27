"""
tests/integration/test_admin_loop.py — integration tests for AdminLoop.
"""
from __future__ import annotations

import asyncio
import time

import pytest

from src.act.action_executor import ActionExecutor
from src.act.action_governor import ActionGovernor
from src.events.event_bus import EventBus
from src.loops.admin_loop import AdminLoop
from src.memory.hot_memory import HotMemory
from src.memory.state_store import StateStore
from src.observe.models import ServerSnapshot, TpsState, TpsTrend
from src.policy.escalation import EscalationEngine
from src.policy.policy_engine import PolicyEngine
from src.policy.rules_validator import (
    CooldownRules, EscalationRules, ModerationRules,
    RateLimitRules, RecoveryRules, RulesSchema,
)
from tests.conftest import MockLlmEngine, MockMcpClient


def _rules() -> RulesSchema:
    return RulesSchema(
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
        safe_mode_triggers=[],
    )


def _snap(tps: float = 20.0) -> ServerSnapshot:
    return ServerSnapshot(
        timestamp=time.time(), tps_1m=tps, tps_5m=tps, tps_15m=tps,
        online_player_count=5, tps_state=TpsState.HEALTHY, tps_trend=TpsTrend.STABLE,
    )


async def _admin_loop(
    tmp_path, llm: MockLlmEngine, mcp: MockMcpClient | None = None
) -> tuple[AdminLoop, HotMemory, MockMcpClient, EventBus]:
    if mcp is None:
        mcp = MockMcpClient()
    hot = HotMemory()
    bus = EventBus()
    store = StateStore(tmp_path)
    await store.load_from_disk()
    rules = _rules()
    policy = PolicyEngine(rules=rules)
    esc = EscalationEngine(rules=rules.escalation, state_store=store)
    gov = ActionGovernor(rate_limits=rules.rate_limits, cooldowns=rules.cooldowns)
    executor = ActionExecutor(client=mcp, policy=policy, escalation=esc, governor=gov, store=store)
    loop = AdminLoop(
        hot_memory=hot, llm=llm, executor=executor,
        store=store, event_bus=bus, interval=0.01,
    )
    return loop, hot, mcp, bus


# ── Tests ─────────────────────────────────────────────────────────────────────

async def test_no_snapshot_means_no_llm_call(tmp_path) -> None:
    """Without a snapshot in HotMemory, admin loop does nothing."""
    llm = MockLlmEngine()
    al, hot, mcp, _ = await _admin_loop(tmp_path, llm)
    await al._tick()
    assert not llm.calls


async def test_snapshot_triggers_diagnostics_llm(tmp_path) -> None:
    """With a snapshot, the LLM is invoked for server_diagnostics."""
    llm = MockLlmEngine()
    llm.responses["server_diagnostics"] = {"action": "no_action", "reasoning": "ok"}
    al, hot, mcp, _ = await _admin_loop(tmp_path, llm)
    hot.record_snapshot(_snap())
    await al._tick()
    assert len(llm.calls) == 1
    assert llm.calls[0][0] == "server_diagnostics"


async def test_diagnostics_action_executes(tmp_path) -> None:
    """If LLM returns a real action, it is passed through the executor to MCP."""
    llm = MockLlmEngine()
    llm.responses["server_diagnostics"] = {
        "action": "execute_command",
        "command": "say server is healthy",
        "confidence": 0.9,
        "reason": "all good",
        "target": "say server is healthy",
    }
    al, hot, mcp, _ = await _admin_loop(tmp_path, llm)
    hot.record_snapshot(_snap())
    await al._tick()
    assert mcp.execute_calls  # execute_command hit MCP


async def test_llm_error_does_not_crash_loop(tmp_path) -> None:
    """An LLM error during diagnostics is swallowed."""
    from unittest.mock import AsyncMock
    llm = MockLlmEngine()
    llm.invoke_skill = AsyncMock(side_effect=RuntimeError("LLM down"))
    al, hot, _, _ = await _admin_loop(tmp_path, llm)
    hot.record_snapshot(_snap())
    await al._tick()  # should not raise


async def test_player_join_event_triggers_welcome(tmp_path) -> None:
    """A player_join event on the EventBus invokes the welcome_messages skill."""
    llm = MockLlmEngine()
    llm.responses["welcome_messages"] = {"action": "no_action", "reasoning": "hi"}
    al, hot, mcp, bus = await _admin_loop(tmp_path, llm)
    event_payload = {
        "player_uuid": "new-uuid",
        "player_name": "NewPlayer",
    }
    await al._handle_join(event_payload)
    welcome_calls = [c for c in llm.calls if c[0] == "welcome_messages"]
    assert welcome_calls


async def test_join_with_empty_uuid_ignored(tmp_path) -> None:
    """A join event with no player_uuid is silently ignored."""
    llm = MockLlmEngine()
    al, hot, mcp, _ = await _admin_loop(tmp_path, llm)
    await al._handle_join({"player_uuid": "", "player_name": "Ghost"})
    assert not llm.calls
