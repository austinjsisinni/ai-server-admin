"""
tests/unit/test_grief_detector.py — Tests for GriefDetector scoring.
"""
from __future__ import annotations

import time

import pytest

from src.detect.grief_detector import GriefDetector


def _break(block_type: str, x: int = 0, z: int = 0) -> dict:
    return {"block_type": block_type, "x": x, "y": 64, "z": z, "timestamp": time.time()}


def test_empty_events_score_zero() -> None:
    result = GriefDetector.score([])
    assert result.score == 0.0


def test_normal_play_low_score() -> None:
    events = [_break("stone", x=i, z=i) for i in range(5)]
    result = GriefDetector.score(events, window_seconds=60.0)
    assert result.score < 25.0


def test_high_value_blocks_raise_score() -> None:
    events = [_break("diamond_ore") for _ in range(5)]
    result = GriefDetector.score(events, window_seconds=30.0)
    assert result.high_value_count == 5
    assert result.score >= 25.0


def test_concentrated_breaks_raise_score() -> None:
    # All breaks at exact same XZ location
    events = [_break("oak_log", x=100, z=200) for _ in range(10)]
    result = GriefDetector.score(events, window_seconds=10.0)
    # High rate (1/s) and concentrated → moderate score
    assert result.score > 20.0


def test_ancient_debris_scores_very_high() -> None:
    events = [_break("ancient_debris", x=i, z=0) for i in range(8)]
    result = GriefDetector.score(events, window_seconds=5.0)
    assert result.score >= 50.0  # should be auto-action territory


def test_score_capped_at_100() -> None:
    events = [_break("diamond_ore") for _ in range(100)]
    result = GriefDetector.score(events, window_seconds=1.0)
    assert result.score <= 100.0


def test_spread_breaks_lower_concentration() -> None:
    events = [_break("stone", x=i * 50, z=i * 50) for i in range(10)]
    result = GriefDetector.score(events, window_seconds=60.0)
    # Spread out, low-value blocks, slow rate → low score
    assert result.score < 15.0
