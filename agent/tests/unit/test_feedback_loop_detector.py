"""
tests/unit/test_feedback_loop_detector.py — Tests for FeedbackLoopDetector.
"""
from __future__ import annotations

import pytest

from src.detect.feedback_loop_detector import FeedbackLoopDetector
from tests.conftest import FrozenClock


def _detector(
    action_thresh: int = 5,
    problem_thresh: int = 3,
    window: float = 60.0,
    clock: FrozenClock | None = None,
) -> tuple[FeedbackLoopDetector, FrozenClock]:
    clk = clock or FrozenClock()
    det = FeedbackLoopDetector(
        action_threshold=action_thresh,
        problem_threshold=problem_thresh,
        window_seconds=window,
        clock=clk.now,
    )
    return det, clk


def test_no_loop_when_empty() -> None:
    det, _ = _detector()
    assert det.is_looping() is False


def test_no_loop_below_action_threshold() -> None:
    det, clk = _detector()
    for _ in range(5):
        det.record_action()
        det.record_problem()
    assert det.is_looping() is False  # need > 5 actions


def test_loop_detected_above_both_thresholds() -> None:
    det, _ = _detector()
    for _ in range(6):
        det.record_action()
    for _ in range(4):
        det.record_problem()
    assert det.is_looping() is True


def test_no_loop_when_only_actions_high() -> None:
    det, _ = _detector()
    for _ in range(10):
        det.record_action()
    # Only 2 problems — below threshold
    for _ in range(2):
        det.record_problem()
    assert det.is_looping() is False


def test_window_expiry_resets_loop() -> None:
    det, clk = _detector(window=60.0)
    for _ in range(6):
        det.record_action()
    for _ in range(4):
        det.record_problem()
    assert det.is_looping() is True

    # Advance past window
    clk.advance(61)
    assert det.is_looping() is False


def test_reset_clears_state() -> None:
    det, _ = _detector()
    for _ in range(10):
        det.record_action()
    for _ in range(5):
        det.record_problem()
    assert det.is_looping()
    det.reset()
    assert det.is_looping() is False
