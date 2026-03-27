"""
tests/integration/test_moderation_loop.py — integration tests for ModerationLoop.

Pre-populates HotMemory chat queue, configures MockLlmEngine responses,
calls _process_chat() directly, and asserts on MockMcpClient.mutate_calls.
"""
from __future__ import annotations

import pytest

from src.act.action_executor import ActionExecutor
from src.act.action_governor import ActionGovernor
from src.loops.moderation_loop import ModerationLoop
from src.memory.hot_memory import HotMemory
from src.memory.state_store import StateStore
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
from tests.conftest import MockLlmEngine, MockMcpClient


# ── Helpers ────────────────────────────────────────────────────────────────────

def _rules(
    forbidden_actions: list[str] | None = None,
    protected_players: list[str] | None = None,
    confidence_threshold: float = 0.70,
    max_warnings: int = 3,
) -> RulesSchema:
    return RulesSchema(
        forbidden_actions=forbidden_actions or [],
        forbidden_commands=[],
        rate_limits=RateLimitRules(global_max_actions_per_minute=50, per_type={}),
        cooldowns=CooldownRules(
            kick_same_player=0,
            warn_same_player=0,
            ban_same_player=0,
            mute_same_player=0,
            broadcast_same_message=0,
        ),
        escalation=EscalationRules(
            min_warnings_before_mute=0,
            min_warnings_before_kick=0,
            min_warnings_before_ban=0,
            ban_requires_confirmation=False,
            ban_max_duration_hours=720,
            mute_warning_lookback_days=7.0,
            kick_warning_lookback_days=7.0,
            ban_warning_lookback_days=30.0,
        ),
        moderation=ModerationRules(
            chat_llm_confidence_threshold=confidence_threshold,
            grief_auto_threshold=50.0,
            grief_llm_threshold=25.0,
            max_chat_warnings_before_mute=max_warnings,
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
        protected_players=protected_players or [],
        safe_mode_triggers=["feedback_loop"],
    )


async def _mod_loop(
    tmp_path, llm: MockLlmEngine, rules: RulesSchema | None = None,
    mcp: MockMcpClient | None = None,
) -> tuple[ModerationLoop, HotMemory, MockMcpClient, StateStore]:
    if rules is None:
        rules = _rules()
    if mcp is None:
        mcp = MockMcpClient()

    hot = HotMemory()
    store = StateStore(tmp_path)
    await store.load_from_disk()

    policy = PolicyEngine(rules=rules)
    esc = EscalationEngine(rules=rules.escalation, state_store=store)
    gov = ActionGovernor(rate_limits=rules.rate_limits, cooldowns=rules.cooldowns)
    executor = ActionExecutor(client=mcp, policy=policy, escalation=esc, governor=gov, store=store)

    mod = ModerationLoop(
        hot_memory=hot,
        llm=llm,
        executor=executor,
        store=store,
        rules=rules.moderation,
        interval=0.01,
    )
    return mod, hot, mcp, store


def _chat(
    player_uuid: str = "uuid-1",
    player_name: str = "PlayerOne",
    message: str = "hello world",
    world: str = "world",
) -> dict:
    return {
        "player_uuid": player_uuid,
        "player_name": player_name,
        "message": message,
        "world": world,
    }


# ── Tests ─────────────────────────────────────────────────────────────────────

async def test_safe_message_no_action(tmp_path) -> None:
    """LLM returns no_action → nothing sent to MCP."""
    llm = MockLlmEngine()
    llm.responses["chat_moderation"] = {"action": "no_action", "confidence": 1.0}
    mod, hot, mcp, _ = await _mod_loop(tmp_path, llm)
    hot.chats.append(_chat(message="hello everyone"))
    await mod._process_chat()
    assert not mcp.mutate_calls


async def test_warn_message_sends_warning(tmp_path) -> None:
    """LLM returns warn_player → mutate called with warn_player."""
    llm = MockLlmEngine()
    llm.responses["chat_moderation"] = {
        "action": "warn_player",
        "confidence": 0.90,
        "reason": "offensive language",
    }
    mod, hot, mcp, _ = await _mod_loop(tmp_path, llm)
    hot.chats.append(_chat(player_uuid="uuid-bad", message="bad word"))
    await mod._process_chat()
    assert mcp.mutate_calls
    tool_name = mcp.mutate_calls[0][0]
    assert "warn" in tool_name


async def test_low_confidence_kick_downgrades_to_mute(tmp_path) -> None:
    """LLM returns kick_player at confidence 0.55 < 0.70 → downgraded to mute_player."""
    llm = MockLlmEngine()
    llm.responses["chat_moderation"] = {
        "action": "kick_player",
        "confidence": 0.55,
        "reason": "borderline behaviour",
    }
    mod, hot, mcp, _ = await _mod_loop(tmp_path, llm)
    hot.chats.append(_chat(player_uuid="uuid-border", message="rude message"))
    await mod._process_chat()
    # kick → mute after one downgrade
    assert mcp.mutate_calls
    tool_name = mcp.mutate_calls[0][0]
    assert "mute" in tool_name


async def test_low_confidence_warn_downgrades_to_no_action(tmp_path) -> None:
    """warn_player at low confidence downgrades to no_action → no mutate call."""
    llm = MockLlmEngine()
    llm.responses["chat_moderation"] = {
        "action": "warn_player",
        "confidence": 0.50,
        "reason": "mild",
    }
    mod, hot, mcp, _ = await _mod_loop(tmp_path, llm)
    hot.chats.append(_chat(message="slightly sus"))
    await mod._process_chat()
    assert not mcp.mutate_calls


async def test_no_chats_means_no_llm_call(tmp_path) -> None:
    """Empty chat queue → LLM is never called."""
    llm = MockLlmEngine()
    mod, hot, mcp, _ = await _mod_loop(tmp_path, llm)
    await mod._process_chat()
    assert not llm.calls
    assert not mcp.mutate_calls


async def test_protected_player_kick_blocked_by_policy(tmp_path) -> None:
    """A kick against a protected player is blocked by PolicyEngine."""
    llm = MockLlmEngine()
    llm.responses["chat_moderation"] = {
        "action": "kick_player",
        "confidence": 0.95,
        "reason": "griefing",
    }
    protected_uuid = "protected-uuid"
    rules = _rules(protected_players=[protected_uuid])
    mod, hot, mcp, _ = await _mod_loop(tmp_path, llm, rules=rules)
    hot.chats.append(_chat(player_uuid=protected_uuid, message="bad message"))
    await mod._process_chat()
    # Policy blocks kick → no mutate for kick
    kick_calls = [c for c in mcp.mutate_calls if "kick" in c[0]]
    assert not kick_calls


async def test_ban_action_executes_full_pipeline(tmp_path) -> None:
    """High-confidence ban goes through the full pipeline and reaches MCP."""
    llm = MockLlmEngine()
    llm.responses["chat_moderation"] = {
        "action": "ban_player",
        "confidence": 0.99,
        "reason": "severe abuse",
    }
    mod, hot, mcp, _ = await _mod_loop(tmp_path, llm)
    hot.chats.append(_chat(player_uuid="uuid-banned", message="terrible message"))
    await mod._process_chat()
    assert mcp.mutate_calls
    tool_name = mcp.mutate_calls[0][0]
    assert "ban" in tool_name


async def test_confidence_exactly_at_threshold_no_downgrade(tmp_path) -> None:
    """Confidence exactly equal to threshold (0.70) → no downgrade, action executes."""
    llm = MockLlmEngine()
    llm.responses["chat_moderation"] = {
        "action": "mute_player",
        "confidence": 0.70,
        "reason": "spam",
    }
    mod, hot, mcp, _ = await _mod_loop(tmp_path, llm)
    hot.chats.append(_chat(player_uuid="uuid-spammer", message="buy gold!"))
    await mod._process_chat()
    assert mcp.mutate_calls
    tool_name = mcp.mutate_calls[0][0]
    assert "mute" in tool_name
