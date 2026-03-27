"""
StateStore — all persistent agent state in memory, flushed to JSON on disk.

Design:
- Every in-memory mutation is synchronous (called from async context).
- Disk I/O is async (uses asyncio.to_thread for blocking writes).
- Writes are atomic: write to <file>.tmp, then os.replace().
- If a JSON file is corrupt on load, rename to <file>.corrupt.<ts> and start fresh.
"""
from __future__ import annotations

import asyncio
import json
import os
import time
import uuid
from collections import deque
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Any

import structlog

from src.interfaces import IStateStore
from src.memory.models import AgentActionRecord, PlayerRecord, WarningRecord

log = structlog.get_logger(__name__)

_PLAYERS_FILE = "players.json"
_ACTIONS_FILE = "actions.json"
_MAX_ACTION_RECORDS = 1000   # ring buffer ceiling


class StateStore(IStateStore):
    """
    Concrete in-memory state store backed by JSON files.

    Thread safety: All public methods must be called from the same event loop
    thread.  flush_to_disk() uses asyncio.to_thread for the blocking writes.
    """

    def __init__(self, state_dir: str | Path) -> None:
        self._dir = Path(state_dir)
        self._players: dict[str, PlayerRecord] = {}
        # ring-buffer of recent agent actions
        self._actions: deque[AgentActionRecord] = deque(maxlen=_MAX_ACTION_RECORDS)

    # ── IStateStore implementation ────────────────────────────────────────────

    async def load_from_disk(self) -> None:
        """Load state from disk.  Safe to call even when files don't exist."""
        self._dir.mkdir(parents=True, exist_ok=True)
        await asyncio.gather(
            asyncio.to_thread(self._load_players),
            asyncio.to_thread(self._load_actions),
        )
        log.info("state_store.loaded", players=len(self._players), actions=len(self._actions))

    async def flush_to_disk(self) -> None:
        """Atomically persist in-memory state to JSON files."""
        await asyncio.gather(
            asyncio.to_thread(self._flush_players),
            asyncio.to_thread(self._flush_actions),
        )
        log.debug("state_store.flushed")

    def get_player(self, uuid_: str) -> PlayerRecord | None:
        return self._players.get(uuid_)

    def upsert_player(self, record: PlayerRecord) -> None:
        self._players[record.uuid] = record

    def add_warning(self, warning: WarningRecord) -> None:
        record = self._players.get(warning.player_uuid)
        if record is None:
            # Create a minimal placeholder — the observe loop will fill it in
            record = PlayerRecord(
                uuid=warning.player_uuid,
                name=warning.player_name,
                first_seen=warning.timestamp,
                last_seen=warning.timestamp,
                play_seconds=0,
            )
        record.warnings.append(warning)
        record.warning_count = len(record.warnings)
        self._players[record.uuid] = record

    def add_action(self, action: AgentActionRecord) -> None:
        self._actions.append(action)

    def get_warnings_for_player(self, uuid_: str, days: float) -> list[WarningRecord]:
        record = self._players.get(uuid_)
        if record is None:
            return []
        cutoff = time.time() - days * 86400
        return [w for w in record.warnings if w.timestamp >= cutoff]

    def all_players(self) -> list[PlayerRecord]:
        return list(self._players.values())

    def recent_actions(self, limit: int = 50) -> list[AgentActionRecord]:
        items = list(self._actions)
        return items[-limit:]

    # ── Private disk I/O ──────────────────────────────────────────────────────

    def _load_players(self) -> None:
        path = self._dir / _PLAYERS_FILE
        if not path.exists():
            return
        data = _safe_load_json(path)
        if data is None:
            return
        for raw in data.get("players", []):
            try:
                warnings = [WarningRecord(**w) for w in raw.pop("warnings", [])]
                rec = PlayerRecord(**raw, warnings=warnings)
                self._players[rec.uuid] = rec
            except (TypeError, KeyError) as exc:
                log.warning("state_store.skip_corrupt_player", error=str(exc), raw=raw)

    def _load_actions(self) -> None:
        path = self._dir / _ACTIONS_FILE
        if not path.exists():
            return
        data = _safe_load_json(path)
        if data is None:
            return
        for raw in data.get("actions", []):
            try:
                self._actions.append(AgentActionRecord(**raw))
            except (TypeError, KeyError) as exc:
                log.warning("state_store.skip_corrupt_action", error=str(exc))

    def _flush_players(self) -> None:
        payload = {"players": [_player_to_dict(p) for p in self._players.values()]}
        _atomic_write(self._dir / _PLAYERS_FILE, payload)

    def _flush_actions(self) -> None:
        payload = {"actions": [asdict(a) for a in self._actions]}
        _atomic_write(self._dir / _ACTIONS_FILE, payload)


# ── Private helpers ───────────────────────────────────────────────────────────

def _player_to_dict(p: PlayerRecord) -> dict[str, Any]:
    d = asdict(p)
    return d


def _atomic_write(path: Path, data: dict[str, Any]) -> None:
    """Write *data* as JSON to *path* using a temp-file + os.replace."""
    tmp = path.with_suffix(".tmp")
    with open(tmp, "w", encoding="utf-8") as fh:
        json.dump(data, fh, indent=2)
    os.replace(tmp, path)


def _safe_load_json(path: Path) -> dict[str, Any] | None:
    """
    Load and decode a JSON file.  On failure, rename to *.corrupt.<ts>
    and return None so the caller starts with a fresh state.
    """
    try:
        with open(path, encoding="utf-8") as fh:
            return json.load(fh)
    except (json.JSONDecodeError, OSError) as exc:
        corrupt = path.with_suffix(f".corrupt.{int(time.time())}")
        try:
            os.replace(path, corrupt)
        except OSError:
            pass
        log.error("state_store.corrupt_file", path=str(path), renamed_to=str(corrupt), error=str(exc))
        return None
