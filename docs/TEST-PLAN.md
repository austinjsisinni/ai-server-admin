# AI Server Administrator — Test Plan

> Companion to `AI-SERVER-ADMIN.md` (Design Document v1.1.0-DRAFT).
> This document defines the testing strategy, boundaries, mock patterns, and test
> cases required to validate the agent implementation.

---

## Table of Contents

1. [Testing Philosophy](#1-testing-philosophy)
2. [Test Pyramid & Boundaries](#2-test-pyramid--boundaries)
3. [Mock & Fixture Strategy](#3-mock--fixture-strategy)
4. [Unit Test Specifications](#4-unit-test-specifications)
5. [Integration Test Specifications](#5-integration-test-specifications)
6. [LLM Testing Strategy](#6-llm-testing-strategy)
7. [End-to-End Smoke Tests](#7-end-to-end-smoke-tests)
8. [Test Configuration & CI](#8-test-configuration--ci)

---

## 1. Testing Philosophy

### 1.1 Three Principles

1. **Test the contracts, not the internals.** Every interface from §25.1 of the design doc
   (`IStateStore`, `IMcpClient`, `ILlmEngine`, `IPolicyEngine`, `IActionGovernor`) has a
   test suite that validates the contract. Implementations can change freely as long as
   contracts hold.

2. **The LLM is an external dependency, not a test subject.** We do not test whether
   Claude/GPT "reasons correctly." We test that the agent handles every possible LLM
   output shape (valid tool call, no tool call, malformed output, timeout) correctly.

3. **Deterministic over flaky.** Every test must produce the same result every time.
   LLM calls are always mocked in unit and integration tests. Real LLM calls only happen
   in optional smoke tests that are NOT part of CI.

### 1.2 What We Test vs. What We Don't

| We Test | We Don't Test |
| --- | --- |
| Agent correctly parses plugin API responses | Plugin itself (that's the Java project's job) |
| Policy engine blocks forbidden actions | Whether the LLM's reasoning is "good" |
| Escalation ladder enforces rung ordering | Network reliability (we mock the network) |
| State persistence round-trips correctly | File system performance |
| SSE reconnect triggers state resync | Actual SSE protocol framing (httpx handles that) |
| Governor rate limits and cooldowns | Clock accuracy (we inject time) |
| Skill prompts produce valid tool schemas | LLM model quality |

---

## 2. Test Pyramid & Boundaries

```
                    ┌─────────────┐
                    │  Smoke (E2E) │  ~5 tests, optional, needs real server + LLM
                    │  Manual/CI   │
                    ├─────────────┤
                    │ Integration  │  ~30 tests, mocked HTTP, real async loops
                    │  pytest      │
                    ├─────────────┤
                    │    Unit      │  ~120 tests, pure functions, no I/O
                    │   pytest     │
                    └─────────────┘
```

### 2.1 Boundary Definitions

| Layer | What's Real | What's Mocked | Speed |
| --- | --- | --- | --- |
| **Unit** | The class under test | All dependencies (McpClient, LLM, StateStore, clock) | < 1ms per test |
| **Integration** | Multiple classes wired together, real asyncio event loop | HTTP (httpx mocked with `respx`), LLM API, file system (tmpdir) | < 100ms per test |
| **Smoke (E2E)** | Entire agent process | Nothing — real server, real LLM, real state files | 30-60s per test |

### 2.2 Test File Structure

```
agent/
├── tests/
│   ├── conftest.py                   # Shared fixtures (see §3)
│   ├── unit/
│   │   ├── test_response_parser.py
│   │   ├── test_policy_engine.py
│   │   ├── test_action_governor.py
│   │   ├── test_escalation_engine.py
│   │   ├── test_grief_detector.py
│   │   ├── test_tps_analyzer.py
│   │   ├── test_feedback_loop_detector.py
│   │   ├── test_state_store.py
│   │   ├── test_hot_memory.py
│   │   ├── test_skill_registry.py
│   │   ├── test_tool_registry.py
│   │   ├── test_context_builder.py
│   │   ├── test_rules_validation.py
│   │   └── test_metrics.py
│   ├── integration/
│   │   ├── test_observe_loop.py
│   │   ├── test_recovery_loop.py
│   │   ├── test_moderation_loop.py
│   │   ├── test_admin_loop.py
│   │   ├── test_verify_loop.py
│   │   ├── test_memory_loop.py
│   │   ├── test_startup_sequence.py
│   │   ├── test_shutdown_sequence.py
│   │   ├── test_sse_reconnect.py
│   │   ├── test_action_pipeline.py
│   │   └── test_mcp_client.py
│   ├── smoke/
│   │   ├── test_full_agent.py
│   │   └── test_chat_moderation_e2e.py
│   └── fixtures/
│       ├── api_responses.py          # Canned plugin API responses
│       ├── sse_events.py             # Canned SSE event payloads
│       ├── llm_responses.py          # Canned LLM tool-call responses
│       ├── rules_configs.py          # Various rules.yml configurations
│       └── state_snapshots.py        # Serialized state for load/save tests
```

---

## 3. Mock & Fixture Strategy

### 3.1 McpClient Mock (for unit tests)

```python
from unittest.mock import AsyncMock

class MockMcpClient:
    """
    Drop-in replacement for McpClient. Every method is an AsyncMock
    pre-loaded with realistic default responses from fixtures.
    """
    def __init__(self):
        self.ping = AsyncMock(return_value=PingResponse(pong=True, ts=1711100000000))
        self.health = AsyncMock(return_value=HealthResponse(
            status="ok", online_players=5, max_players=20, tps_approx=19.8))
        self.server_status = AsyncMock(return_value=ServerStatusResponse(
            version="git-Paper-123 (MC: 1.21)", bukkit_version="1.21-R0.1",
            online_mode=True, online_players=5, max_players=20,
            worlds=3, plugins_loaded=12, uptime_ms=3600000))
        self.server_players = AsyncMock(return_value=PlayerListResponse(
            players=[], count=0))
        self.list_worlds = AsyncMock(return_value=WorldListResponse(worlds=[]))
        self.execute_command = AsyncMock(return_value=CommandResult(success=True))
        self.catalog = AsyncMock(return_value=CatalogResponse(
            capabilities=[], count=0, catalogVersion=1, generatedAt=""))
        self.subscribe_events = AsyncMock(return_value={"subscriptionId": "test-sub-1"})
        self.cancel_task = AsyncMock(return_value=None)
        self.unsubscribe_events = AsyncMock(return_value=None)
```

### 3.2 LLM Mock (for unit + integration tests)

```python
class MockLlmEngine:
    """
    Replaces the real LLM engine. Returns pre-configured tool-call responses.
    Allows tests to control exactly what the "LLM" decides.
    """
    def __init__(self):
        self._responses: dict[str, dict] = {}
        self.call_count = 0
        self.last_context: str | None = None

    def set_response(self, skill_id: str, response: dict):
        """Pre-configure what the LLM will return for a given skill."""
        self._responses[skill_id] = response

    async def invoke_skill(self, skill_id: str, context: str) -> dict:
        self.call_count += 1
        self.last_context = context
        if skill_id in self._responses:
            return self._responses[skill_id]
        # Default: no_action
        return {"tool": "no_action", "args": {"reason": "mock default"}}

    async def test_connectivity(self) -> bool:
        return True
```

### 3.3 Time Control (for deterministic tests)

```python
import time
from unittest.mock import patch

class FrozenClock:
    """
    Replaces datetime.utcnow() and time.time() for deterministic tests.
    Tests advance time explicitly with .advance(seconds).
    """
    def __init__(self, start_iso: str = "2026-03-22T12:00:00Z"):
        self._now = datetime.fromisoformat(start_iso.replace("Z", "+00:00"))

    def now(self) -> datetime:
        return self._now

    def advance(self, seconds: float):
        self._now += timedelta(seconds=seconds)

    def as_patch(self):
        """Returns a context manager that patches datetime.utcnow."""
        return patch("datetime.datetime.utcnow", side_effect=lambda: self._now)
```

### 3.4 HTTP Mock (for integration tests with `respx`)

```python
import respx
from httpx import Response

@pytest.fixture
def mock_mcp_api():
    """
    Mock the plugin's REST API at the HTTP level.
    Integration tests hit the real McpClient code, but httpx
    is intercepted by respx before any network call.
    """
    with respx.mock(assert_all_mocked=True) as mock:
        base = "http://127.0.0.1:8190/api/v1"

        # Default healthy responses
        mock.get(f"{base}/ping").respond(json={"pong": True, "ts": 1711100000000})
        mock.get(f"{base}/health").respond(json={
            "status": "ok", "online_players": 5, "max_players": 20, "tps_approx": 19.8})
        mock.get(f"{base}/server/status").respond(json={
            "version": "git-Paper-123", "bukkit_version": "1.21-R0.1",
            "online_mode": True, "online_players": 5, "max_players": 20,
            "worlds": 3, "plugins_loaded": 12, "uptime_ms": 3600000})
        mock.get(f"{base}/server/players").respond(json={"players": [], "count": 0})
        mock.get(f"{base}/world").respond(json={"worlds": []})
        mock.get(f"{base}/catalog").respond(json={
            "capabilities": [], "count": 0, "catalogVersion": 1, "generatedAt": ""})
        mock.post(f"{base}/commands/execute").respond(json={"success": True})

        yield mock
```

### 3.5 Shared Pytest Fixtures (`conftest.py`)

```python
import pytest
import tempfile
import asyncio

@pytest.fixture
def clock():
    return FrozenClock()

@pytest.fixture
def mock_mcp():
    return MockMcpClient()

@pytest.fixture
def mock_llm():
    return MockLlmEngine()

@pytest.fixture
def tmp_state_dir(tmp_path):
    """Temporary directory for state files. Auto-cleaned after test."""
    return str(tmp_path / "state")

@pytest.fixture
def default_rules():
    """A valid RulesSchema with production-like defaults."""
    return RulesSchema()

@pytest.fixture
def strict_rules():
    """A restrictive RulesSchema for testing policy blocks."""
    return RulesSchema(
        forbidden_actions=["kick_player", "ban_player"],
        forbidden_commands=["op", "stop", ".*creative.*"],
        rate_limits=RateLimitRules(global_max_actions_per_minute=2),
    )

@pytest.fixture
def event_loop():
    """Provide a fresh event loop for async tests."""
    loop = asyncio.new_event_loop()
    yield loop
    loop.close()
```

---

## 4. Unit Test Specifications

### 4.1 `test_response_parser.py` (~20 tests)

Tests the `ResponseParser` from §14.3 of the design doc.

| Test Case | Input | Expected |
| --- | --- | --- |
| `test_parse_200_valid_json` | 200 + valid HealthResponse JSON | `ApiResult(ok=True, data=HealthResponse(...))` |
| `test_parse_200_malformed_json` | 200 + `"not json"` | `ApiResult(ok=False, error_kind=MALFORMED)` |
| `test_parse_200_wrong_shape` | 200 + `{"unexpected": "fields"}` | `ApiResult(ok=False, error_kind=MALFORMED)` |
| `test_parse_200_extra_fields_ignored` | 200 + valid JSON with extra keys | `ApiResult(ok=True)` — extra fields silently ignored |
| `test_parse_429_with_retry_after` | 429 + `Retry-After: 30` | `ApiResult(ok=False, error_kind=RATE_LIMITED, retry_after=30)` |
| `test_parse_429_no_retry_header` | 429 + no header | `retry_after=5.0` (default) |
| `test_parse_401` | 401 | `ApiResult(ok=False, error_kind=AUTH_FAILURE)` |
| `test_parse_403` | 403 | `ApiResult(ok=False, error_kind=AUTH_FAILURE)` |
| `test_parse_400` | 400 + error body | `ApiResult(ok=False, error_kind=BAD_REQUEST, error_message contains body)` |
| `test_parse_404` | 404 | `ApiResult(ok=False, error_kind=NOT_FOUND)` |
| `test_parse_500` | 500 | `ApiResult(ok=False, error_kind=TRANSIENT)` |
| `test_parse_502` | 502 | `ApiResult(ok=False, error_kind=TRANSIENT)` |
| `test_parse_503` | 503 | `ApiResult(ok=False, error_kind=TRANSIENT)` |
| `test_from_network_error_timeout` | `httpx.ReadTimeout` | `ApiResult(ok=False, error_kind=NETWORK)` |
| `test_from_network_error_connection` | `httpx.ConnectError` | `ApiResult(ok=False, error_kind=NETWORK)` |

### 4.2 `test_policy_engine.py` (~15 tests)

Tests the `PolicyEngine` from §11.2.

| Test Case | Setup | Action | Expected |
| --- | --- | --- | --- |
| `test_allow_normal_warn` | default rules | `warn_player("griefer", ...)` | `ALLOW` |
| `test_block_forbidden_action` | `forbidden_actions=["op_player"]` | `op_player(...)` | `BLOCK` |
| `test_block_forbidden_command_exact` | `forbidden_commands=["op"]` | `execute_command("op griefer")` | `BLOCK` |
| `test_block_forbidden_command_regex` | `forbidden_commands=["give.*command_block"]` | `execute_command("give player command_block")` | `BLOCK` |
| `test_allow_non_matching_command` | `forbidden_commands=["op"]` | `execute_command("say hello")` | `ALLOW` |
| `test_block_kick_protected_player` | `protected_players=["uuid1"]` | `kick_player(target="uuid1")` | `BLOCK` |
| `test_allow_warn_protected_player` | `protected_players=["uuid1"]` | `warn_player(target="uuid1")` | `ALLOW` (warnings are informational) |
| `test_block_kick_insufficient_warnings` | `min_warnings_before_kick=2`, player has 1 warning | `kick_player` | `BLOCK` |
| `test_allow_kick_sufficient_warnings` | `min_warnings_before_kick=2`, player has 3 warnings | `kick_player` | `ALLOW` |
| `test_block_ban_exceeds_max_duration` | `ban_max_duration_hours=24` | `ban_player(duration=48)` | `BLOCK` |
| `test_allow_ban_within_duration` | `ban_max_duration_hours=24` | `ban_player(duration=12)` | `ALLOW` (if warnings sufficient) |
| `test_block_ban_insufficient_warnings` | `min_warnings_before_ban=3`, player has 2 | `ban_player` | `BLOCK` |

### 4.3 `test_action_governor.py` (~12 tests)

| Test Case | Setup | Expected |
| --- | --- | --- |
| `test_allow_under_global_limit` | 0 actions taken | `(True, "OK")` |
| `test_block_at_global_limit` | 15 actions in last minute | `(False, "Global rate limit...")` |
| `test_block_at_type_limit` | 3 kicks in last minute, limit=3 | `(False, "Type rate limit...")` |
| `test_allow_after_minute_window` | 15 actions taken, then clock.advance(61s) | `(True, "OK")` |
| `test_cooldown_blocks_same_player` | Kicked player, cooldown=300s | `(False, "Cooldown...")` |
| `test_cooldown_expires` | Kicked player, then clock.advance(301s) | `(True, "OK")` |
| `test_different_player_no_cooldown` | Kicked player A, try kick player B | `(True, "OK")` |
| `test_record_action_increments` | record 3 actions | global count = 3 |

### 4.4 `test_escalation_engine.py` (~10 tests)

| Test Case | Player History | New Event | Expected Rung |
| --- | --- | --- | --- |
| `test_first_offense_note` | No warnings | NOTE-level chat | Rung 1: Log only |
| `test_first_offense_warn` | No warnings | WARN-level chat | Rung 2: Private warning |
| `test_second_warn_still_warn` | 1 warning (24h) | WARN-level chat | Rung 2: Private warning |
| `test_third_warn_escalates_to_mute` | 3 chat warnings (24h) | WARN-level chat | Rung 3: Mute |
| `test_kick_requires_2_warnings` | 1 warning | KICK-level chat | Downgraded to WARN (insufficient history) |
| `test_kick_allowed_with_2_warnings` | 2 warnings | KICK-level chat | Rung 4: Kick |
| `test_ban_requires_3_warnings` | 2 warnings | Repeated offender | Not yet eligible for ban |
| `test_old_warnings_expire` | 3 warnings all > 7 days old | WARN-level chat | Rung 2 (old warnings don't count for escalation) |

### 4.5 `test_tps_analyzer.py` (~8 tests)

| Test Case | TPS History | Expected |
| --- | --- | --- |
| `test_healthy_state` | [20.0, 19.8, 19.9] | `TpsState.HEALTHY`, trend=STABLE |
| `test_transition_to_stressed` | [20.0, 18.0, 15.0, 13.5] | `TpsState.STRESSED`, trend=DECLINING |
| `test_transition_to_critical` | [13.5, 11.0, 9.0] | `TpsState.CRITICAL`, trend=CRITICAL |
| `test_recovering_trend` | [9.0, 11.0, 14.0, 16.0] | trend=RECOVERING |
| `test_no_transition_on_single_dip` | [20.0, 14.0, 19.5] | Stays HEALTHY (single dip, recovered) |
| `test_linear_slope_declining` | [(0, 20.0), (5, 18.0), (10, 15.0)] | slope ≈ -0.5 |
| `test_linear_slope_stable` | [(0, 19.8), (5, 19.9), (10, 20.0)] | slope ≈ 0.02 |
| `test_linear_slope_empty` | [] | slope = 0.0 |

### 4.6 `test_state_store.py` (~10 tests)

| Test Case | Operation | Expected |
| --- | --- | --- |
| `test_fresh_state_is_empty` | Create StateStore | All collections empty |
| `test_add_player_retrievable` | add_player → get_player | Returns same record |
| `test_add_warning_retrievable` | add_warning → get_warnings_for_player | Returns warning |
| `test_warnings_filtered_by_days` | Add warning 10 days ago | `get_warnings_for_player(days=7)` returns empty |
| `test_flush_creates_json_files` | Flush to tmpdir | `players.json`, `warnings.json` etc. exist |
| `test_load_restores_state` | Flush → new StateStore → load | State matches original |
| `test_load_corrupt_file_recovers` | Write garbage to `players.json` → load | Renames to `.corrupt`, starts fresh, logs warning |
| `test_load_missing_files_ok` | Empty directory → load | Empty state, no error |
| `test_emergency_dump` | Call emergency_dump | Single JSON file with all state |
| `test_prune_old_actions` | Add 60000 actions, max=50000 | Oldest 10000 removed |

### 4.7 `test_rules_validation.py` (~8 tests)

| Test Case | Input | Expected |
| --- | --- | --- |
| `test_valid_default_rules` | `RulesSchema()` | No errors |
| `test_invalid_regex_rejected` | `forbidden_commands=["[invalid"]` | Error mentioning regex |
| `test_tps_thresholds_unordered` | `critical=20, stressed=15, degraded=10` | Error about ordering |
| `test_escalation_unordered` | `mute=5, kick=2, ban=1` | Error about ordering |
| `test_unknown_safe_mode_trigger` | `safe_mode_triggers=["made_up"]` | Error listing valid values |
| `test_confidence_too_low` | `chat_llm_confidence_threshold=0.3` | Error about range |
| `test_confidence_too_high` | `chat_llm_confidence_threshold=1.5` | Error about range |

### 4.8 `test_tool_registry.py` (~6 tests)

| Test Case | Input | Expected |
| --- | --- | --- |
| `test_from_catalog_empty` | Empty catalog | Registry with count=0 |
| `test_from_catalog_populates` | 5 capabilities | count=5, all retrievable |
| `test_by_type_filters` | 3 COMMAND + 2 QUERY | `get_commands()` returns 3 |
| `test_can_execute_known` | Registry has "command.kick" | `can_execute("command.kick")` → True |
| `test_can_execute_unknown` | Registry has "command.kick" | `can_execute("command.fly")` → False |
| `test_refresh_replaces` | Build with 5, refresh with 3 | count=3 (old ones gone) |

### 4.9 `test_feedback_loop_detector.py` (~5 tests)

| Test Case | Input | Expected |
| --- | --- | --- |
| `test_no_loop_few_actions` | 2 actions, 2 problems | `is_feedback_loop()` → False |
| `test_no_loop_few_problems` | 10 actions, 1 problem | False |
| `test_loop_detected` | 6 actions then 4 problems in 60s | True |
| `test_problems_before_actions_not_loop` | 4 problems then 6 actions | False (problems came first) |
| `test_old_events_ignored` | 6 actions + 4 problems, all > 61s ago | False |

---

## 5. Integration Test Specifications

Integration tests run with a real asyncio event loop, the real `McpClient` (but with
HTTP mocked via `respx`), and real internal wiring. They verify that components work
together correctly.

### 5.1 `test_observe_loop.py` (~6 tests)

| Test Case | Setup | Expected |
| --- | --- | --- |
| `test_observe_builds_snapshot` | Mock API returns healthy data | Snapshot has correct TPS, player count, world data |
| `test_observe_publishes_to_event_bus` | Mock API returns data | EventBus receives `SnapshotUpdated` event |
| `test_observe_survives_api_error` | Mock API returns 500 on first call, 200 on second | Loop continues after error, second snapshot succeeds |
| `test_observe_handles_timeout` | Mock API times out | Loop logs warning, retries next tick |
| `test_observe_respects_interval` | Set interval=1s, run for 3.5s | ~3 snapshots built |
| `test_observe_uses_server_time` | World response has `time: 6000` | Snapshot `server_time_ticks == 6000` |

### 5.2 `test_recovery_loop.py` (~8 tests)

| Test Case | TPS Sequence | Expected |
| --- | --- | --- |
| `test_stays_healthy` | [20.0, 19.8, 20.0] | No state transitions, no actions |
| `test_healthy_to_stressed` | [20.0, 14.0, 13.5] | Transition to STRESSED, LLM consulted, recovery actions executed |
| `test_stressed_to_critical` | [14.0, 10.0, 8.0] | Transition to CRITICAL, safe mode entered |
| `test_stressed_to_recovered` | [14.0, 16.0, 19.0] | Transition back to HEALTHY, undo actions, broadcast recovery |
| `test_feedback_loop_enters_safe_mode` | Agent action → TPS drop → repeat | FeedbackLoopDetector triggers, safe mode entered |
| `test_llm_failure_uses_code_fallback` | TPS=13, LLM mock raises | Code-driven fallback: clear items + reduce mob cap |
| `test_recovery_actions_go_through_governor` | TPS=13, governor limit reached | Actions deferred, not executed |
| `test_recovery_actions_verified` | TPS=13, actions executed | Verify loop confirms command success |

### 5.3 `test_moderation_loop.py` (~8 tests)

| Test Case | Event | LLM Response | Expected |
| --- | --- | --- | --- |
| `test_safe_message_no_action` | Chat: "hello everyone" | classify_chat: SAFE, 0.95 | No action taken |
| `test_warn_message_sends_warning` | Chat: "you suck" | classify_chat: WARN, 0.85 | `execute_command("msg player ...")` called |
| `test_low_confidence_downgrades` | Chat: "ambiguous" | classify_chat: KICK, 0.55 | Downgraded to WARN (below 0.7 threshold) |
| `test_mute_after_repeated_warns` | Player has 3 chat warnings | classify_chat: WARN | Escalated to MUTE |
| `test_grief_auto_handled` | Grief score 60.0 | (LLM not called) | Code handles directly (above auto threshold) |
| `test_grief_llm_consulted` | Grief score 35.0 | classify_grief: SUSPICIOUS | Monitor, no action |
| `test_synthetic_event_ignored` | Synthetic PlayerJoinEvent | — | No welcome message (synthetic flag) |
| `test_protected_player_not_kicked` | Chat: extreme toxicity | classify_chat: KICK, 0.99 | Policy BLOCKS kick (protected player) |

### 5.4 `test_startup_sequence.py` (~5 tests)

| Test Case | Setup | Expected |
| --- | --- | --- |
| `test_successful_startup` | All mocks healthy | All 9 steps complete, agent returned |
| `test_startup_fails_on_unreachable_api` | Ping mock returns ConnectionError | Startup aborts after retry, no loops started |
| `test_startup_llm_down_degrades` | LLM mock raises | Startup completes with `llm_available=False` |
| `test_startup_loads_state_from_disk` | Pre-populate state files | Agent's StateStore has loaded data |
| `test_startup_corrupt_state_recovers` | Corrupt `players.json` | Agent starts with empty state, corrupt file renamed |

### 5.5 `test_shutdown_sequence.py` (~5 tests)

| Test Case | Setup | Expected |
| --- | --- | --- |
| `test_graceful_shutdown_flushes_state` | Agent running with in-memory state | State files written to disk |
| `test_shutdown_cancels_tasks` | Agent has 2 scheduled tasks | `cancel_task` called twice |
| `test_shutdown_unsubscribes_sse` | Agent has SSE subscription | `unsubscribe_events` called |
| `test_shutdown_handles_api_down` | MCP API unreachable during shutdown | Shutdown completes (skip task cancel, still flush state) |
| `test_shutdown_emergency_dump_on_flush_failure` | Flush raises IOError | `emergency_dump` called instead |

### 5.6 `test_sse_reconnect.py` (~4 tests)

| Test Case | Setup | Expected |
| --- | --- | --- |
| `test_reconnect_after_disconnect` | SSE drops, next connect succeeds | Stream reconnected, events resume |
| `test_reconnect_resyncs_state` | SSE drops, player joins during gap | After reconnect: full snapshot rebuilt, synthetic join event emitted |
| `test_reconnect_exponential_backoff` | SSE drops, 3 failures then success | Delays: 5s, 10s, 20s, then connected |
| `test_synthetic_events_marked` | Player joins during gap | Synthetic event has `"synthetic": True` flag |

### 5.7 `test_action_pipeline.py` (~6 tests)

| Test Case | Action | Expected |
| --- | --- | --- |
| `test_valid_action_executes` | warn_player with all params | Command POST sent to API |
| `test_policy_block_prevents_execution` | kick without enough warnings | No API call, BLOCK logged |
| `test_governor_block_prevents_execution` | 16th action in a minute | No API call, DEFER logged |
| `test_command_template_formatting` | `kick_player(player="griefer", reason="grief")` | POST body: `{"command": "kick griefer grief"}` |
| `test_failed_execution_retries` | API returns 500, then 200 | 2 POST calls total |
| `test_action_recorded_in_state` | Successful warn | StateStore has new warning + action record |

---

## 6. LLM Testing Strategy

### 6.1 The Problem

The LLM is non-deterministic. Even with `temperature=0.1`, outputs can vary. We cannot
write assertions like "the LLM will say X." Instead, we test the **agent's handling
of LLM outputs**, not the outputs themselves.

### 6.2 Three-Layer Approach

| Layer | What We Test | How |
| --- | --- | --- |
| **Schema validation** | Does the skill's tool schema produce valid tool calls? | Load each skill definition, validate `tools` field against JSON Schema spec |
| **Output handling** | Does the agent handle every possible LLM output shape? | Mock LLM with: valid tool call, no tool call, wrong tool name, missing params, timeout |
| **Prompt regression** | Have prompt changes accidentally broken behavior? | Golden-file tests: snapshot skill prompts, diff on change, require manual approval |

### 6.3 LLM Output Shape Tests

```python
class TestLlmOutputHandling:
    """Test that the agent handles every possible LLM response shape."""

    async def test_valid_tool_call(self, mock_llm, moderation_loop):
        mock_llm.set_response("chat_moderation", {
            "tool": "classify_chat",
            "args": {"severity": "WARN", "reason": "mild toxicity", "confidence": 0.85}
        })
        result = await moderation_loop.classify_message(event)
        assert result.severity == "WARN"

    async def test_no_tool_call(self, mock_llm, moderation_loop):
        """LLM returns text instead of a tool call."""
        mock_llm.set_response("chat_moderation", {
            "tool": "no_action", "args": {"reason": "mock default"}
        })
        result = await moderation_loop.classify_message(event)
        assert result.severity == "SAFE"  # no_action defaults to safe

    async def test_unknown_tool_name(self, mock_llm, moderation_loop):
        """LLM calls a tool that doesn't exist in the skill."""
        mock_llm.set_response("chat_moderation", {
            "tool": "made_up_tool", "args": {}
        })
        result = await moderation_loop.classify_message(event)
        assert result.severity == "SAFE"  # unknown tool = safe fallback

    async def test_missing_required_param(self, mock_llm, moderation_loop):
        """LLM calls correct tool but omits required params."""
        mock_llm.set_response("chat_moderation", {
            "tool": "classify_chat", "args": {"severity": "WARN"}
            # missing: reason, confidence
        })
        result = await moderation_loop.classify_message(event)
        # Should still work with defaults or log warning
        assert result is not None

    async def test_llm_timeout(self, mock_llm, moderation_loop):
        """LLM call times out."""
        mock_llm.invoke_skill = AsyncMock(side_effect=asyncio.TimeoutError())
        result = await moderation_loop.classify_message(event)
        assert result.severity == "SAFE"  # timeout = safe fallback
```

### 6.4 Prompt Snapshot Tests (Golden Files)

```python
class TestSkillPromptStability:
    """
    Ensure skill prompts don't change accidentally.
    Each skill's system_prompt is snapshotted in a golden file.
    If a prompt changes, the test FAILS, requiring the developer to:
    1. Review the change
    2. Update the golden file
    3. Commit with a message explaining why the prompt changed
    """

    @pytest.mark.parametrize("skill_id", [
        "chat_moderation", "grief_assessment", "player_interaction",
        "tps_recovery", "server_diagnostics", "welcome_messages",
        "situation_summary",
    ])
    def test_prompt_unchanged(self, skill_id, snapshot):
        skill = skill_registry.get(skill_id)
        snapshot.assert_match(skill.system_prompt, f"golden/{skill_id}.prompt.txt")
```

### 6.5 Optional: Real LLM Validation (Not CI)

For manual validation only (never in CI):

```python
@pytest.mark.skipif(not os.environ.get("REAL_LLM"), reason="Requires REAL_LLM=1")
class TestRealLlm:
    """Manual validation against real LLM. Run with REAL_LLM=1 pytest ..."""

    async def test_chat_classification_sanity(self):
        """Verify the real LLM returns sensible classifications."""
        engine = LlmEngine(real_config)
        result = await engine.invoke_skill("chat_moderation",
            "Message: 'you are the worst player ever, uninstall'\n"
            "Player history: 0 prior warnings")
        assert result["tool"] == "classify_chat"
        assert result["args"]["severity"] in ("WARN", "MUTE", "KICK")
        assert result["args"]["confidence"] >= 0.5
```

---

## 7. End-to-End Smoke Tests

These tests run the **entire agent** against a **real Minecraft server** with the
`mcp-ai-tooling` plugin loaded. They are expensive, slow, and not part of normal CI.

### 7.1 Prerequisites

- Minecraft server running with `mcp-ai-tooling` plugin
- LLM API key configured
- Agent config pointing to the real server
- At least one test player account

### 7.2 Smoke Test Cases

| Test | Steps | Pass Criteria |
| --- | --- | --- |
| **Agent boots and connects** | Start agent, wait 10s | Agent logs "fully operational", SSE connected, snapshot built |
| **Agent survives server restart** | Start agent → restart server → wait 60s | Agent detects disconnect, reconnects, resyncs state |
| **Chat moderation works** | Send toxic message from test player | Player receives warning within 5s |
| **TPS recovery triggers** | Spawn 10000 entities via command | Agent detects TPS drop, executes recovery actions |
| **Graceful shutdown** | Send SIGTERM to agent | State files written, SSE unsubscribed, clean exit |

### 7.3 Running Smoke Tests

```bash
# Start the Minecraft server with the plugin first, then:
REAL_LLM=1 MCP_URL=http://localhost:8190 MCP_TOKEN=your_token \
    pytest tests/smoke/ -v --timeout=120
```

---

## 8. Test Configuration & CI

### 8.1 Dependencies

```
# requirements-test.txt
pytest>=8.0
pytest-asyncio>=0.23
pytest-timeout>=2.2
respx>=0.21              # httpx mock
pytest-snapshot>=0.9      # golden file tests
coverage>=7.4
```

### 8.2 pytest Configuration

```toml
# pyproject.toml
[tool.pytest.ini_options]
asyncio_mode = "auto"
timeout = 10                    # 10s max per test (unit + integration)
markers = [
    "unit: Pure unit tests (no I/O)",
    "integration: Tests with real asyncio loop and mocked HTTP",
    "smoke: End-to-end tests requiring real server (not CI)",
]
testpaths = ["tests"]
filterwarnings = [
    "ignore::DeprecationWarning:httpx.*",
]

[tool.coverage.run]
source = ["agent"]
omit = ["tests/*", "agent/skills/*"]   # Don't measure coverage on prompt text

[tool.coverage.report]
fail_under = 85                 # Minimum 85% line coverage
show_missing = true
```

### 8.3 CI Pipeline (GitHub Actions)

```yaml
# .github/workflows/test.yml
name: Test Agent
on: [push, pull_request]

jobs:
  test:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-python@v5
        with:
          python-version: "3.12"

      - name: Install dependencies
        run: |
          pip install -r requirements.txt
          pip install -r requirements-test.txt

      - name: Run unit tests
        run: pytest tests/unit/ -m unit -v --timeout=5

      - name: Run integration tests
        run: pytest tests/integration/ -m integration -v --timeout=30

      - name: Coverage report
        run: |
          coverage run -m pytest tests/unit/ tests/integration/
          coverage report
          coverage xml

      # Smoke tests are NOT run in CI — they need a real Minecraft server.
      # They are run manually before releases.
```

### 8.4 Coverage Targets

| Module | Target | Rationale |
| --- | --- | --- |
| `response_parser.py` | 95% | Critical error-handling path, must be thorough |
| `policy_engine.py` | 95% | Safety-critical, every branch must be tested |
| `action_governor.py` | 90% | Rate limiting correctness is important |
| `state_store.py` | 90% | Data integrity: save/load/corrupt/prune paths |
| `escalation.py` | 90% | Moderation correctness |
| `tps_analyzer.py` | 85% | State machine transitions |
| `mcp_client.py` | 80% | Mostly thin wrapper, tested via integration |
| `llm_engine.py` | 75% | Core logic tested, but real LLM path not coverable |
| `skills/*.py` | 0% (excluded) | Prompt text, not executable code |
| **Overall** | **85%** | Enforced in CI via `fail_under` |

---

*End of AI Server Administrator Test Plan — v1.0.0-DRAFT*
