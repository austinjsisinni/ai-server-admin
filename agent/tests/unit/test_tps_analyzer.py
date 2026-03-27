"""
tests/unit/test_tps_analyzer.py — Tests for TpsAnalyzer.
"""
from __future__ import annotations

import pytest

from src.detect.tps_analyzer import TpsAnalyzer
from src.observe.models import TpsState, TpsTrend


# ── classify ──────────────────────────────────────────────────────────────────

def test_classify_healthy() -> None:
    assert TpsAnalyzer.classify(20.0) == TpsState.HEALTHY
    assert TpsAnalyzer.classify(18.0) == TpsState.HEALTHY


def test_classify_degraded() -> None:
    assert TpsAnalyzer.classify(17.9) == TpsState.DEGRADED
    assert TpsAnalyzer.classify(15.0) == TpsState.DEGRADED


def test_classify_stressed() -> None:
    assert TpsAnalyzer.classify(14.9) == TpsState.STRESSED
    assert TpsAnalyzer.classify(10.0) == TpsState.STRESSED


def test_classify_critical() -> None:
    assert TpsAnalyzer.classify(9.9) == TpsState.CRITICAL
    assert TpsAnalyzer.classify(0.0) == TpsState.CRITICAL


# ── trend ─────────────────────────────────────────────────────────────────────

def test_trend_stable_on_empty() -> None:
    assert TpsAnalyzer.trend([]) == TpsTrend.STABLE


def test_trend_stable_on_single() -> None:
    assert TpsAnalyzer.trend([20.0]) == TpsTrend.STABLE


def test_trend_falling() -> None:
    history = [20.0, 19.0, 18.0, 16.0, 14.0]
    assert TpsAnalyzer.trend(history) == TpsTrend.FALLING


def test_trend_rising() -> None:
    history = [10.0, 12.0, 15.0, 18.0, 20.0]
    assert TpsAnalyzer.trend(history) == TpsTrend.RISING


def test_trend_stable_small_delta() -> None:
    history = [20.0, 20.1, 19.9, 20.0, 20.2]
    assert TpsAnalyzer.trend(history) == TpsTrend.STABLE
