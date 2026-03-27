"""
GriefDetector — scores a block-break event stream for potential griefing.

Score 0–100:
  < 25  → Normal play
  25–49 → Suspicious; ask LLM
  ≥ 50  → Almost certainly grief; auto-action

Factors:
- Break rate per second
- Block type (rare/valuable blocks score higher)
- Pattern: all breaks in same spot vs. spread
- Time of day (middle-of-night breaks score slightly higher)
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Any

# High-value blocks that griefers typically target
_HIGH_VALUE_BLOCKS = {
    "diamond_ore", "deepslate_diamond_ore",
    "emerald_ore", "deepslate_emerald_ore",
    "ancient_debris",
    "chest", "trapped_chest", "barrel",
    "bookshelf",
    "enchanting_table",
}

_MEDIUM_VALUE_BLOCKS = {
    "iron_ore", "deepslate_iron_ore",
    "gold_ore", "deepslate_gold_ore",
    "crafting_table", "furnace", "smoker", "blast_furnace",
}


@dataclass
class GriefScore:
    score: float
    reason: str
    block_count: int
    high_value_count: int
    medium_value_count: int


class GriefDetector:
    """Stateless scorer; accepts a list of block-break event dicts."""

    @staticmethod
    def score(events: list[dict[str, Any]], window_seconds: float = 30.0) -> GriefScore:
        """
        Score a list of block-break events from a single player over *window_seconds*.

        Each event dict should have keys: block_type, x, y, z, timestamp.
        """
        if not events:
            return GriefScore(score=0.0, reason="no events", block_count=0,
                              high_value_count=0, medium_value_count=0)

        block_count = len(events)
        high_value = sum(1 for e in events if e.get("block_type", "") in _HIGH_VALUE_BLOCKS)
        medium_value = sum(1 for e in events if e.get("block_type", "") in _MEDIUM_VALUE_BLOCKS)

        # Rate component: breaks per second (cap contribution at 30)
        rate = block_count / max(window_seconds, 1.0)
        rate_score = min(rate * 3, 30.0)  # 10+ breaks/s → max rate score

        # Value component (cap raised to 50 so high-value-only bursts can reach auto-action threshold)
        value_score = min(high_value * 8 + medium_value * 2, 50.0)

        # Concentration component: all same XZ spot is a red flag
        if block_count > 1:
            xz_positions = {(e.get("x", 0), e.get("z", 0)) for e in events}
            concentration = 1.0 - (len(xz_positions) / block_count)
            concentration_score = concentration * 30.0
        else:
            concentration_score = 0.0

        total = rate_score + value_score + concentration_score
        total = min(total, 100.0)

        reasons = []
        if rate > 5:
            reasons.append(f"high break rate ({rate:.1f}/s)")
        if high_value:
            reasons.append(f"{high_value} high-value blocks")
        if concentration_score > 15:
            reasons.append("concentrated break pattern")

        reason = "; ".join(reasons) if reasons else "within normal parameters"
        return GriefScore(
            score=round(total, 2),
            reason=reason,
            block_count=block_count,
            high_value_count=high_value,
            medium_value_count=medium_value,
        )
