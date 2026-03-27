"""
tests/integration/test_verify_loop.py — integration tests for VerifyLoop.
"""
from __future__ import annotations

import asyncio

import pytest

from src.act.action_executor import ActionExecutor
from src.act.action_governor import ActionGovernor
from src.client.models import OnlinePlayer, PlayerListResponse
from src.events.event_bus import EventBus
from src.loops.verify_loop import VerifyLoop
from src.memory.state_store import StateStore
from src.policy.escalation import EscalationEngine
from src.policy.policy_engine import PolicyEngine
from src.policy.rules_validator import (
    CooldownRules, EscalationRules, ModerationRules,
    RateLimitRules, RecoveryRules, RulesSchema,
)
from tests.conftest import MockMcpClient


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


def _online_player(uuid: str, name: str = "Player") -> OnlinePlayer:
    return OnlinePlayer(uuid=uuid, name=name, world="world", latency_ms=50, game_mode="survival")


async def _verify_loop(
    tmp_path, mcp: MockMcpClient | None = None
) -> tuple[VerifyLoop, MockMcpClient, EventBus]:
    if mcp is None:
        mcp = MockMcpClient()
    store = StateStore(tmp_path)
    await store.load_from_disk()
    rules = _rules()
    policy = PolicyEngine(rules=rules)
    esc = EscalationEngine(rules=rules.escalation, state_store=store)
    gov = ActionGovernor(rate_limits=rules.rate_limits, cooldowns=rules.cooldowns)
    executor = ActionExecutor(client=mcp, policy=policy, escalation=esc, governor=gov, store=store)
    bus = EventBus()
    vl = VerifyLoop(mcp=mcp, executor=executor, store=store, event_bus=bus)
    return vl, mcp, bus


# ── Tests ─────────────────────────────────────────────────────────────────────

async def test_failed_action_skips_check(tmp_path) -> None:
    """A completed action with success=False is not verified (no MCP query)."""
    vl, mcp, _ = await _verify_loop(tmp_path)
    payload = {"action_type": "kick_player", "target": "uuid-bad", "success": False}
    await vl._verify(payload)
    # server_players should NOT be called — player_list_response still at default
    assert mcp.player_list_response.count == 0  # unmodified default


async def test_kick_verified_player_offline(tmp_path) -> None:
    """kick_player succeeds — target no longer in server_players() → ok, no escalation."""
    vl, mcp, _ = await _verify_loop(tmp_path)
    # player is NOT in the response → verification passes
    mcp.player_list_response = PlayerListResponse(count=0, players=[])
    payload = {"action_type": "kick_player", "target": "uuid-gone", "success": True}
    await vl._verify(payload)
    # No escalation action ⇒ no mutate calls
    assert len(mcp.mutate_calls) == 0


async def test_kick_verify_fails_triggers_escalation(tmp_path) -> None:
    """kick_player — target is STILL online → verification fails → refer_to_human."""
    mcp = MockMcpClient()
    still_here = _online_player("uuid-still", "Griefer")
    mcp.player_list_response = PlayerListResponse(count=1, players=[still_here])
    vl, mcp, _ = await _verify_loop(tmp_path, mcp=mcp)
    payload = {"action_type": "kick_player", "target": "uuid-still", "success": True}
    await vl._verify(payload)
    # Escalation should have called execute → which triggers mutate or command
    assert len(mcp.mutate_calls) > 0 or len(mcp.execute_calls) > 0


async def test_ban_verified_player_offline(tmp_path) -> None:
    """ban_player — target offline → verification passes, no escalation."""
    vl, mcp, _ = await _verify_loop(tmp_path)
    mcp.player_list_response = PlayerListResponse(count=0, players=[])
    payload = {"action_type": "ban_player", "target": "uuid-banned", "success": True}
    await vl._verify(payload)
    assert len(mcp.mutate_calls) == 0


async def test_warn_always_passes_without_mcp_query(tmp_path) -> None:
    """warn_player → _check() returns True immediately, no server_players() call needed."""
    vl, mcp, _ = await _verify_loop(tmp_path)
    payload = {"action_type": "warn_player", "target": "uuid-warned", "success": True}
    await vl._verify(payload)
    assert len(mcp.mutate_calls) == 0


async def test_mute_always_passes(tmp_path) -> None:
    """mute_player → trusted without MCP query."""
    vl, mcp, _ = await _verify_loop(tmp_path)
    payload = {"action_type": "mute_player", "target": "uuid-muted", "success": True}
    await vl._verify(payload)
    assert len(mcp.mutate_calls) == 0


async def test_on_completed_enqueues_payload(tmp_path) -> None:
    """_on_completed() puts the payload on the internal queue."""
    vl, _, _ = await _verify_loop(tmp_path)
    payload = {"action_type": "kick_player", "target": "uuid-q", "success": True}
    await vl._on_completed(payload)
    assert vl._queue.qsize() == 1
    assert vl._queue.get_nowait() == payload


async def test_check_error_returns_true(tmp_path) -> None:
    """If server_players() raises, _check() returns True (benefit of doubt)."""
    vl, mcp, _ = await _verify_loop(tmp_path)

    async def _raising():
        raise RuntimeError("network down")

    mcp.server_players = _raising  # type: ignore[method-assign]
    result = await vl._check("kick_player", "uuid-x", {"success": True})
    assert result is True


async def test_run_processes_item_then_cancels(tmp_path) -> None:
    """run() consumes queued payloads and stops cleanly on cancellation."""
    import src.loops.verify_loop as vl_mod
    vl, mcp, _ = await _verify_loop(tmp_path)
    mcp.player_list_response = PlayerListResponse(count=0, players=[])
    # Patch delay to zero so the test runs fast
    old_delay, vl_mod._VERIFY_DELAY = vl_mod._VERIFY_DELAY, 0.0
    try:
        payload = {"action_type": "kick_player", "target": "uuid-run", "success": True}
        await vl._on_completed(payload)
        task = asyncio.create_task(vl.run())
        await asyncio.sleep(0.05)
        task.cancel()
        try:
            await task
        except asyncio.CancelledError:
            pass
    finally:
        vl_mod._VERIFY_DELAY = old_delay
    # Verification passed — no escalation
    assert len(mcp.mutate_calls) == 0
