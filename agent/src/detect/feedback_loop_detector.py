"""
FeedbackLoopDetector — detects runaway action spirals.

A feedback loop is declared when the agent takes >5 actions AND
encounters >3 re-occurrences of the same problem within 60 seconds.
On detection, the agent enters safe mode.
"""
from __future__ import annotations

import time as _time_module
from collections import deque
from typing import Callable

import structlog

log = structlog.get_logger(__name__)

_DEFAULT_WINDOW = 60  # seconds
_ACTION_THRESHOLD = 5
_PROBLEM_THRESHOLD = 3


class FeedbackLoopDetector:
    """
    Slide a 60-second window over actions and problems.
    Call record_action() every time an action is taken.
    Call record_problem() every time a problem recurs.
    Call is_looping() to check whether safe mode should trigger.
    """

    def __init__(
        self,
        action_threshold: int = _ACTION_THRESHOLD,
        problem_threshold: int = _PROBLEM_THRESHOLD,
        window_seconds: float = _DEFAULT_WINDOW,
        clock: Callable[[], float] | None = None,
    ) -> None:
        self._action_thresh = action_threshold
        self._problem_thresh = problem_threshold
        self._window = window_seconds
        self._clock = clock or _time_module.time
        self._actions: deque[float] = deque()
        self._problems: deque[float] = deque()
        self._loop_detected_at: float | None = None

    def record_action(self) -> None:
        self._actions.append(self._clock())

    def record_problem(self) -> None:
        self._problems.append(self._clock())

    def is_looping(self) -> bool:
        now = self._clock()
        cutoff = now - self._window
        # Expire old entries
        while self._actions and self._actions[0] < cutoff:
            self._actions.popleft()
        while self._problems and self._problems[0] < cutoff:
            self._problems.popleft()

        looping = (
            len(self._actions) > self._action_thresh
            and len(self._problems) > self._problem_thresh
        )
        if looping and self._loop_detected_at is None:
            self._loop_detected_at = now
            log.warning(
                "feedback_loop.detected",
                actions_in_window=len(self._actions),
                problems_in_window=len(self._problems),
            )
        return looping

    def reset(self) -> None:
        """Call after entering safe mode to reset counters."""
        self._actions.clear()
        self._problems.clear()
        self._loop_detected_at = None
        log.info("feedback_loop.reset")
