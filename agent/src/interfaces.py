"""
Abstract base classes (interfaces) for every major subsystem.
Concrete implementations depend on these; tests use mock implementations.

Design rule: All ABCs are defined here so that a single import provides
every interface contract needed by consumers, avoiding circular imports.
"""
from __future__ import annotations

from abc import ABC, abstractmethod
from typing import TYPE_CHECKING, Any, AsyncIterator

if TYPE_CHECKING:
    from src.act.models import AgentAction, CompletedAction, PolicyResult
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
    from src.events.models import ServerEvent
    from src.memory.models import AgentActionRecord, PlayerRecord, WarningRecord
    from src.observe.models import ServerSnapshot


# ── State Store ───────────────────────────────────────────────────────────────

class IStateStore(ABC):
    """Manages all persistent agent state: players, warnings, actions."""

    @abstractmethod
    async def load_from_disk(self) -> None:
        """Load all state from JSON files on disk.  Call once at startup."""

    @abstractmethod
    async def flush_to_disk(self) -> None:
        """Atomically persist all in-memory state to JSON files."""

    @abstractmethod
    def get_player(self, uuid: str) -> "PlayerRecord | None":
        """Return the PlayerRecord for this UUID, or None if unknown."""

    @abstractmethod
    def upsert_player(self, record: "PlayerRecord") -> None:
        """Insert or overwrite a PlayerRecord."""

    @abstractmethod
    def add_warning(self, warning: "WarningRecord") -> None:
        """Append a warning and update the player's warning_count."""

    @abstractmethod
    def add_action(self, action: "AgentActionRecord") -> None:
        """Append an action record to the audit ring."""

    @abstractmethod
    def get_warnings_for_player(self, uuid: str, days: float) -> list["WarningRecord"]:
        """Return all warnings for the player issued in the last *days* days."""

    @abstractmethod
    def all_players(self) -> list["PlayerRecord"]:
        """Return a snapshot list of all known players."""

    @abstractmethod
    def recent_actions(self, limit: int = 50) -> list["AgentActionRecord"]:
        """Return the *limit* most-recent action records."""


# ── MCP Client ────────────────────────────────────────────────────────────────

class IMcpClient(ABC):
    """HTTP client for the mcp-ai-tooling plugin REST API."""

    @abstractmethod
    async def ping(self) -> "PingResponse":
        """GET /api/v1/ping"""

    @abstractmethod
    async def health(self) -> "HealthResponse":
        """GET /api/v1/health"""

    @abstractmethod
    async def server_status(self) -> "ServerStatusResponse":
        """GET /api/v1/server/status"""

    @abstractmethod
    async def server_players(self) -> "PlayerListResponse":
        """GET /api/v1/server/players"""

    @abstractmethod
    async def list_worlds(self) -> "WorldListResponse":
        """GET /api/v1/server/worlds"""

    @abstractmethod
    async def catalog(self) -> "CatalogResponse":
        """GET /api/v1/catalog"""

    @abstractmethod
    async def execute_command(self, command: str) -> "CommandResult":
        """POST /api/v1/execute  — run a server command."""

    @abstractmethod
    async def mutate(self, tool_name: str, parameters: dict[str, Any]) -> "MutationResult":
        """POST /api/v1/mutate/<tool_name>  — call a plugin tool."""

    @abstractmethod
    def open_sse_stream(self) -> AsyncIterator["ServerEvent"]:
        """Return an async iterator of ServerEvents from the SSE endpoint."""


# ── LLM Engine ────────────────────────────────────────────────────────────────

class ILlmEngine(ABC):
    """Invokes the language model with a skill prompt and structured context."""

    @abstractmethod
    async def invoke_skill(
        self,
        skill_id: str,
        context: dict[str, Any],
    ) -> dict[str, Any]:
        """
        Choose the appropriate skill prompt, call the LLM, and return the
        structured tool-call response as a plain dict.

        Raises:
            LlmError: If the LLM could not be reached or returned malformed output.
        """

    @abstractmethod
    async def test_connectivity(self) -> bool:
        """Return True if the LLM API is reachable."""


# ── Policy Engine ─────────────────────────────────────────────────────────────

class IPolicyEngine(ABC):
    """Evaluates whether an AgentAction is permitted under the hard rules."""

    @abstractmethod
    def check(self, action: "AgentAction") -> "PolicyResult":
        """
        Return a PolicyResult with decision=ALLOW or BLOCK.
        May replace action_type/parameters (e.g., downgrade severity).
        """


# ── Action Governor ───────────────────────────────────────────────────────────

class IActionGovernor(ABC):
    """
    Rate-limit and cooldown gate.
    Sits between the policy engine and the action executor.
    """

    @abstractmethod
    def may_execute(self, action: "AgentAction") -> tuple[bool, str]:
        """
        Return (True, "") if the action is within rate limits and cooldowns.
        Return (False, reason) otherwise.
        """

    @abstractmethod
    def record_action(self, action: "AgentAction") -> None:
        """Record a successfully admitted action for rate-limit accounting."""
