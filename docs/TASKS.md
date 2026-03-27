# AI Server Administrator — Implementation Task List

> Derived from `AI-SERVER-ADMIN.md` (v1.1.0-DRAFT), `TEST-PLAN.md` (v1.0.0-DRAFT),
> and `HLD.md` (v1.0.0-DRAFT).
>
> Total estimated effort: **~22 working days** across 11 phases.
> Tasks are ordered so that no task depends on an incomplete predecessor.

---

## How to Read This Document

- **Phase** = a group of tasks that can be worked on together once their dependencies are met.
- **Task** = a single, mergeable unit of work. One task ≈ one branch/PR.
- **Deps** = other tasks that MUST be complete before starting this one.
- **Ref** = section(s) of the design doc that define this task's requirements.
- **Test** = corresponding test file(s) from the test plan.
- **Status** = `TODO` | `IN-PROGRESS` | `DONE` | `BLOCKED`

---

## Phase 0: Project Scaffold & Toolchain

> **Goal**: Create the Python project structure, install toolchain, validate the dev loop.
> **Effort**: 0.5 day | **Dependencies**: None

| ID | Task | Description | Deps | Ref | Status |
| --- | --- | --- | --- | --- | --- |
| **0.1** | **Create `agent/` directory tree** | Create the full directory structure from §17: `src/`, `config/`, `tests/unit/`, `tests/integration/`, `tests/smoke/`, `tests/fixtures/`, `data/`. Add empty `__init__.py` files in every package. | — | §17 | TODO |
| **0.2** | **`pyproject.toml`** | Configure project metadata, Python 3.12+ requirement, dependency list (`httpx`, `anthropic`, `pyyaml`, `structlog`), dev dependencies (`pytest`, `pytest-asyncio`, `respx`, `pytest-snapshot`, `coverage`), scripts entry point (`agent = "src.main:main"`), pytest config from TEST-PLAN §8.2. | 0.1 | §16, TP§8 | TODO |
| **0.3** | **`.gitignore` for `agent/`** | Ignore `data/`, `__pycache__/`, `.venv/`, `*.pyc`, `.coverage`, `htmlcov/`. | 0.1 | — | TODO |
| **0.4** | **`config/agent_config.yml` + `config/rules.yml`** | Create default config files with all fields from §16.1 and §11.3. Use `CHANGE_ME` placeholders for secrets. | 0.1 | §16.1, §11.3 | TODO |
| **0.5** | **Validate toolchain** | `pip install -e ".[dev]"`, `pytest --collect-only`, confirm Python 3.12+, structlog imports, httpx imports. Green "0 tests collected" is success. | 0.2 | — | TODO |

---

## Phase 1: Foundation — Interfaces, Models & State

> **Goal**: Define all interface contracts, response models, and the state store.
> Every later phase codes against these interfaces.
> **Effort**: 3 days | **Dependencies**: Phase 0

### 1A: Interface Contracts & Response Models

| ID | Task | Description | Deps | Ref | Test | Status |
| --- | --- | --- | --- | --- | --- | --- |
| **1.1** | **`src/client/models.py`** — Response dataclasses | Define all typed response models: `PingResponse`, `HealthResponse`, `ServerStatusResponse`, `PlayerListResponse`, `WorldListResponse`, `CatalogResponse`, `CapabilityResponse`, `CommandResult`, `BlockResponse`, `EntityListResponse`, `MutationResult`, `SubscriptionResponse`, `TaskResponse`, `TaskListResponse`, `AdapterListResponse`, `AdapterResponse`, `AdapterResult`, `SnapshotListResponse`, `SnapshotResponse`, `RestoreResult`, `AuditListResponse`. Each as a `@dataclass` with typed fields matching the plugin's JSON shapes. | 0.5 | §24, §6.3 | — | TODO |
| **1.2** | **`src/client/interfaces.py`** — `IMcpClient` ABC | Abstract base class with all async methods from §25.1. Every method signature typed with models from 1.1. | 1.1 | §25.1 | — | TODO |
| **1.3** | **`src/events/models.py`** — Event models | `ServerEvent` dataclass (type, payload, priority, timestamp, player_name, synthetic flag). `Priority` enum (CRITICAL=0, HIGH=1, NORMAL=2, LOW=3). `ChatMessage` dataclass. | 0.5 | §4.4 | — | TODO |
| **1.4** | **`src/observe/models.py`** — `ServerSnapshot`, `PlayerState`, `WorldState` | Snapshot dataclass with all fields from §4.2. `TpsTrend` enum. `PlayerState` and `WorldState` with typed fields. | 1.1, 1.3 | §4.2 | — | TODO |
| **1.5** | **`src/memory/models.py`** — Memory models | `PlayerRecord`, `WarningRecord`, `AgentActionRecord`, `RecoveryEventRecord` dataclasses with all fields needed by state store and escalation engine. | 0.5 | §10 | — | TODO |
| **1.6** | **`src/act/models.py`** — Action models | `AgentAction` dataclass (action_type, target_player, params, cooldown_seconds, verify_delay_seconds, has_undo). `CompletedAction` extends with result, timestamp. `PolicyResult` enum (ALLOW, BLOCK). | 0.5 | §6.1, §6.2 | — | TODO |
| **1.7** | **Interface ABCs** — `IStateStore`, `ILlmEngine`, `IPolicyEngine`, `IActionGovernor` | Abstract base classes from §25.1, typed against the models above. Place in `src/interfaces.py` or alongside each module. | 1.1–1.6 | §25.1 | — | TODO |

### 1B: State Store & Hot Memory

| ID | Task | Description | Deps | Ref | Test | Status |
| --- | --- | --- | --- | --- | --- | --- |
| **1.8** | **`src/memory/state_store.py`** — `StateStore` (implements `IStateStore`) | In-memory dicts for players, warnings, actions, recovery events. `load_from_disk()` reads JSON files from `data/`. `flush_to_disk()` writes atomic (write to `.tmp` then rename). Corrupt file detection → rename `.corrupt`. `emergency_dump()`. Prune methods. | 1.5, 1.7 | §10, §14.4 | `test_state_store.py` | TODO |
| **1.9** | **`src/memory/hot_memory.py`** — `HotMemory` | Sliding window `deque` of recent events (maxlen from config). Sliding window of recent chat messages. Methods: `add_event()`, `add_chat()`, `events_since(seconds)`, `chat_for_player(name, count)`. | 1.3, 1.5 | §10 | — | TODO |
| **1.10** | **`src/memory/trust_score.py`** — `TrustScoreCalculator` | Compute player trust score (0.0–1.0) from: time on server, warning count, positive actions. Pure function. | 1.5 | §10 | — | TODO |

### 1C: State Store Tests

| ID | Task | Description | Deps | Ref | Test | Status |
| --- | --- | --- | --- | --- | --- | --- |
| **1.11** | **`tests/unit/test_state_store.py`** | 10 tests from TEST-PLAN §4.6: fresh state, add/get player, add/get warnings, filter by days, flush creates files, load restores, corrupt recovery, missing files ok, emergency dump, prune. | 1.8 | TP§4.6 | — | TODO |

---

## Phase 2: Observe + Metrics + Event Bus

> **Goal**: Agent can connect to the plugin, poll endpoints, consume SSE, build snapshots.
> **Effort**: 2 days | **Dependencies**: Phase 1

| ID | Task | Description | Deps | Ref | Test | Status |
| --- | --- | --- | --- | --- | --- | --- |
| **2.1** | **`src/client/mcp_client.py`** — `McpClient` (implements `IMcpClient`) | Typed async HTTP client using `httpx.AsyncClient`. Every REST endpoint from §6.3 as an async method. Uses `ResponseParser` (2.2) for all responses. Base URL + token from config. | 1.2, 1.1 | §6.3 | `test_mcp_client.py` | TODO |
| **2.2** | **`src/client/response_parser.py`** — `ResponseParser` | `ApiErrorKind` enum, `ApiResult[T]` generic, `ResponseParser.parse()` method, `from_exception()`. Retry decision matrix. | 1.1 | §14.3 | `test_response_parser.py` | TODO |
| **2.3** | **`src/client/sse_listener.py`** — `SseListener` | Async SSE consumer via `httpx`. Parses SSE frames into `ServerEvent` objects. Reconnect with exponential backoff. On reconnect: call `build_full_snapshot()`, reconcile players, emit synthetic join/leave events. | 1.3, 2.1 | §4.1, §14.4 | `test_sse_reconnect.py` | TODO |
| **2.4** | **`src/observe/metrics.py`** — `MetricsComputer` | TPS history deque, `_linear_slope()`, TPS trend detection, block break rate, player join rate, entity death rate. | 1.4 | §4.3 | `test_tps_analyzer.py` (partial) | TODO |
| **2.5** | **`src/observe/observer.py`** — `Observer` | `build_snapshot()`: calls health, server_status, players, world endpoints, merges SSE events, runs `MetricsComputer.update()`, returns `ServerSnapshot`. | 2.1, 2.4, 1.4 | §4.1, §4.2 | `test_observe_loop.py` | TODO |
| **2.6** | **`src/events/event_bus.py`** — `EventBus` | Priority-based async queues for each consumer loop. `publish(event)` routes to correct queues. `wait_for(loop_name)` returns next event. | 1.3 | §4.4 | — | TODO |
| **2.7** | **`tests/unit/test_response_parser.py`** | 15+ tests from TEST-PLAN §4.1: all status codes, malformed JSON, wrong shape, extra fields, retry-after header, network errors. | 2.2 | TP§4.1 | — | TODO |
| **2.8** | **`tests/fixtures/api_responses.py`** + **`sse_events.py`** | Canned response dicts for all endpoints. Canned SSE event payloads for PlayerJoin, PlayerQuit, PlayerChat, BlockBreak, etc. | 1.1, 1.3 | TP§3 | — | TODO |

---

## Phase 3: Core Loops + Watchdog + Startup/Shutdown

> **Goal**: Agent boots, runs all loops with lifecycle management, shuts down cleanly.
> **Effort**: 2 days | **Dependencies**: Phase 2

| ID | Task | Description | Deps | Ref | Test | Status |
| --- | --- | --- | --- | --- | --- | --- |
| **3.1** | **`src/loops/loop_manager.py`** — `LoopManager` | Create and manage asyncio tasks for all 6 loops. Exponential backoff on failure. Safe mode entry after `MAX_FAILURES`. `start_all()`, `stop_all()`, heartbeat tracking per loop. | 2.6 | §3.2 | — | TODO |
| **3.2** | **`src/watchdog/watchdog.py`** — `Watchdog` | Separate thread. Monitors: loop heartbeats (timeout = interval × multiplier), API reachability (periodic ping), LLM reachability, memory usage (`psutil` or manual). Triggers safe mode on threshold breach. | 3.1 | §13 | — | TODO |
| **3.3** | **`src/loops/observe_loop.py`** — `ObserveLoop` | Calls `observer.build_snapshot()` every `observe_interval_seconds`, publishes `SnapshotUpdated` to event bus. | 2.5, 3.1 | §3.1 | `test_observe_loop.py` | TODO |
| **3.4** | **`src/main.py`** — Agent entry point | Startup sequence (§19): load config → validate rules → init McpClient → ping → health check → build first snapshot → init LLM → start SSE → start loops → install signal handlers. Graceful shutdown (§23): stop loops → cancel tasks → unsubscribe SSE → flush state. | All Phase 2, 3.1, 3.2 | §19, §23 | `test_startup_sequence.py`, `test_shutdown_sequence.py` | TODO |
| **3.5** | **`src/util/config_loader.py`** — Config loader | Load `agent_config.yml` with YAML. Validate required fields. Merge environment variable overrides (`MCP_URL`, `MCP_TOKEN`, `LLM_API_KEY`). | 0.4 | §16.1 | — | TODO |
| **3.6** | **`src/util/logging_setup.py`** — Structured logging | `structlog` configuration: JSON-line format, per-module log levels (§27 table), context binding, `RotatingFileHandler` (10MB, 5 backups). | 0.5 | §27 | — | TODO |
| **3.7** | **`src/policy/rules_validator.py`** — `validate_rules()` | Startup validator for `rules.yml`: check regex validity, TPS threshold ordering, escalation ordering, trigger names, confidence ranges. Abort startup on error. | 0.4 | §11.3 | `test_rules_validation.py` | TODO |
| **3.8** | **`tests/unit/test_rules_validation.py`** | 8 tests from TEST-PLAN §4.7: valid defaults, invalid regex, unordered TPS thresholds, unordered escalation, unknown trigger, confidence out of range. | 3.7 | TP§4.7 | — | TODO |
| **3.9** | **`tests/integration/test_startup_sequence.py`** | 5 tests from TEST-PLAN §5.4: successful startup, unreachable API, LLM down degrades, loads state from disk, corrupt state recovers. | 3.4 | TP§5.4 | — | TODO |
| **3.10** | **`tests/integration/test_shutdown_sequence.py`** | 5 tests from TEST-PLAN §5.5: flushes state, cancels tasks, unsubscribes SSE, API down during shutdown, emergency dump on flush failure. | 3.4 | TP§5.5 | — | TODO |

---

## Phase 4: Policy Engine + Action Governor

> **Goal**: Hard guardrails that nothing can bypass. Must be solid before any actions execute.
> **Effort**: 1 day | **Dependencies**: Phase 1

| ID | Task | Description | Deps | Ref | Test | Status |
| --- | --- | --- | --- | --- | --- | --- |
| **4.1** | **`src/policy/policy_engine.py`** — `PolicyEngine` (implements `IPolicyEngine`) | Load `rules.yml`. Check every action against: forbidden actions, forbidden commands (regex), protected players, min warnings before kick/ban, max ban duration. Return `ALLOW` or `BLOCK` with reason. | 1.6, 1.7 | §11.1, §11.2 | `test_policy_engine.py` | TODO |
| **4.2** | **`src/act/action_governor.py`** — `ActionGovernor` (implements `IActionGovernor`) | Global rate limit, per-type rate limit, per-player cooldown, severity escalation check. `may_execute()` → `(bool, str)`. `record_action()`. Inject clock for testability. | 1.6, 1.7 | §6.1 | `test_action_governor.py` | TODO |
| **4.3** | **`src/act/action_validator.py`** — `ActionValidator` | Validate tool-call output: required params present, types correct, enum values valid. Returns pass/fail + error message. | 1.6 | §6.2 step 1 | — | TODO |
| **4.4** | **`tests/unit/test_policy_engine.py`** | 15 tests from TEST-PLAN §4.2: allow normal warn, block forbidden action, block forbidden command regex, protected players, insufficient warnings, ban duration, etc. | 4.1 | TP§4.2 | — | TODO |
| **4.5** | **`tests/unit/test_action_governor.py`** | 12 tests from TEST-PLAN §4.3: under global limit, at global limit, type limit, window expiry, cooldown, cooldown expiry, different player no cooldown, record increments. | 4.2 | TP§4.3 | — | TODO |

---

## Phase 5: Tool Discovery

> **Goal**: Agent discovers what the plugin can do from the capability catalog.
> **Effort**: 1 day | **Dependencies**: Phase 2

| ID | Task | Description | Deps | Ref | Test | Status |
| --- | --- | --- | --- | --- | --- | --- |
| **5.1** | **`src/reason/tool_registry.py`** — `ToolRegistry` | `from_catalog(CatalogResponse)` — index capabilities by id, type, tags. `get_commands()`, `get_queries()`, `get_actions()`. `can_execute(id)`. `refresh(CatalogResponse)` replaces all. Listen for `catalog.updated` SSE events. | 2.1, 1.1 | §21 | `test_tool_registry.py` | TODO |
| **5.2** | **`tests/unit/test_tool_registry.py`** | 6 tests from TEST-PLAN §4.8: from empty catalog, populates from catalog, filter by type, can_execute known/unknown, refresh replaces. | 5.1 | TP§4.8 | — | TODO |

---

## Phase 6: Skill Library + LLM Engine

> **Goal**: Agent can reason about situations using focused skill prompts via the LLM.
> **Effort**: 3 days | **Dependencies**: Phase 3, Phase 5

| ID | Task | Description | Deps | Ref | Test | Status |
| --- | --- | --- | --- | --- | --- | --- |
| **6.1** | **`src/skills/base.py`** — `SkillDefinition` dataclass + `SkillRegistry` | Frozen dataclass with id, name, description, system_prompt, tools, max_tokens, temperature. Registry with `register()`, `get()`, `select_for_event()`, `load_all()`. | 1.3 | §20.2 | — | TODO |
| **6.2** | **`src/skills/chat_moderation.py`** | `CHAT_MODERATION` skill definition: prompt, `classify_chat` tool schema. | 6.1 | §20.3 | — | TODO |
| **6.3** | **`src/skills/grief_assessment.py`** | `GRIEF_ASSESSMENT` skill definition: prompt, `classify_grief` tool schema. | 6.1 | §20.3 | — | TODO |
| **6.4** | **`src/skills/player_interaction.py`** | `PLAYER_INTERACTION` skill definition: friendly mode + sanction mode, `compose_message` tool. | 6.1 | §20.3 | — | TODO |
| **6.5** | **`src/skills/tps_recovery.py`** | `TPS_RECOVERY` skill definition: prompt, `choose_recovery_actions` tool. | 6.1 | §20.3 | — | TODO |
| **6.6** | **`src/skills/server_diagnostics.py`** | `SERVER_DIAGNOSTICS` skill definition: prompt, `diagnose` tool. | 6.1 | §20.3 | — | TODO |
| **6.7** | **`src/skills/welcome_messages.py`** | `WELCOME_MESSAGES` skill definition: prompt, `compose_welcome` tool. | 6.1 | §20.3 | — | TODO |
| **6.8** | **`src/skills/situation_summary.py`** | `SITUATION_SUMMARY` skill definition: prompt, `summarize` tool. | 6.1 | §20.3 | — | TODO |
| **6.9** | **`src/skills/__init__.py`** — `ALL_SKILLS` list | Import all skill definitions, export as `ALL_SKILLS` list. | 6.2–6.8 | §20.4 | — | TODO |
| **6.10** | **`src/reason/llm_engine.py`** — `LlmEngine` (implements `ILlmEngine`) | Anthropic SDK wrapper. `invoke_skill(skill_id, context)`: loads skill prompt + tools, calls API, extracts tool call from response. Handles: no tool call → default no_action, unknown tool → fallback, missing params → log + partial fill, timeout → safe fallback. `test_connectivity()`. | 6.1, 1.7 | §20.4, §14.3 | — | TODO |
| **6.11** | **`src/reason/context_builder.py`** — `ContextBuilder` | `build_situation_context(snapshot, trigger, recent_actions, player_memory)`: produces natural-language summary for LLM user message. Concise prose, not raw JSON. Budget: ~1500–1900 tokens. | 1.4, 1.5, 1.6 | §5.2 | — | TODO |
| **6.12** | **`src/reason/skill_registry.py`** — Module-level loader | Convenience: `load_skill_registry()` that creates a `SkillRegistry` and registers all skills from `ALL_SKILLS`. | 6.1, 6.9 | §20.2 | — | TODO |
| **6.13** | **`tests/fixtures/llm_responses.py`** | Canned LLM tool-call responses for each skill: valid, no tool call, unknown tool, missing params, timeout. | 6.2–6.8 | TP§3.2 | — | TODO |
| **6.14** | **Prompt golden-file snapshots** | Create `tests/fixtures/golden/` directory with `.prompt.txt` for each of the 7 skills. Snapshot current prompt text. | 6.2–6.8 | TP§6.4 | — | TODO |
| **6.15** | **`tests/unit/test_skill_registry.py`** | Load all skills, verify count, verify each skill has non-empty prompt, valid tool schema. | 6.9 | — | — | TODO |

---

## Phase 7: Action Execution + Verification

> **Goal**: Full execute → verify → correct pipeline works end-to-end.
> **Effort**: 2 days | **Dependencies**: Phase 4, 5, 6

| ID | Task | Description | Deps | Ref | Test | Status |
| --- | --- | --- | --- | --- | --- | --- |
| **7.1** | **`src/act/action_executor.py`** — `ActionExecutor` | Full pipeline from §6.2: validate → policy check → governor check → pre-snapshot (if mutation) → execute REST call → record action → queue verify. Command template formatting (action type → Minecraft command string). | 4.1, 4.2, 4.3, 2.1 | §6.2 | `test_action_pipeline.py` | TODO |
| **7.2** | **`src/verify/verifier.py`** — `VerificationLoop` | `verify_action(CompletedAction)`: wait verify_delay, query current state, compare expected vs actual. Up to `MAX_CORRECTION_ATTEMPTS=3`. On failure: log, attempt correction. | 2.1, 1.8 | §7.1 | — | TODO |
| **7.3** | **`src/verify/corrections.py`** — Self-correction planner | Given a failed verification: determine if retry, escalate, or abandon. E.g., weather didn't change → retry command. Player not kicked → retry. Block still there → retry with rollback. | 7.2 | §7, §8.3 | — | TODO |
| **7.4** | **`src/loops/verify_loop.py`** — `VerifyLoop` | Event-driven loop: waits for `ActionCompleted` events on the bus, calls `verifier.verify_action()`. | 7.2, 3.1 | §3.1 | — | TODO |
| **7.5** | **`tests/integration/test_action_pipeline.py`** | 6 tests from TEST-PLAN §5.7: valid action executes, policy block, governor block, command template formatting, failed execution retries, action recorded in state. | 7.1 | TP§5.7 | — | TODO |

---

## Phase 8: Recovery System

> **Goal**: Autonomous TPS recovery and crash recovery.
> **Effort**: 2 days | **Dependencies**: Phase 7

| ID | Task | Description | Deps | Ref | Test | Status |
| --- | --- | --- | --- | --- | --- | --- |
| **8.1** | **`src/detect/tps_analyzer.py`** — `TpsAnalyzer` | TPS state machine: HEALTHY → DEGRADED → STRESSED → CRITICAL. State transitions based on thresholds from rules.yml. Track `state_entered_at`. | 2.4, 1.4 | §8.1 | `test_tps_analyzer.py` | TODO |
| **8.2** | **`src/detect/feedback_loop_detector.py`** — `FeedbackLoopDetector` | Detect agent → problem → agent → problem cycles. Track action timestamps and problem events. If >5 actions followed by >3 problems within 60s → feedback loop. | 1.5 | §14.2 | `test_feedback_loop_detector.py` | TODO |
| **8.3** | **`src/loops/recovery_loop.py`** — `TpsRecoveryLoop` | 10s tick. Use `TpsAnalyzer` state machine. DEGRADED: notify. STRESSED: LLM picks recovery actions. CRITICAL: execute all emergency actions (code-only). Recovery complete: undo temp measures, announce. Check feedback loop detector. | 8.1, 8.2, 7.1, 6.10 | §8.1, §8.2 | `test_recovery_loop.py` | TODO |
| **8.4** | **`tests/unit/test_tps_analyzer.py`** | 8 tests from TEST-PLAN §4.5: healthy state, stressed transition, critical transition, recovering trend, single dip resilience, linear slope tests. | 8.1 | TP§4.5 | — | TODO |
| **8.5** | **`tests/unit/test_feedback_loop_detector.py`** | 5 tests from TEST-PLAN §4.9: no loop few actions, no loop few problems, loop detected, problems-before-actions not loop, old events ignored. | 8.2 | TP§4.9 | — | TODO |
| **8.6** | **`tests/integration/test_recovery_loop.py`** | 8 tests from TEST-PLAN §5.2: stays healthy, healthy→stressed, stressed→critical, stressed→recovered, feedback loop enters safe mode, LLM failure code fallback, governor blocks recovery, recovery verified. | 8.3 | TP§5.2 | — | TODO |

---

## Phase 9: Moderation System

> **Goal**: Chat moderation, grief detection, escalation ladder — the full moderation pipeline.
> **Effort**: 3 days | **Dependencies**: Phase 7

| ID | Task | Description | Deps | Ref | Test | Status |
| --- | --- | --- | --- | --- | --- | --- |
| **9.1** | **`src/detect/chat_filter.py`** — `ChatFilter` | Stage 1 regex filter: banned words, URL patterns, advertising patterns. Returns PASS (clean) or BLOCK (with matched pattern). Fast, no LLM. | 0.4 | §9.1 | — | TODO |
| **9.2** | **`src/detect/grief_detector.py`** — `GriefDetector` | Behavioral grief scoring from block break/place patterns. Per-player break rate, material analysis, proximity to other builds. Score 0-100. Auto-threshold (>50: code handles) and LLM-threshold (25-50: ask LLM). | 1.4, 1.5 | §9.2 | `test_grief_detector.py` | TODO |
| **9.3** | **`src/policy/escalation.py`** — `EscalationEngine` | Rung ladder: Log → Warn → Mute → Kick → Ban. Enforces: escalation ordering (can't skip rungs), min warnings before kick/ban, warning expiry window, protected player check. | 1.5, 1.8, 4.1 | §12 | `test_escalation_engine.py` | TODO |
| **9.4** | **`src/loops/moderation_loop.py`** — `ModerationLoop` | Event-driven. On `PlayerChatEvent`: regex filter → (if pass) LLM classify_chat → confidence downgrade if < 0.7 → escalation engine → execute action. On `BlockBreak/Place`: grief detector → (if suspicious) LLM grief_assessment → escalation. Skip synthetic events. | 9.1, 9.2, 9.3, 6.10, 7.1 | §9 | `test_moderation_loop.py` | TODO |
| **9.5** | **`tests/unit/test_escalation_engine.py`** | 10 tests from TEST-PLAN §4.4: first offense note, first warn, second warn, third warn mute, kick requires warnings, kick allowed, ban requires warnings, old warnings expire. | 9.3 | TP§4.4 | — | TODO |
| **9.6** | **`tests/unit/test_grief_detector.py`** | Score calculation tests: normal mining pattern, suspicious high rate, grief near spawn, trust score influence. | 9.2 | — | — | TODO |
| **9.7** | **`tests/integration/test_moderation_loop.py`** | 8 tests from TEST-PLAN §5.3: safe message, warn message, low confidence downgrade, mute after repeated warns, grief auto-handled, grief LLM consulted, synthetic event ignored, protected player. | 9.4 | TP§5.3 | — | TODO |

---

## Phase 10: Admin Loop

> **Goal**: Welcome messages, AFK detection, scheduled maintenance.
> **Effort**: 1 day | **Dependencies**: Phase 9

| ID | Task | Description | Deps | Ref | Test | Status |
| --- | --- | --- | --- | --- | --- | --- |
| **10.1** | **`src/loops/admin_loop.py`** — `AdminLoop` | 30s tick + event-driven for PlayerJoin. Welcome messages (new vs returning player via state store). AFK detection (track last activity, warn after threshold, kick after extended). Scheduled maintenance announcements. | 6.10, 7.1, 1.8 | §3.1 | — | TODO |
| **10.2** | **`src/loops/memory_loop.py`** — `MemoryLoop` | 60s tick. Call `state_store.flush_to_disk()`. Prune old events from hot memory. Update statistics. | 1.8, 1.9, 3.1 | §3.1 | — | TODO |
| **10.3** | **Test admin loop welcome messages** | Integration test: mock PlayerJoin event, verify welcome message composed via LLM and sent via execute_command. | 10.1 | — | — | TODO |

---

## Phase 11: Integration, Polish & CI

> **Goal**: Wire everything together, comprehensive tests, CI pipeline, final audit.
> **Effort**: 2 days | **Dependencies**: All previous phases

| ID | Task | Description | Deps | Ref | Test | Status |
| --- | --- | --- | --- | --- | --- | --- |
| **11.1** | **`tests/conftest.py`** — Shared fixtures | `MockMcpClient`, `MockLlmEngine`, `FrozenClock`, `mock_mcp_api` (respx), `default_rules`, `strict_rules`, `tmp_state_dir`. All from TEST-PLAN §3. | All models | TP§3 | — | TODO |
| **11.2** | **`tests/fixtures/rules_configs.py`** + **`state_snapshots.py`** | Various rules.yml configs (default, strict, permissive). Pre-built state snapshots for load tests. | 0.4, 1.8 | TP§3 | — | TODO |
| **11.3** | **`tests/integration/test_observe_loop.py`** | 6 tests from TEST-PLAN §5.1: builds snapshot, publishes to event bus, survives API error, handles timeout, respects interval, uses server time. | 3.3 | TP§5.1 | — | TODO |
| **11.4** | **`tests/integration/test_sse_reconnect.py`** | 4 tests from TEST-PLAN §5.6: reconnect after disconnect, resyncs state, exponential backoff, synthetic events marked. | 2.3 | TP§5.6 | — | TODO |
| **11.5** | **`tests/integration/test_mcp_client.py`** | HTTP-level integration tests using `respx`: all endpoints return correct types, error responses handled, timeouts handled. | 2.1, 2.8 | TP§5 | — | TODO |
| **11.6** | **LLM output shape tests** | 5 tests from TEST-PLAN §6.3: valid tool call, no tool call, unknown tool name, missing required param, LLM timeout. | 6.10 | TP§6.3 | — | TODO |
| **11.7** | **Prompt golden-file tests** | Parametrized test from TEST-PLAN §6.4: assert each skill's prompt matches its golden file. | 6.14 | TP§6.4 | — | TODO |
| **11.8** | **Thread safety audit** | Review all shared mutable state. Ensure: StateStore uses locks for dict access, event bus queues are asyncio-safe, hot memory deques bounded. Document any remaining concerns. | All | §22 | — | TODO |
| **11.9** | **Discord notifier** | `src/util/discord_notifier.py` — `DiscordNotifier` with webhook POST for 8 alert event types: human_referral, safe_mode, tps_critical, agent_crash, mass_disconnect, ban_issued, feedback_loop, plugin_missing. | 3.6 | §27 | — | TODO |
| **11.10** | **`src/util/metrics.py`** — Internal agent metrics | Track: actions_taken, actions_blocked, llm_calls, llm_latency_ms, llm_failures, loop_ticks per loop, warnings_issued. Expose via structlog context or optional `/metrics` endpoint. | 3.6 | §27 | `test_metrics.py` | TODO |
| **11.11** | **`.github/workflows/test.yml`** — CI pipeline | GitHub Actions: setup Python 3.12, install deps, run unit tests, run integration tests, coverage report, fail if < 85%. | 0.2 | TP§8.3 | — | TODO |
| **11.12** | **`agent/README.md`** | Setup instructions, config guide, running locally, running tests, architecture overview. | All | — | — | TODO |
| **11.13** | **Final confidence audit** | Re-read entire design doc against implemented code. Identify any remaining gaps. Document in a final AUDIT.md. | All | — | — | TODO |

---

## Phase P: Plugin Improvements (Optional, Parallel)

> **Goal**: Enhance `mcp-ai-tooling` Java plugin for better agent support.
> These are **not blockers** — the agent works without them — but they improve accuracy.
> **Effort**: ~3 days total | **Dependencies**: None (can be done in parallel)

| ID | Task | Description | Deps | Ref | Test | Status |
| --- | --- | --- | --- | --- | --- | --- |
| **P.1** | **TPS in `/server/status`** | Add `tps_1m`, `tps_5m`, `tps_15m` fields to `ServerController.serverStatus()`. Currently TPS only in `/health` (single value). | — | §28 P-1 | Java unit test | TODO |
| **P.2** | **True server uptime** | Store `onEnable()` timestamp, compute real `uptime_ms` in `ServerController`. Current value is wall-clock, not uptime. | — | §28 P-2 | Java unit test | TODO |
| **P.3** | **World full-time** | Add `fullTime` field to `buildWorldSummary()` via `world.getFullTime()`. | — | §28 P-3 | Java unit test | TODO |
| **P.4** | **Player location in player list** | Add `location` to `ServerController.listPlayers()` for proximity-based grief detection. | — | §28 P-4 | Java unit test | TODO |
| **P.5** | **Paper `AsyncChatEvent`** | Add Paper-native `AsyncChatEvent` handler with fallback to Bukkit event. | — | §28 P-5 | Java unit test | TODO |
| **P.6** | **SSE event filtering** | Per-subscription event type filtering in `SseSessionManager`. | — | §28 P-6 | Java unit test | TODO |
| **P.7** | **Command output capture** | Capture command feedback text, include in `CommandResult` response. | — | §28 P-7 | Java unit test | TODO |

---

## Summary

| Phase | Tasks | Estimated Effort | Running Total |
| --- | --- | --- | --- |
| Phase 0: Scaffold | 5 | 0.5 day | 0.5 days |
| Phase 1: Foundation | 11 | 3 days | 3.5 days |
| Phase 2: Observe + Metrics | 8 | 2 days | 5.5 days |
| Phase 3: Loops + Startup | 10 | 2 days | 7.5 days |
| Phase 4: Policy + Governor | 5 | 1 day | 8.5 days |
| Phase 5: Tool Discovery | 2 | 1 day | 9.5 days |
| Phase 6: Skills + LLM | 15 | 3 days | 12.5 days |
| Phase 7: Actions + Verify | 5 | 2 days | 14.5 days |
| Phase 8: Recovery | 6 | 2 days | 16.5 days |
| Phase 9: Moderation | 7 | 3 days | 19.5 days |
| Phase 10: Admin | 3 | 1 day | 20.5 days |
| Phase 11: Polish + CI | 13 | 2 days | 22.5 days |
| **Total (agent)** | **90** | **~22.5 days** | |
| Phase P: Plugin (optional) | 7 | ~3 days (parallel) | |
| **Grand Total** | **97** | **~22.5 days + parallel plugin work** | |

---

## Dependency Graph (Simplified)

```
Phase 0 ─── Scaffold
   │
   ▼
Phase 1 ─── Interfaces + Models + State Store
   │
   ├──────────────────────┐
   ▼                      ▼
Phase 2 ─── Observe    Phase 4 ─── Policy + Governor
   │                      │
   ▼                      │
Phase 3 ─── Loops         │
   │                      │
   ├────┐                 │
   ▼    ▼                 │
Phase 5  Phase 6 ─── LLM │
   │       │              │
   └───┬───┘              │
       ▼                  │
   Phase 7 ─── Actions ◄─┘
       │
       ├──────────┐
       ▼          ▼
   Phase 8     Phase 9 ─── Moderation
   Recovery       │
       │          ▼
       │      Phase 10 ─── Admin
       │          │
       └────┬─────┘
            ▼
        Phase 11 ─── Polish + CI


Phase P (Plugin) ──── runs in parallel, no dependencies
```

---

*End of Implementation Task List — v1.0.0*
