"""
tests/unit/test_action_governor.py — Tests for ActionGovernor rate limits and cooldowns.
"""
from __future__ import annotations

import pytest

from src.act.action_governor import ActionGovernor
from src.act.models import AgentAction
from src.policy.rules_validator import CooldownRules, RateLimitRules
from tests.conftest import FrozenClock


def _governor(
    global_limit: int = 15,
    per_type: dict | None = None,
    kick_cooldown: int = 300,
    clock: FrozenClock | None = None,
) -> tuple[ActionGovernor, FrozenClock]:
    clk = clock or FrozenClock()
    rate = RateLimitRules(
        global_max_actions_per_minute=global_limit,
        per_type=per_type or {},
    )
    cool = CooldownRules(
        kick_same_player=kick_cooldown,
        warn_same_player=60,
        ban_same_player=3600,
        mute_same_player=300,
        broadcast_same_message=120,
    )
    return ActionGovernor(rate_limits=rate, cooldowns=cool, clock=clk.now), clk


def _action(action_type: str, target: str = "player-uuid") -> AgentAction:
    return AgentAction(action_type=action_type, target=target)


# ── Tests ─────────────────────────────────────────────────────────────────────

def test_action_allowed_when_under_limits() -> None:
    gov, _ = _governor()
    ok, reason = gov.may_execute(_action("kick_player"))
    assert ok is True
    assert reason == ""


def test_global_rate_limit_exceeded() -> None:
    gov, clk = _governor(global_limit=3)
    for _ in range(3):
        gov.record_action(_action("kick_player"))
    ok, reason = gov.may_execute(_action("kick_player"))
    assert ok is False
    assert "Global" in reason


def test_per_type_rate_limit_exceeded() -> None:
    gov, _ = _governor(per_type={"kick_player": 2})
    gov.record_action(_action("kick_player"))
    gov.record_action(_action("kick_player"))
    ok, reason = gov.may_execute(_action("kick_player"))
    assert ok is False
    assert "kick_player" in reason


def test_rate_limit_resets_after_60s() -> None:
    # Use kick_cooldown=0 so cooldown doesn't interfere with rate-limit-reset test
    gov, clk = _governor(global_limit=2, kick_cooldown=0)
    gov.record_action(_action("kick_player"))
    gov.record_action(_action("kick_player"))
    # Time travel 61 seconds
    clk.advance(61)
    ok, reason = gov.may_execute(_action("kick_player"))
    assert ok is True


def test_cooldown_blocks_same_player() -> None:
    gov, _ = _governor(kick_cooldown=300)
    gov.record_action(_action("kick_player", target="p1"))
    ok, reason = gov.may_execute(_action("kick_player", target="p1"))
    assert ok is False
    assert "Cooldown" in reason


def test_cooldown_does_not_block_different_player() -> None:
    gov, _ = _governor(kick_cooldown=300)
    gov.record_action(_action("kick_player", target="p1"))
    ok, _ = gov.may_execute(_action("kick_player", target="p2"))
    assert ok is True


def test_cooldown_expires_after_duration() -> None:
    gov, clk = _governor(kick_cooldown=300)
    gov.record_action(_action("kick_player", target="p1"))
    clk.advance(301)
    ok, _ = gov.may_execute(_action("kick_player", target="p1"))
    assert ok is True


def test_action_not_in_cooldown_map_has_no_cooldown() -> None:
    """execute_command has no cooldown entry."""
    gov, _ = _governor()
    gov.record_action(_action("execute_command", target="p1"))
    ok, _ = gov.may_execute(_action("execute_command", target="p1"))
    assert ok is True


def test_record_action_increments_global_bucket() -> None:
    # execute_command has no cooldown, so only the global bucket matters
    gov, _ = _governor(global_limit=5)
    for _ in range(4):
        gov.record_action(_action("execute_command"))
    # 4 recorded, 1 more is fine
    ok, _ = gov.may_execute(_action("execute_command"))
    assert ok is True
    gov.record_action(_action("execute_command"))  # now at 5
    ok, _ = gov.may_execute(_action("execute_command"))
    assert ok is False
