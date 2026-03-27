"""
tests/unit/test_tool_registry.py — unit tests for ToolRegistry.
"""
from __future__ import annotations

import pytest

from src.reason.tool_registry import ToolRegistry, ToolSchema


class TestToolRegistry:

    def test_get_returns_tool_schema(self) -> None:
        schema = ToolRegistry.get("no_action")
        assert isinstance(schema, ToolSchema)
        assert schema.name == "no_action"

    def test_get_warn_player(self) -> None:
        schema = ToolRegistry.get("warn_player")
        assert schema.name == "warn_player"
        assert "player_uuid" in schema.input_schema["properties"]

    def test_get_mute_player(self) -> None:
        schema = ToolRegistry.get("mute_player")
        assert "duration_minutes" in schema.input_schema["properties"]

    def test_get_kick_player(self) -> None:
        schema = ToolRegistry.get("kick_player")
        assert schema.name == "kick_player"

    def test_get_ban_player(self) -> None:
        schema = ToolRegistry.get("ban_player")
        assert "duration_hours" in schema.input_schema["properties"]

    def test_get_refer_to_human(self) -> None:
        schema = ToolRegistry.get("refer_to_human")
        assert "severity" in schema.input_schema["properties"]

    def test_get_unknown_raises_key_error(self) -> None:
        with pytest.raises(KeyError, match="Unknown tool"):
            ToolRegistry.get("fly_away")

    def test_all_names_returns_list(self) -> None:
        names = ToolRegistry.all_names()
        assert isinstance(names, list)
        assert len(names) > 0

    def test_all_names_includes_core_tools(self) -> None:
        names = ToolRegistry.all_names()
        for tool in ("no_action", "warn_player", "kick_player", "ban_player", "refer_to_human"):
            assert tool in names

    def test_for_skill_returns_anthropic_format(self) -> None:
        result = ToolRegistry.for_skill(["warn_player", "kick_player"])
        assert len(result) == 2
        first = result[0]
        assert "name" in first
        assert "description" in first
        assert "input_schema" in first

    def test_for_skill_unknown_tool_skipped(self) -> None:
        """Unknown tool names in the list are silently skipped."""
        result = ToolRegistry.for_skill(["warn_player", "nonexistent_tool"])
        assert len(result) == 1
        assert result[0]["name"] == "warn_player"

    def test_for_skill_empty_list_returns_empty(self) -> None:
        result = ToolRegistry.for_skill([])
        assert result == []

    def test_tool_schema_is_frozen(self) -> None:
        schema = ToolRegistry.get("kick_player")
        with pytest.raises((AttributeError, TypeError)):
            schema.name = "modified"  # type: ignore[misc]

    def test_for_skill_all_tools_roundtrip(self) -> None:
        """Every name in all_names() should produce a valid Anthropic tool dict."""
        all_names = ToolRegistry.all_names()
        result = ToolRegistry.for_skill(all_names)
        assert len(result) == len(all_names)
        for tool_dict in result:
            assert isinstance(tool_dict["name"], str)
            assert isinstance(tool_dict["description"], str)
            assert isinstance(tool_dict["input_schema"], dict)
