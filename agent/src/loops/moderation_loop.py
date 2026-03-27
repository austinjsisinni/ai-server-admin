"""
Moderation loop — consumes chat and grief events from HotMemory,
invokes LLM skills, and dispatches actions.
"""
from __future__ import annotations

import asyncio
import time
import uuid
from typing import TYPE_CHECKING

import structlog

from src.act.models import AgentAction
from src.detect.grief_detector import GriefDetector
from src.reason.context_builder import ContextBuilder

if TYPE_CHECKING:
    from src.act.action_executor import ActionExecutor
    from src.interfaces import ILlmEngine, IStateStore
    from src.memory.hot_memory import HotMemory
    from src.policy.rules_validator import ModerationRules

log = structlog.get_logger(__name__)


class ModerationLoop:
    """
    Event-driven moderation: processes the chat queue and block-break events
    that have accumulated since the last tick.
    """

    def __init__(
        self,
        hot_memory: "HotMemory",
        llm: "ILlmEngine",
        executor: "ActionExecutor",
        store: "IStateStore",
        rules: "ModerationRules",
        interval: float = 1.0,
    ) -> None:
        self._hot = hot_memory
        self._llm = llm
        self._executor = executor
        self._store = store
        self._rules = rules
        self._interval = interval
        self._grief_buffer: dict[str, list[dict]] = {}  # player_uuid → breaks

    async def run(self) -> None:
        log.info("moderation_loop.started")
        while True:
            try:
                await self._tick()
            except asyncio.CancelledError:
                log.info("moderation_loop.cancelled")
                break
            except Exception as exc:
                log.error("moderation_loop.error", error=str(exc))
            await asyncio.sleep(self._interval)

    async def _tick(self) -> None:
        await self._process_chat()

    async def _process_chat(self) -> None:
        chats = self._hot.recent_chats(limit=5)
        for msg in chats:
            player_uuid = msg.get("player_uuid", "")
            player_name = msg.get("player_name", "unknown")
            text = msg.get("message", "")
            world = msg.get("world", "world")

            if not player_uuid or not text:
                continue

            warnings = self._store.get_warnings_for_player(player_uuid, days=1.0)
            record = self._store.get_player(player_uuid)
            trust = record.trust_score if record else 50.0

            context = ContextBuilder.for_chat_moderation(
                message=text,
                player_name=player_name,
                player_uuid=player_uuid,
                recent_warnings=warnings,
                trust_score=trust,
                world=world,
            )
            try:
                result = await self._llm.invoke_skill("chat_moderation", context)
            except Exception as exc:
                log.error("moderation_loop.llm_error", error=str(exc))
                continue

            action_type = result.get("action", "no_action")
            if action_type == "no_action":
                continue

            confidence = float(result.get("confidence", 1.0))
            # Downgrade if confidence < threshold
            if confidence < self._rules.chat_llm_confidence_threshold:
                action_type = _downgrade_action(action_type)
                if action_type == "no_action":
                    continue

            action = AgentAction(
                action_type=action_type,
                target=player_uuid,
                parameters=result,
                reason=result.get("reason", "chat moderation"),
                confidence=confidence,
                loop_source="moderation",
            )
            await self._executor.execute(action)


def _downgrade_action(action_type: str) -> str:
    ladder = ["no_action", "warn_player", "mute_player", "kick_player", "ban_player"]
    try:
        idx = ladder.index(action_type)
        return ladder[max(0, idx - 1)]
    except ValueError:
        return "no_action"
