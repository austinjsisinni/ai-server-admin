"""
tests/unit/test_trust_score.py — unit tests for TrustScoreCalculator.
"""
from __future__ import annotations

import time

import pytest

from src.memory.models import PlayerRecord, WarningRecord
from src.memory.trust_score import TrustScoreCalculator


def _player(
    uuid: str = "uuid-1",
    name: str = "Alice",
    play_seconds: float = 0.0,
    warnings: list[WarningRecord] | None = None,
    is_trusted: bool = False,
) -> PlayerRecord:
    return PlayerRecord(
        uuid=uuid,
        name=name,
        first_seen=time.time(),
        last_seen=time.time(),
        play_seconds=play_seconds,
        warnings=warnings or [],
        is_trusted=is_trusted,
    )


def _warn(action_type: str = "warn", days_ago: float = 0.0) -> WarningRecord:
    ts = time.time() - days_ago * 86400
    return WarningRecord(
        id="warn-1",
        player_uuid="uuid-1",
        player_name="Alice",
        action_type=action_type,
        reason="test",
        timestamp=ts,
        issued_by="agent",
    )


class TestTrustScoreCalculator:

    def test_new_player_scores_50(self) -> None:
        """Brand-new player with no history starts at 50."""
        score = TrustScoreCalculator.compute(_player())
        assert score == 50.0

    def test_playtime_bonus_increases_score(self) -> None:
        """More play time → higher score (capped at +20)."""
        small = TrustScoreCalculator.compute(_player(play_seconds=3600))      # 1 hr
        large = TrustScoreCalculator.compute(_player(play_seconds=36000))     # 10 hrs
        assert large > small

    def test_playtime_bonus_capped_at_20(self) -> None:
        """Playtime bonus capped at +20 even for thousands of hours."""
        capped = TrustScoreCalculator.compute(_player(play_seconds=999_999_999))
        assert capped == pytest.approx(70.0)  # 50 + 20

    def test_recent_warning_reduces_score(self) -> None:
        """A recent warning reduces score by the RECENT_WARN_PENALTY."""
        with_warn = TrustScoreCalculator.compute(_player(warnings=[_warn(days_ago=0)]))
        assert with_warn < 50.0

    def test_old_warning_smaller_penalty(self) -> None:
        """A warning >7 days old has a smaller penalty than a recent one."""
        recent = TrustScoreCalculator.compute(_player(warnings=[_warn(days_ago=1)]))
        old = TrustScoreCalculator.compute(_player(warnings=[_warn(days_ago=8)]))
        assert old > recent

    def test_kick_penalty_higher_than_warn(self) -> None:
        """A recent kick penalty is larger than a plain warning penalty."""
        warn_score = TrustScoreCalculator.compute(_player(warnings=[_warn("warn", 0)]))
        kick_score = TrustScoreCalculator.compute(_player(warnings=[_warn("kick", 0)]))
        assert kick_score < warn_score

    def test_ban_penalty_highest(self) -> None:
        """Ban carries the largest per-event score reduction."""
        kick = TrustScoreCalculator.compute(_player(warnings=[_warn("kick", 0)]))
        ban = TrustScoreCalculator.compute(_player(warnings=[_warn("ban", 0)]))
        assert ban < kick

    def test_trusted_flag_adds_bonus(self) -> None:
        """is_trusted flag adds +10 to the score."""
        normal = TrustScoreCalculator.compute(_player(is_trusted=False))
        trusted = TrustScoreCalculator.compute(_player(is_trusted=True))
        assert trusted - normal == pytest.approx(10.0)

    def test_score_clamped_to_zero(self) -> None:
        """Heavily penalized player cannot go below 0."""
        many_bans = [_warn("ban", 0)] * 10
        score = TrustScoreCalculator.compute(_player(warnings=many_bans))
        assert score == 0.0

    def test_score_clamped_to_hundred(self) -> None:
        """Cannot exceed 100 (trusted + max playtime)."""
        p = _player(play_seconds=9_999_999, is_trusted=True)
        score = TrustScoreCalculator.compute(p)
        assert score <= 100.0

    def test_calculate_alias(self) -> None:
        """The calculate() instance method returns the same result as compute()."""
        calc = TrustScoreCalculator()
        p = _player()
        assert calc.calculate(p) == TrustScoreCalculator.compute(p)
