"""
tests/unit/test_context_builder.py — unit tests for ContextBuilder.
"""
from __future__ import annotations

import time

import pytest

from src.reason.context_builder import ContextBuilder


class TestForChatModeration:

    def test_contains_message(self) -> None:
        ctx = ContextBuilder.for_chat_moderation(
            message="hello!",
            player_name="Alice",
            player_uuid="uuid-1",
            recent_warnings=[],
            trust_score=75.0,
            world="world",
        )
        assert ctx["message"] == "hello!"

    def test_trust_score_rounded(self) -> None:
        ctx = ContextBuilder.for_chat_moderation(
            message="hi",
            player_name="Bob",
            player_uuid="uuid-2",
            recent_warnings=[],
            trust_score=77.777,
            world="nether",
        )
        assert ctx["player"]["trust_score"] == 77.8

    def test_recent_warnings_count(self) -> None:
        from src.memory.models import WarningRecord
        warns = [
            WarningRecord(id=str(i), player_uuid="u", player_name="u", action_type="warn", reason="r",
                          timestamp=time.time(), issued_by="agent")
            for i in range(3)
        ]
        ctx = ContextBuilder.for_chat_moderation(
            "msg", "P", "uuid", warns, 50.0, "world"
        )
        assert ctx["player"]["recent_warnings"] == 3


class TestForGriefAssessment:

    def test_block_log_capped_at_20(self) -> None:
        blocks = [{"material": "stone"}] * 50
        ctx = ContextBuilder.for_grief_assessment(
            player_uuid="u", player_name="P",
            grief_score=35.0, block_log=blocks,
            trust_score=50.0, recent_warnings=[],
        )
        assert len(ctx["recent_block_breaks"]) == 20

    def test_grief_score_present(self) -> None:
        ctx = ContextBuilder.for_grief_assessment(
            player_uuid="u", player_name="P",
            grief_score=42.5, block_log=[],
            trust_score=50.0, recent_warnings=[],
        )
        assert ctx["grief_score"] == pytest.approx(42.5)


class TestForTpsRecovery:

    def _snap(self, tps: float = 13.0):
        from src.observe.models import ServerSnapshot, TpsState, TpsTrend
        return ServerSnapshot(
            timestamp=time.time(),
            tps_1m=tps, tps_5m=tps, tps_15m=tps,
            online_player_count=3,
            tps_state=TpsState.STRESSED,
            tps_trend=TpsTrend.FALLING,
        )

    def test_tps_values_present(self) -> None:
        ctx = ContextBuilder.for_tps_recovery(self._snap(13.0))
        assert ctx["tps_1m"] == 13.0
        assert ctx["tps_5m"] == 13.0

    def test_tps_state_string(self) -> None:
        ctx = ContextBuilder.for_tps_recovery(self._snap())
        assert ctx["tps_state"] == "stressed"

    def test_worlds_list(self) -> None:
        from src.observe.models import ServerSnapshot, TpsState, TpsTrend, WorldState
        snap = ServerSnapshot(
            timestamp=time.time(),
            tps_1m=20.0, tps_5m=20.0, tps_15m=20.0,
            online_player_count=2,
            tps_state=TpsState.HEALTHY,
            tps_trend=TpsTrend.STABLE,
            worlds=[WorldState(name="world", environment="normal", loaded_chunks=100,
                               entity_count=200, players_in_world=2)],
        )
        ctx = ContextBuilder.for_tps_recovery(snap)
        assert len(ctx["worlds"]) == 1
        assert ctx["worlds"][0]["name"] == "world"


class TestForServerDiagnostics:

    def test_includes_recent_action_count(self) -> None:
        from src.observe.models import ServerSnapshot, TpsState, TpsTrend
        snap = ServerSnapshot(
            timestamp=time.time(),
            tps_1m=20.0, tps_5m=20.0, tps_15m=20.0,
            online_player_count=1,
            tps_state=TpsState.HEALTHY,
            tps_trend=TpsTrend.STABLE,
        )
        ctx = ContextBuilder.for_server_diagnostics(snapshot=snap, recent_action_count=7)
        assert ctx["recent_agent_actions"] == 7


class TestForPlayerInteraction:

    def test_new_player(self) -> None:
        ctx = ContextBuilder.for_player_interaction(
            event_type="player_join",
            player_name="NewPlayer",
            player_uuid="np-uuid",
            is_new_player=True,
            days_since_last_seen=None,
        )
        assert ctx["player"]["is_new"] is True
        assert ctx["player"]["days_since_last_seen"] is None

    def test_returning_player_days_rounded(self) -> None:
        ctx = ContextBuilder.for_player_interaction(
            event_type="player_join",
            player_name="OldPlayer",
            player_uuid="op-uuid",
            is_new_player=False,
            days_since_last_seen=3.555,
        )
        assert ctx["player"]["days_since_last_seen"] == pytest.approx(3.6)
