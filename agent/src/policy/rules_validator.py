"""
RulesValidator — loads and validates rules.yml into typed dataclasses.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import yaml


@dataclass
class RateLimitRules:
    global_max_actions_per_minute: int
    per_type: dict[str, int]


@dataclass
class CooldownRules:
    kick_same_player: int
    warn_same_player: int
    ban_same_player: int
    mute_same_player: int
    broadcast_same_message: int


@dataclass
class EscalationRules:
    min_warnings_before_mute: int
    min_warnings_before_kick: int
    min_warnings_before_ban: int
    ban_requires_confirmation: bool
    ban_max_duration_hours: int
    mute_warning_lookback_days: float
    kick_warning_lookback_days: float
    ban_warning_lookback_days: float


@dataclass
class ModerationRules:
    chat_llm_confidence_threshold: float
    grief_auto_threshold: float
    grief_llm_threshold: float
    max_chat_warnings_before_mute: int
    mute_duration_minutes: int


@dataclass
class RecoveryRules:
    tps_degraded: float
    tps_stressed: float
    tps_critical: float
    max_entities_per_world: int
    max_loaded_chunks: int
    entity_overflow_escalation_seconds: int
    tps_stressed_escalation_seconds: int


@dataclass
class RulesSchema:
    forbidden_actions: list[str]
    forbidden_commands: list[str]
    rate_limits: RateLimitRules
    cooldowns: CooldownRules
    escalation: EscalationRules
    moderation: ModerationRules
    recovery: RecoveryRules
    protected_players: list[str]
    safe_mode_triggers: list[str]


def load_rules(path: str | Path) -> RulesSchema:
    """Load and validate rules.yml.  Raises ValueError on schema violations."""
    with open(path, encoding="utf-8") as fh:
        raw: dict[str, Any] = yaml.safe_load(fh)

    if not raw:
        raise ValueError(f"rules.yml at {path} is empty")

    rl_raw = raw.get("rate_limits", {})
    rate_limits = RateLimitRules(
        global_max_actions_per_minute=int(rl_raw.get("global_max_actions_per_minute", 15)),
        per_type=dict(rl_raw.get("per_type", {})),
    )

    cd_raw = raw.get("cooldowns", {})
    cooldowns = CooldownRules(
        kick_same_player=int(cd_raw.get("kick_same_player", 300)),
        warn_same_player=int(cd_raw.get("warn_same_player", 60)),
        ban_same_player=int(cd_raw.get("ban_same_player", 3600)),
        mute_same_player=int(cd_raw.get("mute_same_player", 300)),
        broadcast_same_message=int(cd_raw.get("broadcast_same_message", 120)),
    )

    esc_raw = raw.get("escalation", {})
    escalation = EscalationRules(
        min_warnings_before_mute=int(esc_raw.get("min_warnings_before_mute", 1)),
        min_warnings_before_kick=int(esc_raw.get("min_warnings_before_kick", 2)),
        min_warnings_before_ban=int(esc_raw.get("min_warnings_before_ban", 3)),
        ban_requires_confirmation=bool(esc_raw.get("ban_requires_confirmation", True)),
        ban_max_duration_hours=int(esc_raw.get("ban_max_duration_hours", 24)),
        mute_warning_lookback_days=float(esc_raw.get("mute_warning_lookback_days", 1)),
        kick_warning_lookback_days=float(esc_raw.get("kick_warning_lookback_days", 1)),
        ban_warning_lookback_days=float(esc_raw.get("ban_warning_lookback_days", 7)),
    )

    mod_raw = raw.get("moderation", {})
    moderation = ModerationRules(
        chat_llm_confidence_threshold=float(mod_raw.get("chat_llm_confidence_threshold", 0.7)),
        grief_auto_threshold=float(mod_raw.get("grief_auto_threshold", 50.0)),
        grief_llm_threshold=float(mod_raw.get("grief_llm_threshold", 25.0)),
        max_chat_warnings_before_mute=int(mod_raw.get("max_chat_warnings_before_mute", 3)),
        mute_duration_minutes=int(mod_raw.get("mute_duration_minutes", 5)),
    )

    rec_raw = raw.get("recovery", {})
    recovery = RecoveryRules(
        tps_degraded=float(rec_raw.get("tps_degraded", 18.0)),
        tps_stressed=float(rec_raw.get("tps_stressed", 15.0)),
        tps_critical=float(rec_raw.get("tps_critical", 10.0)),
        max_entities_per_world=int(rec_raw.get("max_entities_per_world", 5000)),
        max_loaded_chunks=int(rec_raw.get("max_loaded_chunks", 10000)),
        entity_overflow_escalation_seconds=int(rec_raw.get("entity_overflow_escalation_seconds", 60)),
        tps_stressed_escalation_seconds=int(rec_raw.get("tps_stressed_escalation_seconds", 60)),
    )

    rules = RulesSchema(
        forbidden_actions=list(raw.get("forbidden_actions", [])),
        forbidden_commands=list(raw.get("forbidden_commands", [])),
        rate_limits=rate_limits,
        cooldowns=cooldowns,
        escalation=escalation,
        moderation=moderation,
        recovery=recovery,
        protected_players=list(raw.get("protected_players") or []),
        safe_mode_triggers=list(raw.get("safe_mode_triggers", [])),
    )

    _validate(rules)
    return rules


def _validate(rules: RulesSchema) -> None:
    if rules.rate_limits.global_max_actions_per_minute < 1:
        raise ValueError("global_max_actions_per_minute must be >= 1")
    if not (0 < rules.moderation.chat_llm_confidence_threshold <= 1):
        raise ValueError("chat_llm_confidence_threshold must be in (0, 1]")
    if rules.recovery.tps_critical >= rules.recovery.tps_stressed:
        raise ValueError("tps_critical must be < tps_stressed")
    if rules.recovery.tps_stressed >= rules.recovery.tps_degraded:
        raise ValueError("tps_stressed must be < tps_degraded")
