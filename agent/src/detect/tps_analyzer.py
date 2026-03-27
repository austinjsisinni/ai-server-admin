"""
TPS Analyzer — determines TPS state and trend from observe history.

TPS State Machine:
  HEALTHY  ≥ 18.0
  DEGRADED  15.0 – 17.99
  STRESSED  10.0 – 14.99
  CRITICAL  < 10.0
"""
from __future__ import annotations

from src.observe.models import TpsState, TpsTrend


class TpsAnalyzer:
    """
    Stateless TPS classifier.  Pass the history of recent TPS readings
    (oldest to newest) to get a state + trend.
    """

    @staticmethod
    def classify(tps: float) -> TpsState:
        if tps >= 18.0:
            return TpsState.HEALTHY
        if tps >= 15.0:
            return TpsState.DEGRADED
        if tps >= 10.0:
            return TpsState.STRESSED
        return TpsState.CRITICAL

    @staticmethod
    def trend(history: list[float], window: int = 5) -> TpsTrend:
        """
        Compute trend from the last *window* readings.

        Returns FALLING if the last half of the window averages lower than the
        first half, RISING if higher, and STABLE if the difference is <= 0.5.
        """
        if len(history) < 2:
            return TpsTrend.STABLE

        recent = history[-window:] if len(history) >= window else history
        n = len(recent)
        mid = n // 2
        if mid == 0:
            return TpsTrend.STABLE

        first_half = sum(recent[:mid]) / mid
        second_half = sum(recent[mid:]) / (n - mid)
        delta = second_half - first_half

        if delta < -0.5:
            return TpsTrend.FALLING
        if delta > 0.5:
            return TpsTrend.RISING
        return TpsTrend.STABLE
