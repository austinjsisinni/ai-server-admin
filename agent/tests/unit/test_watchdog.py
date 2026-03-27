"""
tests/unit/test_watchdog.py — unit tests for Watchdog.
"""
from __future__ import annotations

import time
import threading

import pytest

from src.watchdog.watchdog import Watchdog


class TestWatchdog:

    def test_not_in_safe_mode_initially(self) -> None:
        """A newly created watchdog is not in safe mode."""
        w = Watchdog(interval=60.0)
        assert not w.is_safe_mode

    def test_heartbeat_keeps_out_of_safe_mode(self) -> None:
        """Calling heartbeat() resets the internal timer, preventing stall detection."""
        w = Watchdog(interval=1.0, stall_multiplier=2.0)
        w.start()
        try:
            for _ in range(3):
                time.sleep(0.5)
                w.heartbeat()
            time.sleep(0.5)
            assert not w.is_safe_mode
        finally:
            w.stop()
            w.join(timeout=3.0)

    def test_stall_enters_safe_mode(self) -> None:
        """If no heartbeat for > stall_threshold, safe mode is set."""
        stall_cb_called: list[bool] = []

        def on_stall():
            stall_cb_called.append(True)

        w = Watchdog(interval=0.2, stall_multiplier=1.5, on_stall=on_stall)
        # Don't call heartbeat — simulate stall
        w.start()
        # Wait long enough for stall to be detected: threshold = 0.2 * 1.5 = 0.3s
        # Watchdog checks every 0.2s interval, so after ~0.4s it should fire
        time.sleep(0.8)
        in_safe = w.is_safe_mode
        w.stop()
        w.join(timeout=3.0)

        assert in_safe
        assert stall_cb_called

    def test_heartbeat_clears_safe_mode(self) -> None:
        """Calling heartbeat() after safe mode is set clears it."""
        w = Watchdog(interval=0.2, stall_multiplier=1.5)
        w.start()
        time.sleep(0.8)   # let stall be detected
        assert w.is_safe_mode
        w.heartbeat()
        assert not w.is_safe_mode
        w.stop()
        w.join(timeout=3.0)

    def test_is_daemon_thread(self) -> None:
        """Watchdog runs as a daemon thread so it dies with the main process."""
        w = Watchdog()
        assert w.daemon

    def test_stop_terminates_thread(self) -> None:
        """Calling stop() causes the watchdog thread to exit cleanly."""
        w = Watchdog(interval=0.1)
        w.start()
        w.stop()
        w.join(timeout=2.0)
        assert not w.is_alive()

    def test_on_stall_exception_does_not_crash(self) -> None:
        """An exception thrown by on_stall is caught without killing the thread."""
        def bad_on_stall():
            raise RuntimeError("callback crash")

        w = Watchdog(interval=0.2, stall_multiplier=1.5, on_stall=bad_on_stall)
        w.start()
        time.sleep(0.8)  # stall should fire and swallow exception
        assert w.is_alive()  # watchdog still running
        w.stop()
        w.join(timeout=3.0)
