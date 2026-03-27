"""
Root conftest.py — shared fixtures and test infrastructure.

Design:
- MockMcpClient: synchronous fixture implementing IMcpClient with canned responses
- MockLlmEngine: returns deterministic structured tool-call dicts
- FrozenClock: injectable time source for deterministic time-dependent tests
- All LLM calls are mocked — no real API keys required
"""
from __future__ import annotations

import time
from typing import Any, AsyncIterator
from unittest.mock import AsyncMock, MagicMock

import pytest

from src.act.models import AgentAction, PolicyDecision, PolicyResult
from src.client.models import (
    CatalogResponse,
    CommandResult,
    HealthResponse,
    MutationResult,
    PingResponse,
    PlayerListResponse,
    ServerStatusResponse,
    WorldListResponse,
)
from src.events.models import Priority, ServerEvent
from src.interfaces import IActionGovernor, ILlmEngine, IMcpClient, IPolicyEngine, IStateStore
from src.memory.models import AgentActionRecord, PlayerRecord, WarningRecord
from src.memory.state_store import StateStore


# ── FrozenClock ───────────────────────────────────────────────────────────────

class FrozenClock:
    """Injectable time source.  Advance manually in tests."""

    def __init__(self, start: float | None = None) -> None:
        self._now = start if start is not None else time.time()

    def now(self) -> float:
        return self._now

    def advance(self, seconds: float) -> None:
        self._now += seconds


@pytest.fixture
def frozen_clock() -> FrozenClock:
    return FrozenClock(start=1_700_000_000.0)


# ── MockMcpClient ─────────────────────────────────────────────────────────────

class MockMcpClient(IMcpClient):
    """Controllable fake MCP client for unit and integration tests."""

    def __init__(self) -> None:
        self.ping_response = PingResponse(status="ok", version="1.0.0")
        self.health_response = HealthResponse(
            status="ok", tps=20.0, online_players=3, max_players=20, uptime_seconds=3600
        )
        self.status_response = ServerStatusResponse(
            server_name="TestServer",
            version="1.20.1",
            online_players=3,
            max_players=20,
            tps_1m=20.0,
            tps_5m=19.5,
            tps_15m=19.0,
            uptime_seconds=3600,
            memory_used_mb=2048,
            memory_max_mb=8192,
        )
        self.player_list_response = PlayerListResponse(count=0, players=[])
        self.world_list_response = WorldListResponse(worlds=[])
        self.catalog_response = CatalogResponse(tools=[])
        self.command_result = CommandResult(success=True, output="", exit_code=0)
        self.mutation_result = MutationResult(success=True, message="ok")

        # Call tracking
        self.execute_calls: list[str] = []
        self.mutate_calls: list[tuple[str, dict]] = []

    async def ping(self) -> PingResponse:
        return self.ping_response

    async def health(self) -> HealthResponse:
        return self.health_response

    async def server_status(self) -> ServerStatusResponse:
        return self.status_response

    async def server_players(self) -> PlayerListResponse:
        return self.player_list_response

    async def list_worlds(self) -> WorldListResponse:
        return self.world_list_response

    async def catalog(self) -> CatalogResponse:
        return self.catalog_response

    async def execute_command(self, command: str) -> CommandResult:
        self.execute_calls.append(command)
        return self.command_result

    async def mutate(self, tool_name: str, parameters: dict[str, Any]) -> MutationResult:
        self.mutate_calls.append((tool_name, parameters))
        return self.mutation_result

    async def open_sse_stream(self) -> AsyncIterator[ServerEvent]:  # type: ignore[override]
        # Default: empty stream (tests override as needed)
        return
        yield  # make it an async generator


@pytest.fixture
def mock_mcp() -> MockMcpClient:
    return MockMcpClient()


# ── MockLlmEngine ─────────────────────────────────────────────────────────────

class MockLlmEngine(ILlmEngine):
    """Returns deterministic tool-call responses for skill invocations."""

    def __init__(self) -> None:
        # Map skill_id → response dict.  Set per-test.
        self.responses: dict[str, dict[str, Any]] = {}
        self.calls: list[tuple[str, dict]] = []

    async def invoke_skill(self, skill_id: str, context: dict[str, Any]) -> dict[str, Any]:
        self.calls.append((skill_id, context))
        if skill_id in self.responses:
            return self.responses[skill_id]
        # Default: safe no-op
        return {
            "action": "no_action",
            "reasoning": "mock default",
            "confidence": 1.0,
        }

    async def test_connectivity(self) -> bool:
        return True


@pytest.fixture
def mock_llm() -> MockLlmEngine:
    return MockLlmEngine()


# ── MockPolicyEngine ──────────────────────────────────────────────────────────

class MockPolicyEngine(IPolicyEngine):
    """Always ALLOWs by default; set block=True to block all actions."""

    def __init__(self, block: bool = False, block_reason: str = "blocked") -> None:
        self._block = block
        self._block_reason = block_reason

    def check(self, action: AgentAction) -> PolicyResult:
        if self._block:
            return PolicyResult(decision=PolicyDecision.BLOCK, reason=self._block_reason)
        return PolicyResult(decision=PolicyDecision.ALLOW, reason="allowed")


@pytest.fixture
def mock_policy() -> MockPolicyEngine:
    return MockPolicyEngine()


# ── MockActionGovernor ────────────────────────────────────────────────────────

class MockActionGovernor(IActionGovernor):
    """Always allows by default; rate-limit tests override may_execute directly."""

    def __init__(self, allow: bool = True, deny_reason: str = "") -> None:
        self._allow = allow
        self._deny_reason = deny_reason
        self.recorded: list[AgentAction] = []

    def may_execute(self, action: AgentAction) -> tuple[bool, str]:
        return (self._allow, "" if self._allow else self._deny_reason)

    def record_action(self, action: AgentAction) -> None:
        self.recorded.append(action)


@pytest.fixture
def mock_governor() -> MockActionGovernor:
    return MockActionGovernor()


# ── In-memory StateStore fixture ──────────────────────────────────────────────

@pytest.fixture
async def state_store(tmp_path):
    """A fully loaded StateStore backed by a temp directory."""
    store = StateStore(tmp_path)
    await store.load_from_disk()
    return store
