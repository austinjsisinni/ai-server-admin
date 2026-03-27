"""
tests/unit/test_logging_setup.py — smoke tests for logging_setup.setup_logging().
"""
from __future__ import annotations

import logging

import pytest

from src.util.logging_setup import setup_logging


class TestSetupLogging:

    def test_json_format_sets_root_level(self) -> None:
        """setup_logging(fmt='json') configures the root logger at the correct level."""
        setup_logging(level="WARNING", fmt="json")
        root = logging.getLogger()
        assert root.level == logging.WARNING

    def test_console_format_does_not_crash(self) -> None:
        """setup_logging with non-json format runs without error."""
        setup_logging(level="DEBUG", fmt="console")
        root = logging.getLogger()
        assert root.level == logging.DEBUG

    def test_invalid_level_falls_back_to_info(self) -> None:
        """An unknown level string falls back to INFO silently."""
        setup_logging(level="NOTAREAL", fmt="json")
        root = logging.getLogger()
        # getattr() returns INFO (20) when level string not found
        assert root.level == logging.INFO

    def test_idempotent_multiple_calls(self) -> None:
        """Calling setup_logging twice in a row does not raise."""
        setup_logging(level="INFO", fmt="json")
        setup_logging(level="DEBUG", fmt="json")
        root = logging.getLogger()
        assert root.level == logging.DEBUG
