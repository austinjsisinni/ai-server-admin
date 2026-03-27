"""
ActionGovernor — rate-limit and cooldown gate between policy and executor.

Design:
- Uses a token-bucket approach: counts actions per minute per type.
- Cooldowns track the last execution time for player-targeted actions.
- All time interactions go through an injected clock for testability.
"""
from __future__ import annotations

import time as _time_module
from collections import defaultdict, deque
from typing import Callable

import structlog

from src.act.models import AgentAction
from src.interfaces import IActionGovernor
from src.policy.rules_validator import CooldownRules, RateLimitRules

log = structlog.get_logger(__name__)


class ActionGovernor(IActionGovernor):
    """
    Enforces per-type rate limits and per-player cooldowns.

    The *clock* parameter is a callable returning the current time as a float
    (Unix epoch seconds).  Inject a FrozenClock.now in tests.
    """

    def __init__(
        self,
        rate_limits: RateLimitRules,
        cooldowns: CooldownRules,
        clock: Callable[[], float] | None = None,
    ) -> None:
        self._limits = rate_limits
        self._cooldowns = cooldowns
        self._clock = clock or _time_module.time

        # action_type → deque of timestamps (last 60 s)
        self._buckets: dict[str, deque[float]] = defaultdict(lambda: deque())
        # (action_type, target) → last execution timestamp
        self._last_executed: dict[tuple[str, str], float] = {}

    # ── IActionGovernor ───────────────────────────────────────────────────────

    def may_execute(self, action: AgentAction) -> tuple[bool, str]:
        now = self._clock()

        # Global rate limit
        global_count = self._global_count_in_window(now)
        if global_count >= self._limits.global_max_actions_per_minute:
            return (False, f"Global rate limit reached ({global_count}/min)")

        # Per-type rate limit
        if action.action_type in self._limits.per_type:
            max_per_type = self._limits.per_type[action.action_type]
            type_count = self._type_count_in_window(action.action_type, now)
            if type_count >= max_per_type:
                return (False, f"Rate limit for '{action.action_type}' reached ({type_count}/min)")

        # Cooldowns (only for player-targeted actions)
        target = action.target or action.parameters.get("player_uuid", "")
        if target:
            cooldown_seconds = self._get_cooldown(action.action_type)
            if cooldown_seconds:
                key = (action.action_type, target)
                last = self._last_executed.get(key)
                if last is not None and (now - last) < cooldown_seconds:
                    remaining = cooldown_seconds - (now - last)
                    return (False, f"Cooldown active for '{action.action_type}' on '{target}' ({remaining:.0f}s remaining)")

        return (True, "")

    def record_action(self, action: AgentAction) -> None:
        now = self._clock()

        # Record into global bucket
        self._buckets["__global__"].append(now)

        # Record into per-type bucket
        self._buckets[action.action_type].append(now)

        # Record cooldown entry
        target = action.target or action.parameters.get("player_uuid", "")
        if target:
            cooldown = self._get_cooldown(action.action_type)
            if cooldown:
                self._last_executed[(action.action_type, target)] = now

    # ── Private helpers ───────────────────────────────────────────────────────

    def _global_count_in_window(self, now: float) -> int:
        return self._count_in_window("__global__", now)

    def _type_count_in_window(self, action_type: str, now: float) -> int:
        return self._count_in_window(action_type, now)

    def _count_in_window(self, key: str, now: float) -> int:
        bucket = self._buckets[key]
        # Expire entries older than 60 s
        cutoff = now - 60.0
        while bucket and bucket[0] < cutoff:
            bucket.popleft()
        return len(bucket)

    def _get_cooldown(self, action_type: str) -> int | None:
        mapping = {
            "kick_player": self._cooldowns.kick_same_player,
            "warn_player": self._cooldowns.warn_same_player,
            "ban_player": self._cooldowns.ban_same_player,
            "mute_player": self._cooldowns.mute_same_player,
            "broadcast_message": self._cooldowns.broadcast_same_message,
        }
        return mapping.get(action_type)
