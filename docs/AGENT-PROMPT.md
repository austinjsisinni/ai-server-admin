# Implementation Prompt — AI Server Administrator

> Copy everything below the line into a new conversation with an AI coding agent.
> The agent must have access to the workspace at `ai-server-admin/`.

---

## Role & Objective

You are implementing a **Python 3.12+ autonomous agent** that manages a Minecraft server by communicating with the `mcp-ai-tooling` Bukkit/Paper plugin over REST and SSE. The agent observes the server, reasons about situations using LLM skill prompts, executes actions through the plugin's HTTP API, and verifies everything it does.

## Workspace Context

You are working inside the `ai-server-admin/` repository. It already contains:

- `mcp-ai-tooling/` — An existing Java Bukkit plugin (do NOT modify unless a task explicitly says to). It exposes a REST+SSE API on port 8190. Its design is documented in `docs/HLD.md`.
- `docs/AI-SERVER-ADMIN.md` (~4400 lines) — **The authoritative design document.** Every class, method, data flow, state machine, and prompt is defined here. When in doubt, this document is the source of truth.
- `docs/TEST-PLAN.md` (~740 lines) — The testing strategy: mock patterns, unit test tables, integration test tables, LLM test strategy, CI config, coverage targets.
- `docs/TASKS.md` (~326 lines) — The phased task list with 97 tasks across 12 phases, ordered by dependency. Each task has a unique ID, description, dependency list, and reference to the design doc section.

**You must read all three documents before writing any code.** They contain the exact dataclass definitions, method signatures, class designs, prompt text, and test case tables you need. Do not invent your own designs — implement what the documents specify.

## Critical Rules

1. **Follow the documents exactly.** The design doc contains complete Python code for most classes. Use those implementations. If a section gives a class with methods, implement that class with those methods, those fields, those types.

2. **Follow the phase ordering in TASKS.md.** Start with Phase 0, then Phase 1, then Phase 2, etc. Within a phase, respect the `Deps` column — never start a task before its dependencies are done. Phase 4 can be done in parallel with Phases 2–3 since it only depends on Phase 1.

3. **Write tests as you go.** Each phase includes test tasks (e.g., 1.11, 2.7, 4.4). Write the tests in the same phase as the code they test. Run them before moving to the next phase. Tests must pass.

4. **All state is in-memory with JSON disk serialization.** There is NO database. `StateStore` holds everything in Python dicts and `flush_to_disk()` writes JSON files. `load_from_disk()` reads them back. See design doc §10.

5. **The LLM is always mocked in tests.** Use `MockLlmEngine` from TEST-PLAN §3.2. Real LLM calls only happen in optional smoke tests. All unit and integration tests must be deterministic.

6. **Inject time for testability.** The `ActionGovernor` and any code that uses `datetime.utcnow()` or `time.time()` must accept an injectable clock (see `FrozenClock` in TEST-PLAN §3.3) so tests can control time.

7. **Use structlog for logging.** Configure per the design doc §27. JSON-line format in production, colorized console in dev. Per-module log levels as specified in the table. Never log prompt content at INFO level.

8. **Every action goes through the full pipeline.** Validate → Policy check → Governor check → Pre-snapshot (if mutation) → Execute → Record → Verify. See design doc §6.2 for the exact pipeline diagram.

9. **The agent has 6 independent async loops**, not one monolithic loop. They communicate via the EventBus. See design doc §3.1 for the loop registry (intervals, triggers, purposes).

10. **Interfaces first.** Phase 1 defines all ABCs (`IMcpClient`, `IStateStore`, `ILlmEngine`, `IPolicyEngine`, `IActionGovernor`). All later phases code against these interfaces. See design doc §25.1 for the exact interface definitions.

## Technology Stack

- **Python 3.12+** with `asyncio` for concurrency
- **httpx** — Async HTTP client for REST + SSE
- **anthropic** — Claude SDK for LLM calls
- **pyyaml** — Config file loading
- **structlog** — Structured logging
- **pytest + pytest-asyncio** — Testing
- **respx** — HTTP mocking for integration tests
- **pytest-snapshot** — Golden-file prompt tests
- **coverage** — 85% minimum enforced in CI

## File Structure

The full directory tree is defined in design doc §17. Create this exact structure:

```
agent/
├── pyproject.toml
├── README.md
├── config/
│   ├── agent_config.yml
│   └── rules.yml
├── src/
│   ├── __init__.py
│   ├── main.py
│   ├── interfaces.py              # All ABCs
│   ├── client/
│   │   ├── __init__.py
│   │   ├── mcp_client.py
│   │   ├── sse_listener.py
│   │   ├── response_parser.py
│   │   └── models.py
│   ├── observe/
│   │   ├── __init__.py
│   │   ├── observer.py
│   │   ├── metrics.py
│   │   └── models.py
│   ├── reason/
│   │   ├── __init__.py
│   │   ├── llm_engine.py
│   │   ├── context_builder.py
│   │   ├── skill_registry.py
│   │   └── tool_registry.py
│   ├── skills/
│   │   ├── __init__.py
│   │   ├── base.py
│   │   ├── chat_moderation.py
│   │   ├── grief_assessment.py
│   │   ├── player_interaction.py
│   │   ├── tps_recovery.py
│   │   ├── server_diagnostics.py
│   │   ├── welcome_messages.py
│   │   └── situation_summary.py
│   ├── act/
│   │   ├── __init__.py
│   │   ├── action_executor.py
│   │   ├── action_governor.py
│   │   ├── action_validator.py
│   │   └── models.py
│   ├── verify/
│   │   ├── __init__.py
│   │   ├── verifier.py
│   │   └── corrections.py
│   ├── loops/
│   │   ├── __init__.py
│   │   ├── loop_manager.py
│   │   ├── observe_loop.py
│   │   ├── recovery_loop.py
│   │   ├── moderation_loop.py
│   │   ├── admin_loop.py
│   │   ├── verify_loop.py
│   │   └── memory_loop.py
│   ├── policy/
│   │   ├── __init__.py
│   │   ├── policy_engine.py
│   │   ├── escalation.py
│   │   └── rules_validator.py
│   ├── memory/
│   │   ├── __init__.py
│   │   ├── hot_memory.py
│   │   ├── state_store.py
│   │   ├── trust_score.py
│   │   └── models.py
│   ├── detect/
│   │   ├── __init__.py
│   │   ├── grief_detector.py
│   │   ├── chat_filter.py
│   │   ├── tps_analyzer.py
│   │   └── feedback_loop_detector.py
│   ├── watchdog/
│   │   ├── __init__.py
│   │   └── watchdog.py
│   ├── events/
│   │   ├── __init__.py
│   │   ├── event_bus.py
│   │   └── models.py
│   └── util/
│       ├── __init__.py
│       ├── config_loader.py
│       ├── logging_setup.py
│       ├── discord_notifier.py
│       └── metrics.py
├── tests/
│   ├── conftest.py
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
│       ├── api_responses.py
│       ├── sse_events.py
│       ├── llm_responses.py
│       ├── rules_configs.py
│       ├── state_snapshots.py
│       └── golden/
│           ├── chat_moderation.prompt.txt
│           ├── grief_assessment.prompt.txt
│           ├── player_interaction.prompt.txt
│           ├── tps_recovery.prompt.txt
│           ├── server_diagnostics.prompt.txt
│           ├── welcome_messages.prompt.txt
│           └── situation_summary.prompt.txt
└── data/                           # gitignored, created at runtime
```

## Plugin REST API Reference (what the agent connects to)

The plugin runs on `http://127.0.0.1:8190`. All endpoints:

| Method | Endpoint | Returns |
|---|---|---|
| GET | `/api/v1/ping` | `{pong: bool, ts: int}` |
| GET | `/api/v1/health` | `{status, online_players, max_players, tps_approx}` |
| GET | `/api/v1/server/status` | `{version, bukkit_version, online_mode, online_players, max_players, worlds, plugins_loaded, uptime_ms}` |
| GET | `/api/v1/server/players` | `{players: [{name, uuid, world, health, game_mode, op}], count}` |
| GET | `/api/v1/server/plugins` | `{plugins: [{name, version, enabled, authors}], count}` |
| GET | `/api/v1/catalog` | `{capabilities: [...], count, catalogVersion, generatedAt}` |
| GET | `/api/v1/catalog/search?q=` | Same as catalog, filtered |
| GET | `/api/v1/catalog/{id}` | Single capability |
| POST | `/api/v1/commands/execute` | `{success: bool}` — body: `{"command": "..."}` |
| GET | `/api/v1/world` | `{worlds: [{name, uuid, environment, time, hasStorm, ...}]}` |
| GET | `/api/v1/world/block` | Block at coordinates |
| GET | `/api/v1/world/entities` | Entity list |
| POST | `/api/v1/world/blocks/set` | Mutation result |
| GET | `/api/v1/events` | SSE stream |
| GET | `/api/v1/tasks` | Scheduled tasks |
| POST | `/api/v1/tasks/schedule` | Create task |
| DELETE | `/api/v1/tasks/{id}` | Cancel task |
| GET | `/api/v1/adapters` | Cross-plugin adapters |
| GET | `/api/v1/adapters/{plugin}` | Single adapter |
| POST | `/api/v1/adapters/{plugin}/{action}` | Invoke adapter action |
| GET | `/api/v1/rollback/snapshots` | Snapshots list |
| GET | `/api/v1/rollback/snapshots/{id}` | Single snapshot |
| POST | `/api/v1/rollback/snapshots/{id}/restore` | Restore snapshot |
| GET | `/api/v1/audit` | Audit log |

SSE events: `PlayerJoinEvent`, `PlayerQuitEvent`, `PlayerChatEvent`, `BlockBreakEvent`, `BlockPlaceEvent`, `EntityDeathEvent`, `EntitySpawnEvent`, `WeatherChangeEvent`, `catalog.updated`.

## Key Design Patterns to Follow

### Response Parsing (design doc §14.3)
Every HTTP response goes through `ResponseParser.parse()` which returns `ApiResult[T]`. The `ApiErrorKind` enum: `OK`, `TRANSIENT`, `RATE_LIMITED`, `AUTH_FAILURE`, `NOT_FOUND`, `BAD_REQUEST`, `MALFORMED`, `NETWORK`. Transient errors retry with exponential backoff. Rate-limited errors respect `Retry-After`. Auth failures abort.

### Skill Library (design doc §20)
The LLM is never called with one big prompt. Instead, 7 focused skills each have their own system prompt + tool definitions. The LLM always responds with a tool call, never free text. Skills: `chat_moderation`, `grief_assessment`, `player_interaction`, `tps_recovery`, `server_diagnostics`, `welcome_messages`, `situation_summary`. The exact prompts and tool schemas are in §20.3 — use them verbatim.

### TPS State Machine (design doc §8.1)
Four states: HEALTHY (≥18), DEGRADED (15–18), STRESSED (10–15), CRITICAL (<10). State transitions trigger different action sets. CRITICAL is code-only (no LLM). STRESSED consults the LLM to choose from pre-defined actions. Recovery complete → undo temporary measures.

### Escalation Ladder (design doc §12)
5 rungs: Log → Warn → Mute → Kick → Ban. Cannot skip rungs. Minimum warnings required before kick or ban. Warning expiry window. Protected players cannot be kicked or banned.

### Feedback Loop Detection (design doc §14.2)
If the agent takes >5 actions followed by >3 problem events within 60 seconds, it's a feedback loop. Enter safe mode immediately.

### SSE Reconnect (design doc §14.4)
On SSE disconnect: exponential backoff reconnect. After reconnect: build full state snapshot, compare player lists, emit synthetic join/leave events for anyone who joined/left during the blind spot. Synthetic events carry `synthetic: True` flag.

### Graceful Shutdown (design doc §23)
9-step ordered sequence: set shutting_down flag → cancel LLM calls → stop loops → cancel server tasks → unsubscribe SSE → close SSE → flush state → close HTTP → stop watchdog.

## Execution Instructions

1. **Read `docs/AI-SERVER-ADMIN.md` in full** before writing any code. It is 4400 lines and contains every implementation detail.
2. **Read `docs/TEST-PLAN.md`** for mock patterns, test case tables, and CI configuration.
3. **Open `docs/TASKS.md`** and work through it phase by phase, task by task.
4. For each task:
   - Read the referenced design doc section(s) listed in the `Ref` column.
   - Implement exactly what the design doc specifies.
   - If the task has a `Test` column entry, write the test file too.
   - Run the tests for that phase before moving on.
5. After each phase, run `pytest` and confirm all tests pass with no errors.
6. After Phase 11, run `coverage report` and confirm ≥85% line coverage.

**Start with Phase 0, Task 0.1. Work sequentially. Do not skip ahead.**
