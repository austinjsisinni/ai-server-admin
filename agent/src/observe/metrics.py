"""
MetricsComputer — derives a ServerSnapshot from raw API responses.
"""
from __future__ import annotations

import time

from src.client.models import PlayerListResponse, ServerStatusResponse, WorldListResponse
from src.detect.tps_analyzer import TpsAnalyzer
from src.observe.models import PlayerState, ServerSnapshot, WorldState


class MetricsComputer:
    """Builds a ServerSnapshot from raw API response objects."""

    def __init__(self) -> None:
        self._tps_history: list[float] = []

    def build_snapshot(
        self,
        status: ServerStatusResponse,
        players: PlayerListResponse,
        worlds: WorldListResponse,
    ) -> ServerSnapshot:
        tps = status.tps_1m
        self._tps_history.append(tps)
        if len(self._tps_history) > 30:
            self._tps_history.pop(0)

        tps_state = TpsAnalyzer.classify(tps)
        tps_trend = TpsAnalyzer.trend(self._tps_history)

        player_states = [
            PlayerState(
                uuid=p.uuid,
                name=p.name,
                world=p.world,
                latency_ms=p.latency_ms,
                game_mode=p.game_mode,
            )
            for p in players.players
        ]

        world_states = [
            WorldState(
                name=w.name,
                environment=w.environment,
                loaded_chunks=w.loaded_chunks,
                entity_count=w.entity_count,
                players_in_world=w.players_in_world,
            )
            for w in worlds.worlds
        ]

        return ServerSnapshot(
            timestamp=time.time(),
            tps_1m=status.tps_1m,
            tps_5m=status.tps_5m,
            tps_15m=status.tps_15m,
            online_player_count=status.online_players,
            max_player_count=status.max_players,
            memory_used_mb=status.memory_used_mb,
            memory_max_mb=status.memory_max_mb,
            uptime_seconds=status.uptime_seconds,
            players=player_states,
            worlds=world_states,
            tps_state=tps_state,
            tps_trend=tps_trend,
        )
