"""
LlmEngine — Anthropic Claude SDK wrapper using structured tool calls.

Design rules:
- The LLM ALWAYS responds via a structured tool call, never free text
- If confidence < 0.7, the caller's action severity is downgraded (handled by callers)
- All errors are raised as LlmError
- API key is read from config, never hardcoded
"""
from __future__ import annotations

import json
from typing import Any

import anthropic
import structlog

from src.interfaces import ILlmEngine
from src.reason.tool_registry import ToolRegistry
from src.skills.base import SkillRegistry

log = structlog.get_logger(__name__)


class LlmError(Exception):
    """Raised when the LLM cannot be reached or returns unusable output."""


class LlmEngine(ILlmEngine):
    """
    Concrete Anthropic-backed LLM engine.

    Usage:
        engine = LlmEngine.from_config(cfg)
        result = await engine.invoke_skill("chat_moderation", context)
    """

    def __init__(
        self,
        api_key: str,
        model: str = "claude-sonnet-4-20250514",
        temperature: float = 0.3,
        max_tokens: int = 1024,
    ) -> None:
        self._client = anthropic.AsyncAnthropic(api_key=api_key)
        self._model = model
        self._temperature = temperature
        self._max_tokens = max_tokens

    @classmethod
    def from_config(cls, cfg: dict[str, Any]) -> "LlmEngine":
        llm_cfg = cfg["llm"]
        return cls(
            api_key=llm_cfg["api_key"],
            model=llm_cfg.get("model", "claude-sonnet-4-20250514"),
            temperature=float(llm_cfg.get("temperature", 0.3)),
        )

    # ── ILlmEngine implementation ─────────────────────────────────────────────

    async def invoke_skill(self, skill_id: str, context: dict[str, Any]) -> dict[str, Any]:
        skill = SkillRegistry.get(skill_id)
        tools = ToolRegistry.for_skill(skill.allowed_tools)

        user_message = json.dumps(context, indent=2)

        try:
            response = await self._client.messages.create(
                model=self._model,
                max_tokens=self._max_tokens,
                system=skill.system_prompt,
                tools=tools,
                tool_choice={"type": "any"},   # Force a tool call
                messages=[{"role": "user", "content": user_message}],
            )
        except anthropic.APIError as exc:
            raise LlmError(f"Anthropic API error: {exc}") from exc

        # Extract the first tool use block
        for block in response.content:
            if block.type == "tool_use":
                result = {"action": block.name, **block.input}
                log.debug(
                    "llm.tool_call",
                    skill=skill_id,
                    action=block.name,
                    confidence=result.get("confidence", "?"),
                )
                return result

        # No tool call in response — this violates the design contract
        raise LlmError(
            f"LLM did not return a tool call for skill '{skill_id}'. "
            f"Stop reason: {response.stop_reason}"
        )

    async def test_connectivity(self) -> bool:
        try:
            await self._client.messages.create(
                model=self._model,
                max_tokens=10,
                messages=[{"role": "user", "content": "ping"}],
            )
            return True
        except anthropic.APIError:
            return False
