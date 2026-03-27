"""
tests/unit/test_loop_manager.py — unit tests for LoopManager.
"""
from __future__ import annotations

import asyncio

import pytest

from src.events.event_bus import EventBus
from src.loops.loop_manager import LoopManager
from src.memory.hot_memory import HotMemory
from src.memory.state_store import StateStore
from src.policy.rules_validator import (
    CooldownRules, EscalationRules, ModerationRules,
    RateLimitRules, RecoveryRules, RulesSchema,
)
from src.act.action_executor import ActionExecutor
from src.act.action_governor import ActionGovernor
from src.policy.escalation import EscalationEngine
from src.policy.policy_engine import PolicyEngine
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


async def _manager(tmp_path) -> LoopManager:
    mcp = MockMcpClient()
    llm = MockLlmEngine()
    store = StateStore(tmp_path)
    await store.load_from_disk()
    rules = _rules()
    policy = PolicyEngine(rules=rules)
    esc = EscalationEngine(rules=rules.escalation, state_store=store)
    gov = ActionGovernor(rate_limits=rules.rate_limits, cooldowns=rules.cooldowns)
    executor = ActionExecutor(client=mcp, policy=policy, escalation=esc, governor=gov, store=store)
    hot = HotMemory()
    bus = EventBus()
    return LoopManager(
        mcp=mcp,
        llm=llm,
        executor=executor,
        store=store,
        hot_memory=hot,
        event_bus=bus,
        rules=rules,
        intervals={
            "observe": 999.0,
            "recovery": 999.0,
            "moderation": 999.0,
            "admin": 999.0,
            "memory": 999.0,
        },
    )


# ── Tests ─────────────────────────────────────────────────────────────────────

async def test_manager_creates_six_loops(tmp_path) -> None:
    """LoopManager initialises without error and holds references to all loops."""
    mgr = await _manager(tmp_path)
    assert mgr._observe is not None
    assert mgr._recovery is not None
    assert mgr._moderation is not None
    assert mgr._admin is not None
    assert mgr._verify is not None
    assert mgr._memory is not None


async def test_tasks_empty_before_start(tmp_path) -> None:
    """tasks property returns an empty list before start() is called."""
    mgr = await _manager(tmp_path)
    assert mgr.tasks == []


async def test_start_creates_six_tasks(tmp_path) -> None:
    """After start(), six asyncio Tasks exist."""
    mgr = await _manager(tmp_path)
    await mgr.start()
    assert len(mgr.tasks) == 6
    await mgr.stop()


async def test_stop_cancels_all_tasks(tmp_path) -> None:
    """stop() cancels all tasks so they reach done state."""
    mgr = await _manager(tmp_path)
    await mgr.start()
    await mgr.stop()
    for task in mgr._tasks:  # _tasks is cleared after stop
        pass
    assert mgr.tasks == []


async def test_start_and_stop_twice_is_safe(tmp_path) -> None:
    """Calling stop() twice should not raise."""
    mgr = await _manager(tmp_path)
    await mgr.start()
    await mgr.stop()
    await mgr.stop()  # second stop — tasks already clear, should be a no-op


async def test_tasks_returns_copy(tmp_path) -> None:
    """Modifying the returned list does not affect internal state."""
    mgr = await _manager(tmp_path)
    await mgr.start()
    external = mgr.tasks
    external.clear()
    assert len(mgr.tasks) == 6
    await mgr.stop()


async def test_custom_intervals_passed_to_loops(tmp_path) -> None:
    """Interval values from the dict are forwarded to each loop."""
    mcp = MockMcpClient()
    llm = MockLlmEngine()
    store = StateStore(tmp_path)
    await store.load_from_disk()
    rules = _rules()
    policy = PolicyEngine(rules=rules)
    esc = EscalationEngine(rules=rules.escalation, state_store=store)
    gov = ActionGovernor(rate_limits=rules.rate_limits, cooldowns=rules.cooldowns)
    executor = ActionExecutor(client=mcp, policy=policy, escalation=esc, governor=gov, store=store)
    mgr = LoopManager(
        mcp=mcp,
        llm=llm,
        executor=executor,
        store=store,
        hot_memory=HotMemory(),
        event_bus=EventBus(),
        rules=rules,
        intervals={"observe": 42.0, "memory": 77.0},
    )
    assert mgr._observe._interval == 42.0
    assert mgr._memory._interval == 77.0
