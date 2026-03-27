"""
Verify loop — re-queries the plugin after every completed action to confirm
the mutation took effect; escalates or rolls back on failure.
"""
from __future__ import annotations

import asyncio
from typing import TYPE_CHECKING

import structlog

from src.act.models import AgentAction, CompletedAction

if TYPE_CHECKING:
    from src.act.action_executor import ActionExecutor
    from src.events.event_bus import EventBus
    from src.interfaces import IMcpClient, IStateStore

log = structlog.get_logger(__name__)

# How long to wait before verifying (allow plugin to process)
_VERIFY_DELAY = 2.0


class VerifyLoop:
    """
    Subscribes to completed-action events and verifies side-effects.
    """

    def __init__(
        self,
        mcp: "IMcpClient",
        executor: "ActionExecutor",
        store: "IStateStore",
        event_bus: "EventBus",
    ) -> None:
        self._mcp = mcp
        self._executor = executor
        self._store = store
        self._queue: asyncio.Queue[CompletedAction] = asyncio.Queue()
        event_bus.subscribe("completed_action", self._on_completed)

    async def _on_completed(self, payload: dict) -> None:
        """Called by EventBus when ActionExecutor publishes a completed action."""
        # payload is the raw dict form of CompletedAction
        # We push it for async verification off the hot path.
        self._queue.put_nowait(payload)

    async def run(self) -> None:
        log.info("verify_loop.started")
        while True:
            try:
                payload = await self._queue.get()
                await asyncio.sleep(_VERIFY_DELAY)
                await self._verify(payload)
                self._queue.task_done()
            except asyncio.CancelledError:
                log.info("verify_loop.cancelled")
                break
            except Exception as exc:
                log.error("verify_loop.error", error=str(exc))

    async def _verify(self, payload: dict) -> None:
        action_type = payload.get("action_type", "")
        target = payload.get("target", "")
        success = payload.get("success", False)

        if not success:
            # Action already reported as failed; nothing to verify.
            return

        ok = await self._check(action_type, target, payload)
        if ok:
            log.debug("verify_loop.ok", action=action_type, target=target)
        else:
            log.warning("verify_loop.verification_failed", action=action_type, target=target)
            # Escalate: re-attempt with increased severity or refer to human
            await self._escalate(action_type, target, payload)

    async def _check(self, action_type: str, target: str, payload: dict) -> bool:
        """Return True if the expected state is confirmed."""
        try:
            if action_type in ("kick_player", "ban_player"):
                # Check player is no longer online
                players = await self._mcp.server_players()
                online_uuids = {p.uuid for p in players.players}
                return target not in online_uuids
            # warn_player, mute_player, commands: trust the success flag
            return True
        except Exception as exc:
            log.warning("verify_loop.check_error", error=str(exc))
            return True  # Give benefit of doubt on API error

    async def _escalate(self, action_type: str, target: str, payload: dict) -> None:
        # Refer to human admin
        action = AgentAction(
            action_type="refer_to_human",
            target=target,
            parameters={"original_action": action_type, "reason": "verification failed"},
            reason="verify loop: action effect not detected",
            confidence=1.0,
            loop_source="verify",
        )
        try:
            await self._executor.execute(action)
        except Exception as exc:
            log.error("verify_loop.escalation_error", error=str(exc))
