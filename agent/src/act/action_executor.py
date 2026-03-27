"""
ActionExecutor — runs an AgentAction through the full pipeline:
  1. Policy check
  2. Escalation check
  3. Governor rate-limit/cooldown check
  4. Pre-snapshot (for mutations)
  5. Execute via MCP client
  6. Record to StateStore
  7. Return CompletedAction

All steps are logged with structlog.
"""
from __future__ import annotations

import time
import uuid
from typing import TYPE_CHECKING, Any

import structlog

from src.act.models import AgentAction, CompletedAction, PolicyDecision, PolicyResult
from src.memory.models import AgentActionRecord

if TYPE_CHECKING:
    from src.interfaces import IActionGovernor, IMcpClient, IPolicyEngine, IStateStore
    from src.policy.escalation import EscalationEngine

log = structlog.get_logger(__name__)


class ActionExecutor:
    """
    Executes an AgentAction through the full validated pipeline.
    Returns a CompletedAction regardless of success or failure.
    """

    def __init__(
        self,
        client: "IMcpClient",
        policy: "IPolicyEngine",
        escalation: "EscalationEngine",
        governor: "IActionGovernor",
        store: "IStateStore",
    ) -> None:
        self._client = client
        self._policy = policy
        self._escalation = escalation
        self._governor = governor
        self._store = store

    async def execute(self, action: AgentAction) -> CompletedAction:
        log.info(
            "executor.start",
            action_type=action.action_type,
            target=action.target,
            loop=action.loop_source,
        )

        # ── 1. Policy check ────────────────────────────────────────────────
        policy_result = self._policy.check(action)
        if policy_result.decision == PolicyDecision.BLOCK:
            if policy_result.modified_action:
                # Substitute downgraded action and re-check
                action = policy_result.modified_action
                policy_result = self._policy.check(action)
                if policy_result.decision == PolicyDecision.BLOCK:
                    return self._blocked(action, policy_result, "policy")
            else:
                return self._blocked(action, policy_result, "policy")

        # ── 2. Escalation check ────────────────────────────────────────────
        esc_result = self._escalation.check_escalation(action)
        if esc_result.decision == PolicyDecision.BLOCK:
            if esc_result.modified_action:
                action = esc_result.modified_action
                # Re-run policy on the downgraded action
                policy_result = self._policy.check(action)
                if policy_result.decision == PolicyDecision.BLOCK:
                    return self._blocked(action, policy_result, "escalation→policy")
            else:
                return self._blocked(action, esc_result, "escalation")

        # ── 3. Governor (rate limit + cooldown) ────────────────────────────
        allowed, deny_reason = self._governor.may_execute(action)
        if not allowed:
            fake_block = PolicyResult(decision=PolicyDecision.BLOCK, reason=deny_reason)
            return self._blocked(action, fake_block, "governor")

        # ── 4. Execute ─────────────────────────────────────────────────────
        output, success = await self._do_execute(action)

        # ── 5. Record governor + audit ─────────────────────────────────────
        self._governor.record_action(action)
        record = AgentActionRecord(
            id=str(uuid.uuid4()),
            timestamp=time.time(),
            action_type=action.action_type,
            target=action.target,
            detail=action.reason or str(action.parameters),
            success=success,
            result_summary=output[:200],
            loop_source=action.loop_source,
        )
        self._store.add_action(record)

        log.info(
            "executor.completed",
            action_type=action.action_type,
            success=success,
            output_len=len(output),
        )

        return CompletedAction(
            action=action,
            policy_result=policy_result,
            success=success,
            output=output,
            timestamp=record.timestamp,
        )

    # ── Private helpers ───────────────────────────────────────────────────────

    async def _do_execute(self, action: AgentAction) -> tuple[str, bool]:
        """Dispatch to the appropriate MCP client method."""
        try:
            if action.action_type == "execute_command":
                cmd = action.target or action.parameters.get("command", "")
                result = await self._client.execute_command(cmd)
                return result.output, result.success

            # All other actions hit the mutate endpoint
            params = {**(action.parameters or {})}
            if action.target:
                params.setdefault("player_uuid", action.target)
            result = await self._client.mutate(action.action_type, params)
            return result.message, result.success

        except Exception as exc:
            log.error("executor.api_error", action_type=action.action_type, error=str(exc))
            return str(exc), False

    def _blocked(
        self,
        action: AgentAction,
        result: PolicyResult,
        gate: str,
    ) -> CompletedAction:
        log.warning(
            "executor.blocked",
            gate=gate,
            action_type=action.action_type,
            reason=result.reason,
        )
        record = AgentActionRecord(
            id=str(uuid.uuid4()),
            timestamp=time.time(),
            action_type=action.action_type,
            target=action.target,
            detail=f"[BLOCKED by {gate}] {result.reason}",
            success=False,
            result_summary=f"blocked: {result.reason[:100]}",
            loop_source=action.loop_source,
        )
        self._store.add_action(record)
        return CompletedAction(
            action=action,
            policy_result=result,
            success=False,
            output=f"blocked by {gate}: {result.reason}",
            timestamp=record.timestamp,
        )
