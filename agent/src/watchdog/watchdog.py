"""
Watchdog — a separate OS thread that monitors the asyncio event loop.
If the loop hasn't produced a heartbeat within 2× the check interval,
it flags safe mode and optionally calls an alert callback.
"""
from __future__ import annotations

import threading
import time
from typing import Callable

import structlog

log = structlog.get_logger(__name__)

_DEFAULT_INTERVAL = 15.0  # seconds between watchdog checks
_DEFAULT_STALL_MULTIPLIER = 2  # stall if no heartbeat in 2× interval


class Watchdog(threading.Thread):
    """
    Background daemon thread.  The async event loop must call
    `heartbeat()` at least once per stall window.

    If the loop stalls, `on_stall` callback is invoked (runs in watchdog
    thread — keep it short and thread-safe).
    """

    def __init__(
        self,
        interval: float = _DEFAULT_INTERVAL,
        stall_multiplier: float = _DEFAULT_STALL_MULTIPLIER,
        on_stall: Callable[[], None] | None = None,
    ) -> None:
        super().__init__(name="agent-watchdog", daemon=True)
        self._interval = interval
        self._stall_threshold = interval * stall_multiplier
        self._on_stall = on_stall
        self._last_heartbeat: float = time.monotonic()
        self._safe_mode = threading.Event()
        self._stop_event = threading.Event()

    def heartbeat(self) -> None:
        """Called from the async event loop to signal liveness."""
        self._last_heartbeat = time.monotonic()
        if self._safe_mode.is_set():
            self._safe_mode.clear()
            log.info("watchdog.recovered")

    @property
    def is_safe_mode(self) -> bool:
        return self._safe_mode.is_set()

    def stop(self) -> None:
        self._stop_event.set()

    def run(self) -> None:
        log.info("watchdog.started", interval=self._interval)
        while not self._stop_event.wait(timeout=self._interval):
            age = time.monotonic() - self._last_heartbeat
            if age > self._stall_threshold:
                if not self._safe_mode.is_set():
                    log.error(
                        "watchdog.stall_detected",
                        heartbeat_age_s=round(age, 1),
                        threshold_s=self._stall_threshold,
                    )
                    self._safe_mode.set()
                    if self._on_stall:
                        try:
                            self._on_stall()
                        except Exception as exc:
                            log.error("watchdog.on_stall_error", error=str(exc))
        log.info("watchdog.stopped")
