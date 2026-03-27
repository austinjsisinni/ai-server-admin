"""
TrustScoreCalculator — derives a 0–100 trust score from a PlayerRecord.

Higher score = more trusted player.  Score starts at 50 for new players,
increases with play time, decreases with warnings and moderation actions.
The LLM can use trust score to inform its severity decisions but the
policy engine makes the final call.
"""
from __future__ import annotations

import time

from src.memory.models import PlayerRecord, WarningRecord


# Weight constants
_PLAYTIME_WEIGHT = 0.01       # +0.01 per hour of play up to +20
_RECENT_WARN_PENALTY = 10.0   # -10 per warning in the last 7 days
_OLD_WARN_PENALTY = 3.0       # -3 per warning older than 7 days
_KICK_PENALTY = 15.0
_BAN_PENALTY = 30.0
_TRUSTED_BONUS = 10.0         # manual trust flag adds +10
_MIN_SCORE = 0.0
_MAX_SCORE = 100.0
_RECENT_DAYS = 7


class TrustScoreCalculator:
    """Stateless calculator; call compute() to get a float 0–100."""

    @staticmethod
    def compute(record: PlayerRecord) -> float:
        score = 50.0
        now = time.time()
        recent_cutoff = now - _RECENT_DAYS * 86400

        # Playtime bonus (capped at +20)
        hours = record.play_seconds / 3600.0
        score += min(hours * _PLAYTIME_WEIGHT, 20.0)

        # Warning penalties
        for w in record.warnings:
            if w.timestamp >= recent_cutoff:
                if w.action_type == "ban":
                    score -= _BAN_PENALTY
                elif w.action_type == "kick":
                    score -= _KICK_PENALTY
                else:
                    score -= _RECENT_WARN_PENALTY
            else:
                score -= _OLD_WARN_PENALTY

        # Trusted flag bonus
        if record.is_trusted:
            score += _TRUSTED_BONUS

        return max(_MIN_SCORE, min(_MAX_SCORE, score))

    def calculate(self, record: "PlayerRecord") -> float:
        """Instance-method alias for compute(); used by MemoryLoop."""
        return self.compute(record)
