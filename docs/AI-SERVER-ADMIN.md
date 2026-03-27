# AI Server Administrator — Detailed Design

## Autonomous Agent for Minecraft Server Management via `mcp-ai-tooling`

| Meta               | Value                                      |
|---------------------|--------------------------------------------|
| **Document Version** | 1.0.0-DRAFT                               |
| **Date**            | 2026-03-21                                  |
| **Depends On**      | `mcp-ai-tooling` plugin (HLD v1.0.0)       |
| **Language**        | Python 3.12+                                |
| **LLM**            | Claude (Anthropic) — pluggable              |

---

## Table of Contents

1. [Design Philosophy](#1-design-philosophy)
2. [System Architecture](#2-system-architecture)
3. [The Core Agent Loop](#3-the-core-agent-loop)
4. [Observation Subsystem](#4-observation-subsystem)
5. [Reasoning Engine](#5-reasoning-engine)
6. [Action Subsystem](#6-action-subsystem)
7. [Verification & Self-Correction Loops](#7-verification--self-correction-loops)
8. [Recovery Loops (Autonomous)](#8-recovery-loops-autonomous)
9. [Moderation Loops](#9-moderation-loops)
10. [Memory & State Management](#10-memory--state-management)
11. [Policy Engine (Hard Guardrails)](#11-policy-engine-hard-guardrails)
12. [Escalation Ladder](#12-escalation-ladder)
13. [Heartbeat & Watchdog System](#13-heartbeat--watchdog-system)
14. [Failure Modes & Self-Healing](#14-failure-modes--self-healing)
15. [LLM Tool Definitions (Dynamic)](#15-llm-tool-definitions-dynamic)
16. [Configuration](#16-configuration)
17. [Module Breakdown & File Structure](#17-module-breakdown--file-structure)
18. [Data Flow Diagrams](#18-data-flow-diagrams)
19. [Agent Startup Sequence](#19-agent-startup-sequence)
20. [Skill Library Architecture](#20-skill-library-architecture)
21. [MCP Tool Discovery](#21-mcp-tool-discovery)
22. [Thread Safety & Concurrency Model](#22-thread-safety--concurrency-model)
23. [Safe Shutdown Procedures](#23-safe-shutdown-procedures)
24. [Response Model Definitions](#24-response-model-definitions)
25. [Implementation Phases (Revised)](#25-implementation-phases-revised)
26. [Logging & Observability](#27-logging--observability)
27. [Plugin Improvement Tasks](#28-plugin-improvement-tasks)

---

## 1. Design Philosophy

### 1.1 Three Principles

1. **Observe before acting.** The agent never takes action without first building a coherent picture of the current server state. No hallucinated context — every decision is grounded in real data from the plugin API.

2. **Verify every action.** Every mutation the agent performs is followed by a verification query. If verification fails, the agent enters a self-correction loop. The server is always the source of truth, never the LLM's assumption.

3. **Fail safe, not fail silent.** When anything goes wrong — API unreachable, LLM timeout, action failed, verification mismatch — the agent has a deterministic fallback behavior defined in code, not by the LLM. The LLM is the brain; the policy engine is the spine.

### 1.2 What the LLM Does vs. What Code Does

| Responsibility | Owner | Why |
|---|---|---|
| Interpret ambiguous situations (is this chat toxic? is this behavior griefing?) | **LLM** | Requires natural language understanding and judgment |
| Decide *which* admin action fits a novel situation | **LLM** | Creative reasoning about context |
| Compose personalized player messages | **LLM** | Natural language generation |
| Enforce hard rules (never `/op`, max warnings before kick) | **Code (Policy Engine)** | Must be deterministic, not probabilistic |
| Rate-limit actions (don't kick 10 players/minute) | **Code (Action Governor)** | Must be precise timing |
| Detect TPS drop and classify severity | **Code (Threshold Logic)** | Numeric comparison, no LLM needed |
| Decide *how* to respond to a TPS drop | **LLM** (within code-defined options) | Choose between clearing entities, reducing view distance, warning players |
| Re-verify post-action state | **Code (Verifier)** | Deterministic API query, comparison |
| Reconnect to API after disconnect | **Code (Watchdog)** | Must work when LLM is unavailable |

---

## 2. System Architecture

```
┌─────────────────────────────────────────────────────────────────────────┐
│                        AI Server Admin Process                          │
│                                                                         │
│  ┌─────────────────────────────────────────────────────────────────┐    │
│  │                      WATCHDOG (Thread 1)                        │    │
│  │  - Monitors agent health                                        │    │
│  │  - Restarts crashed loops                                       │    │
│  │  - API connectivity check                                       │    │
│  │  - LLM connectivity check                                       │    │
│  │  - Deadlock detection                                           │    │
│  └──────────────┬──────────────────────────────────────────────────┘    │
│                 │ supervises                                             │
│  ┌──────────────▼──────────────────────────────────────────────────┐    │
│  │                   EVENT BUS (async queue)                        │    │
│  │  SSE events, poll results, timer ticks, internal signals        │    │
│  └──┬───────────┬───────────┬──────────┬──────────┬───────────┬────┘    │
│     │           │           │          │          │           │          │
│     ▼           ▼           ▼          ▼          ▼           ▼          │
│  ┌──────┐  ┌────────┐  ┌───────┐  ┌───────┐  ┌───────┐  ┌────────┐   │
│  │OBSERVE│  │RECOVERY│  │MODER- │  │ADMIN  │  │VERIFY │  │MEMORY  │   │
│  │ Loop  │  │ Loop   │  │ATION  │  │ Loop  │  │ Loop  │  │ Loop   │   │
│  │       │  │        │  │ Loop  │  │       │  │       │  │        │   │
│  │5s poll│  │10s     │  │event- │  │30s    │  │after  │  │60s     │   │
│  │+ SSE  │  │tick    │  │driven │  │tick   │  │every  │  │flush   │   │
│  └──┬────┘  └──┬─────┘  └──┬────┘  └──┬────┘  └──┬────┘  └──┬─────┘   │
│     │          │           │          │          │           │          │
│     └──────────┴───────────┴──────┬───┴──────────┴───────────┘          │
│                                   │                                     │
│                    ┌──────────────▼──────────────────┐                  │
│                    │       REASONING ENGINE           │                  │
│                    │    (LLM + Policy Pre/Post)       │                  │
│                    └──────────────┬──────────────────┘                  │
│                                   │                                     │
│                    ┌──────────────▼──────────────────┐                  │
│                    │       ACTION GOVERNOR            │                  │
│                    │  (rate limit, cooldowns, caps)   │                  │
│                    └──────────────┬──────────────────┘                  │
│                                   │                                     │
│                    ┌──────────────▼──────────────────┐                  │
│                    │        MCP REST CLIENT           │                  │
│                    │  (HTTP → mcp-ai-tooling:8190)    │                  │
│                    └─────────────────────────────────┘                  │
└─────────────────────────────────────────────────────────────────────────┘
          │                          ▲
          │ REST / SSE               │ REST responses
          ▼                          │
┌─────────────────────────────────────────────┐
│       Minecraft Server                       │
│       mcp-ai-tooling plugin (port 8190)      │
│       Bukkit / Paper 1.20–1.21               │
└─────────────────────────────────────────────┘
```

### 2.1 Key Architectural Decisions

| Decision | Rationale |
|---|---|
| **Multiple independent loops** (not one giant loop) | Each concern (observation, recovery, moderation, admin) has different tick rates and failure modes. A crash in moderation shouldn't stop recovery from working. |
| **Central event bus** | Decouples producers (SSE listener, pollers) from consumers (loops). Allows replay, buffering, and prioritization. |
| **Action Governor as a separate layer** | Even if the LLM says "kick 50 players", the governor enforces hard rate limits. This is the last line of defense before the REST call. |
| **Watchdog in a separate thread** | If the async event loop freezes (e.g., LLM call hangs), the watchdog detects it and force-restarts the agent loop. |

---

## 3. The Core Agent Loop

This is **not** a single monolithic loop. It's a set of concurrent async tasks that communicate via the event bus.

### 3.1 Loop Registry

| Loop | Tick Rate | Trigger | Can Call LLM? | Purpose |
|---|---|---|---|---|
| **Observe Loop** | 5s poll + SSE stream | Timer + SSE events | No | Gather server state into `ServerSnapshot` |
| **Recovery Loop** | 10s tick | Timer + threshold breach | Yes (for complex decisions) | TPS recovery, resource cleanup, crash detection |
| **Moderation Loop** | Event-driven (0 latency) | Chat/join/grief SSE events | Yes | Chat filtering, grief detection, player warnings |
| **Admin Loop** | 30s tick | Timer + state changes | Yes | Welcome messages, AFK management, scheduled maintenance |
| **Verify Loop** | After every action (0 latency) | Action completion | No | Confirm actions succeeded, trigger corrections |
| **Memory Loop** | 60s flush | Timer | No | Persist player history, prune old events, update statistics |

### 3.2 Loop Lifecycle

```python
class LoopManager:
    """Manages all agent loops with independent lifecycle."""

    async def start_all(self):
        self.tasks = {
            "observe":    asyncio.create_task(self._run_loop("observe",    self.observe_loop,    5.0)),
            "recovery":   asyncio.create_task(self._run_loop("recovery",   self.recovery_loop,   10.0)),
            "moderation": asyncio.create_task(self._run_loop("moderation", self.moderation_loop, 0)),  # event-driven
            "admin":      asyncio.create_task(self._run_loop("admin",      self.admin_loop,      30.0)),
            "verify":     asyncio.create_task(self._run_loop("verify",     self.verify_loop,     0)),  # event-driven
            "memory":     asyncio.create_task(self._run_loop("memory",     self.memory_loop,     60.0)),
        }

    async def _run_loop(self, name: str, fn, interval: float):
        """
        Run a loop with automatic restart on crash.
        The watchdog also monitors these externally.
        """
        consecutive_failures = 0
        MAX_FAILURES = 5
        while self.running:
            try:
                if interval > 0:
                    await fn()
                    await asyncio.sleep(interval)
                else:
                    # Event-driven: wait for event bus signal
                    event = await self.event_bus.wait_for(name)
                    await fn(event)
                consecutive_failures = 0  # reset on success
            except Exception as e:
                consecutive_failures += 1
                logger.error(f"[{name}] Loop error ({consecutive_failures}/{MAX_FAILURES}): {e}")
                if consecutive_failures >= MAX_FAILURES:
                    logger.critical(f"[{name}] Too many consecutive failures, entering safe mode")
                    await self.enter_safe_mode(reason=f"Loop '{name}' crashed {MAX_FAILURES} times")
                    consecutive_failures = 0
                await asyncio.sleep(min(2 ** consecutive_failures, 30))  # exponential backoff
```

---

## 4. Observation Subsystem

### 4.1 Two Input Channels

```
                    ┌─────────────────────┐
                    │   mcp-ai-tooling    │
                    │     REST + SSE      │
                    └───┬──────────┬──────┘
                        │          │
              ┌─────────▼──┐  ┌───▼──────────────┐
              │  Poller     │  │  SSE Listener     │
              │ (5s cycle)  │  │  (real-time)      │
              │             │  │                    │
              │ GET /health │  │ PlayerJoinEvent    │
              │ GET /players│  │ PlayerQuitEvent    │
              │ GET /world  │  │ PlayerChatEvent    │
              │             │  │ BlockBreakEvent    │
              └──────┬──────┘  │ BlockPlaceEvent    │
                     │         │ EntityDeathEvent   │
                     │         │ WeatherChangeEvent  │
                     │         │ catalog.updated     │
                     │         └──────┬──────────────┘
                     │                │
                     └───────┬────────┘
                             ▼
                    ┌────────────────────┐
                    │   ServerSnapshot   │
                    │   (unified state)  │
                    └────────────────────┘
```

### 4.2 ServerSnapshot Model

```python
@dataclass
class ServerSnapshot:
    """Complete point-in-time view of the server. Rebuilt every tick."""

    # Server health (from GET /api/v1/health + GET /api/v1/server/status)
    tps_1m: float                     # Ticks per second (1-min avg) — from /health
    tps_5m: float                     # Filled from capability query if available
    tps_15m: float                    # Filled from capability query if available
    online_players: int
    max_players: int
    server_version: str

    # Server time — the Minecraft server is the source of truth for all timestamps.
    # Agent uses server_time_ticks (world full-time) for relative timing,
    # and captures wall-clock at observation time for logging/serialization.
    server_time_ticks: int            # world.getFullTime() from world list response
    observed_at_iso: str              # ISO-8601 wall-clock captured at observation time

    # Players currently online
    players: dict[str, PlayerState]   # uuid -> PlayerState

    # World state
    worlds: list[WorldState]

    # Recent events (sliding window, last 60 seconds)
    recent_events: deque[ServerEvent]  # max 500 events

    # Chat messages (sliding window, last 5 minutes)
    recent_chat: deque[ChatMessage]    # max 200 messages

    # Derived metrics (computed, not fetched)
    tps_trend: TpsTrend               # STABLE, DECLINING, RECOVERING, CRITICAL
    player_join_rate: float           # joins per minute (last 5 min)
    block_break_rate: float           # breaks per minute per player
    entity_death_rate: float          # deaths per minute

    @property
    def is_healthy(self) -> bool:
        return self.tps_1m >= 18.0 and self.tps_trend != TpsTrend.CRITICAL

    @property
    def is_critical(self) -> bool:
        return self.tps_1m < 12.0 or self.tps_trend == TpsTrend.CRITICAL
```

### 4.3 Derived Metric Computation

The observer doesn't just collect raw data — it computes **derived signals** that loops use for decisions *without* needing the LLM:

```python
class MetricsComputer:
    """Computes derived metrics from raw observations over sliding windows."""

    def __init__(self):
        self.tps_history: deque[tuple[datetime, float]] = deque(maxlen=60)  # 5 min at 5s intervals
        self.event_windows: dict[str, deque[datetime]] = defaultdict(lambda: deque(maxlen=1000))

    def update(self, snapshot: ServerSnapshot):
        now = datetime.utcnow()
        self.tps_history.append((now, snapshot.tps_1m))

        # TPS trend detection (linear regression over last 60 seconds)
        recent = [(t, v) for t, v in self.tps_history if (now - t).seconds < 60]
        if len(recent) >= 6:
            slope = self._linear_slope([v for _, v in recent])
            if snapshot.tps_1m < 12.0:
                snapshot.tps_trend = TpsTrend.CRITICAL
            elif slope < -0.5:
                snapshot.tps_trend = TpsTrend.DECLINING
            elif slope > 0.3 and snapshot.tps_1m < 19.0:
                snapshot.tps_trend = TpsTrend.RECOVERING
            else:
                snapshot.tps_trend = TpsTrend.STABLE

        # Block break rate per player (grief detection signal)
        for event in snapshot.recent_events:
            self.event_windows[event.type].append(event.timestamp)

        # Prune old events from windows
        cutoff = now - timedelta(minutes=5)
        for key in self.event_windows:
            while self.event_windows[key] and self.event_windows[key][0] < cutoff:
                self.event_windows[key].popleft()

        # Compute rates
        minutes = 5.0
        bb_count = len(self.event_windows.get("BlockBreakEvent", []))
        player_count = max(snapshot.online_players, 1)
        snapshot.block_break_rate = bb_count / minutes / player_count

    def get_player_break_rate(self, player_name: str) -> float:
        """Per-player block break rate for grief detection."""
        # ... filter block break events by player

    @staticmethod
    def _linear_slope(values: list[float]) -> float:
        """
        Compute the slope of a simple linear regression over evenly-spaced values.
        Positive slope = increasing trend, negative = decreasing.
        Uses the ordinary least-squares formula: slope = Σ((xi - x̄)(yi - ȳ)) / Σ((xi - x̄)²)
        Returns 0.0 if fewer than 2 data points.
        """
        n = len(values)
        if n < 2:
            return 0.0
        x_mean = (n - 1) / 2.0
        y_mean = sum(values) / n
        numerator = sum((i - x_mean) * (y - y_mean) for i, y in enumerate(values))
        denominator = sum((i - x_mean) ** 2 for i in range(n))
        if denominator == 0:
            return 0.0
        return numerator / denominator
```

### 4.4 Event Priority Classification

Not all events are equal. The observer classifies incoming events before putting them on the bus:

| Priority | Events | Consumer Loop | Latency Target |
|---|---|---|---|
| **P0 — CRITICAL** | TPS < 10, server error, plugin crash | Recovery Loop | < 1s |
| **P1 — HIGH** | Chat message, player join/quit | Moderation Loop | < 2s |
| **P2 — NORMAL** | Block break/place, entity death | Moderation Loop (batch) | < 5s |
| **P3 — LOW** | Weather change, catalog update | Admin Loop | < 30s |

```python
class EventBus:
    """Priority-based async event bus."""

    def __init__(self):
        self._queues: dict[str, asyncio.PriorityQueue] = {
            "recovery":   asyncio.PriorityQueue(maxsize=100),
            "moderation": asyncio.PriorityQueue(maxsize=500),
            "admin":      asyncio.PriorityQueue(maxsize=100),
            "verify":     asyncio.PriorityQueue(maxsize=200),
        }

    async def publish(self, event: ServerEvent):
        """Route event to the correct loop queue(s) based on type and priority."""
        if event.priority == Priority.CRITICAL:
            await self._queues["recovery"].put((0, event))
        if event.type in MODERATION_EVENTS:
            await self._queues["moderation"].put((event.priority.value, event))
        if event.type in ADMIN_EVENTS:
            await self._queues["admin"].put((event.priority.value, event))
```

---

## 5. Reasoning Engine

### 5.1 The LLM is a Tool-Calling Function (via Skills)

The LLM never has free-form output in the agent loop. It **always** responds with structured tool calls.

Instead of one monolithic system prompt, the agent uses a **Skill Library** (see §20)
of small, focused prompts. Each LLM invocation loads only the relevant skill's prompt and
tool definitions. This keeps the context window small and the responses accurate.

```
┌─────────────────────────────────────────────────────────┐
│                    LLM Invocation                        │
│                                                          │
│  Input:                                                  │
│  ┌───────────────────────────────────────────────────┐   │
│  │ Skill Prompt (focused, see §20 Skill Library)     │   │
│  │ + Situation Summary (snapshot + event + history)   │   │
│  │ + Skill-specific Tools (1-3 tool definitions)     │   │
│  └───────────────────────────────────────────────────┘   │
│                         │                                │
│                         ▼                                │
│                    Claude / GPT                           │
│                    (tool_choice: auto)                    │
│                         │                                │
│  Output (always):       ▼                                │
│  ┌───────────────────────────────────────────────────┐   │
│  │ Tool call from the skill's tool set, e.g.:        │   │
│  │   classify_chat(severity="WARN", reason="...",    │   │
│  │                  confidence=0.85)                  │   │
│  │                                                    │   │
│  │ Note: The LLM MUST call a tool — it cannot just   │   │
│  │ return text. Each skill defines its own tools.     │   │
│  └───────────────────────────────────────────────────┘   │
└─────────────────────────────────────────────────────────┘
```

### 5.2 Context Window Management

The LLM has limited context. Because we use the Skill Library (§20), each invocation is
much smaller than a monolithic prompt approach:

| Section | Token Budget | Content |
|---|---|---|
| Skill prompt | ~200-400 tokens | Focused role + rules for this specific task |
| Situation summary | ~400 tokens | TPS, player count, health status (prose, not JSON) |
| Triggering event(s) | ~200 tokens | The specific event(s) this invocation responds to |
| Player history (if relevant) | ~300 tokens | Past warnings, infractions for involved player(s) |
| Recent agent actions | ~200 tokens | Last 5 actions taken (avoid repeating ourselves) |
| Skill tool definitions | ~200-400 tokens | Only the tools for THIS skill (1-3 tools) |
| **Total budget** | **~1500-1900 tokens** | Much smaller than monolithic approach |

```python
class ContextBuilder:
    """Builds the user-message context for a skill invocation."""

    def build_situation_context(self, snapshot: ServerSnapshot, trigger: ServerEvent,
                                recent_actions: list[AgentAction],
                                memory: PlayerMemory) -> str:
        """
        Builds the 'user' message content. The 'system' message comes from
        the selected skill's prompt (see §20 Skill Library Architecture).

        Concise natural-language summary, NOT raw JSON.
        The LLM reasons better over prose than over JSON dumps.
        """
        report = f"""## Current Server State
- TPS: {snapshot.tps_1m:.1f} (trend: {snapshot.tps_trend.name})
- Players: {snapshot.online_players}/{snapshot.max_players}
- Server health: {"HEALTHY" if snapshot.is_healthy else "DEGRADED" if not snapshot.is_critical else "CRITICAL"}

## What Just Happened
{self._describe_event(trigger)}

## Recent Actions You've Taken (last 5)
{self._describe_recent_actions(recent_actions)}
"""
        if memory and memory.has_relevant_history(trigger):
            report += f"\n## Player History\n{memory.summarize_for(trigger.player_name)}\n"

        return report
```

### 5.3 Decision Categories

Not every decision needs the LLM. The reasoning engine uses a **tiered decision model**:

```
Event arrives
     │
     ▼
┌─────────────────────────────┐
│ Tier 1: CODE-ONLY DECISION  │  ← Deterministic, no LLM
│                              │
│ Is TPS < 5?                  │──Yes──▶ EMERGENCY: kill entities, reduce view dist
│ Is player on ban-list?       │──Yes──▶ AUTO-BAN (no discussion)
│ Is command on blacklist?     │──Yes──▶ BLOCK (policy engine)
│ Has player been warned 3x?   │──Yes──▶ AUTO-KICK (escalation ladder)
│ Is agent rate-limited?       │──Yes──▶ DEFER (queue for later)
└──────────────┬──────────────┘
               │ No code-only rule matched
               ▼
┌─────────────────────────────┐
│ Tier 2: LLM-ASSISTED        │  ← LLM chooses from pre-defined options
│                              │
│ Is this chat message toxic?  │──LLM──▶ classify(SAFE|WARN|MUTE|KICK)
│ Is this block pattern grief? │──LLM──▶ classify(NORMAL|SUSPICIOUS|GRIEF)
│ TPS is 14, what should we do?│──LLM──▶ choose(CLEAR_ENTITIES|REDUCE_MOB_CAP|WARN_PLAYERS|WAIT)
│ Player asked a question      │──LLM──▶ compose(response_message)
└──────────────┬──────────────┘
               │ LLM returned tool call(s)
               ▼
┌─────────────────────────────┐
│ Tier 3: POLICY POST-CHECK    │  ← Code validates LLM's decision
│                              │
│ Does action violate policy?  │──Yes──▶ BLOCK + log policy override
│ Is action on cooldown?       │──Yes──▶ DEFER
│ Has action cap been hit?     │──Yes──▶ SKIP + log
└──────────────┬──────────────┘
               │ All checks pass
               ▼
         Execute action
```

---

## 6. Action Subsystem

### 6.1 Action Governor

The governor is the **last checkpoint** between a decision and a REST API call. It enforces hard limits that neither the LLM nor any loop can bypass:

```python
class ActionGovernor:
    """
    Rate-limits and caps all outgoing actions.
    This is NOT the plugin's rate limiter (that's server-side).
    This is the agent's own self-regulation.
    """

    def __init__(self, config: GovernorConfig):
        self.config = config
        self.action_counts: dict[str, deque[datetime]] = defaultdict(lambda: deque(maxlen=1000))
        self.cooldowns: dict[str, datetime] = {}

    async def may_execute(self, action: AgentAction) -> tuple[bool, str]:
        """Check if this action is allowed right now. Returns (allowed, reason)."""
        now = datetime.utcnow()

        # 1. Global action rate limit (e.g., max 10 actions/minute)
        global_recent = sum(
            1 for ts in self.action_counts["__global__"]
            if (now - ts).seconds < 60
        )
        if global_recent >= self.config.max_actions_per_minute:
            return False, f"Global rate limit: {global_recent}/{self.config.max_actions_per_minute} per minute"

        # 2. Per-action-type rate limit
        type_key = action.action_type
        type_recent = sum(
            1 for ts in self.action_counts[type_key]
            if (now - ts).seconds < 60
        )
        type_limit = self.config.per_type_limits.get(type_key, self.config.default_type_limit)
        if type_recent >= type_limit:
            return False, f"Type rate limit for '{type_key}': {type_recent}/{type_limit} per minute"

        # 3. Per-player cooldown (can't kick the same player twice in 5 minutes)
        if action.target_player:
            cooldown_key = f"{type_key}:{action.target_player}"
            if cooldown_key in self.cooldowns:
                remaining = (self.cooldowns[cooldown_key] - now).seconds
                if remaining > 0:
                    return False, f"Cooldown for {cooldown_key}: {remaining}s remaining"

        # 4. Severity escalation check (can't ban without prior warnings)
        if action.action_type == "ban_player" and action.target_player:
            prior_warnings = self.get_warning_count(action.target_player)
            if prior_warnings < self.config.min_warnings_before_ban:
                return False, f"Cannot ban: only {prior_warnings} warnings (need {self.config.min_warnings_before_ban})"

        return True, "OK"

    def record_action(self, action: AgentAction):
        now = datetime.utcnow()
        self.action_counts["__global__"].append(now)
        self.action_counts[action.action_type].append(now)
        if action.target_player and action.cooldown_seconds > 0:
            self.cooldowns[f"{action.action_type}:{action.target_player}"] = \
                now + timedelta(seconds=action.cooldown_seconds)
```

### 6.2 Action Execution Pipeline

Every action goes through this exact pipeline:

```
LLM tool call
     │
     ▼
┌──────────────────┐
│ 1. VALIDATE       │  Schema check: are all required params present? Types correct?
│    (code)         │──FAIL──▶ Log error, do NOT retry (bad LLM output)
└────────┬─────────┘
         │ PASS
         ▼
┌──────────────────┐
│ 2. POLICY CHECK   │  Does this violate any hard rule in rules.yml?
│    (code)         │──BLOCK──▶ Log policy override, notify LLM on next invocation
└────────┬─────────┘
         │ PASS
         ▼
┌──────────────────┐
│ 3. GOVERNOR CHECK │  Rate limit? Cooldown? Severity check?
│    (code)         │──DEFER──▶ Queue for later execution
└────────┬─────────┘
         │ PASS
         ▼
┌──────────────────┐
│ 4. PRE-SNAPSHOT   │  For world mutations: create rollback snapshot via MCP API
│    (REST call)    │──FAIL──▶ Abort action, log error
└────────┬─────────┘
         │ OK
         ▼
┌──────────────────┐
│ 5. EXECUTE        │  Send the REST call to mcp-ai-tooling
│    (REST call)    │──FAIL──▶ Retry up to 2x, then log failure
└────────┬─────────┘
         │ OK
         ▼
┌──────────────────┐
│ 6. RECORD         │  Log action in audit + memory + governor
│    (internal)     │
└────────┬─────────┘
         │
         ▼
┌──────────────────┐
│ 7. VERIFY         │  Queue verification check (re-query state after delay)
│    (event bus)    │
└──────────────────┘
```

### 6.3 MCP Client Wrapper

```python
class McpClient:
    """
    Typed wrapper around all mcp-ai-tooling REST endpoints.
    URLs map to actual plugin routes.
    """

    def __init__(self, base_url: str, token: str):
        self.base_url = base_url.rstrip("/")
        self.headers = {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}
        self.client = httpx.AsyncClient(timeout=10.0, headers=self.headers)

    # ── Health ──
    async def ping(self) -> PingResponse: ...                       # GET  /api/v1/ping
    async def health(self) -> HealthResponse: ...                   # GET  /api/v1/health

    # ── Server ──
    async def server_status(self) -> ServerStatusResponse: ...      # GET  /api/v1/server/status
    async def server_players(self) -> PlayerListResponse: ...       # GET  /api/v1/server/players
    async def server_plugins(self) -> PluginListResponse: ...       # GET  /api/v1/server/plugins

    # ── Catalog (tool discovery) ──
    async def catalog(self) -> CatalogResponse: ...                 # GET  /api/v1/catalog
    async def catalog_search(self, query: str) -> CatalogResponse:  # GET  /api/v1/catalog/search?q=...
        ...
    async def catalog_get(self, cap_id: str) -> CapabilityResponse: # GET  /api/v1/catalog/{id}
        ...

    # ── Commands ──
    async def execute_command(self, command: str) -> CommandResult:  # POST /api/v1/commands/execute
        ...

    # ── World Queries ──
    async def list_worlds(self) -> WorldListResponse: ...           # GET  /api/v1/world
    async def get_block(self, world: str, x: int, y: int,
                        z: int) -> BlockResponse: ...               # GET  /api/v1/world/block
    async def get_entities(self, world: str,
                           type: str = "") -> EntityListResponse:   # GET  /api/v1/world/entities
        ...

    # ── World Mutations ──
    async def set_blocks(self, payload: dict) -> MutationResult:    # POST /api/v1/world/blocks/set
        ...

    # ── Events (SSE) ──
    async def subscribe_events(self,
                               event_types: list[str]) -> SubscriptionResponse: ...
    async def unsubscribe_events(self, sub_id: str) -> None: ...
    async def open_sse_stream(self) -> AsyncIterator[ServerEvent]:  # GET  /api/v1/events (SSE)
        ...

    # ── Tasks ──
    async def list_tasks(self) -> TaskListResponse: ...             # GET  /api/v1/tasks
    async def schedule_task(self, command: str, delay_ticks: int = 0,
                            period_ticks: int = 0) -> TaskResponse: # POST /api/v1/tasks/schedule
        ...
    async def cancel_task(self, task_id: str) -> None: ...          # DELETE /api/v1/tasks/{id}

    # ── Adapters ──
    async def list_adapters(self) -> AdapterListResponse: ...       # GET  /api/v1/adapters
    async def get_adapter(self, plugin: str) -> AdapterResponse:    # GET  /api/v1/adapters/{plugin}
        ...
    async def invoke_adapter(self, plugin: str, action: str,
                             params: dict) -> AdapterResult: ...    # POST /api/v1/adapters/{plugin}/{action}

    # ── Rollback ──
    async def list_snapshots(self) -> SnapshotListResponse: ...     # GET  /api/v1/rollback/snapshots
    async def get_snapshot(self, snap_id: str) -> SnapshotResponse: # GET  /api/v1/rollback/snapshots/{id}
        ...
    async def restore_snapshot(self, snap_id: str) -> RestoreResult:# POST /api/v1/rollback/snapshots/{id}/restore
        ...

    # ── Audit ──
    async def query_audit(self, agent_id: str = None,
                          since: str = None,
                          limit: int = 50) -> AuditListResponse:    # GET  /api/v1/audit
        ...
```

---

## 7. Verification & Self-Correction Loops

### 7.1 Every Action Gets Verified

This is the most important loop. **No action is considered complete until verified.**

```python
class VerificationLoop:
    """
    After every action, verify the server state reflects the expected outcome.
    If it doesn't, enter a self-correction cycle.
    """

    MAX_CORRECTION_ATTEMPTS = 3

    async def verify_action(self, action: CompletedAction):
        """Called after every action execution."""
        for attempt in range(1, self.MAX_CORRECTION_ATTEMPTS + 1):
            # Wait a beat for the server to process the action
            await asyncio.sleep(action.verify_delay_seconds)

            # Query current state
            actual_state = await self._query_relevant_state(action)

            # Compare expected vs actual
            result = self._check_expectation(action, actual_state)

            if result.matches:
                logger.info(f"[verify] Action '{action.type}' verified OK on attempt {attempt}")
                await self.memory.record_verification(action, success=True, attempts=attempt)
                return

            logger.warning(f"[verify] Mismatch on attempt {attempt}: "
                          f"expected={result.expected}, actual={result.actual}")

            if attempt < self.MAX_CORRECTION_ATTEMPTS:
                # Self-correction: try to fix it
                correction = await self._plan_correction(action, result)
                if correction:
                    logger.info(f"[verify] Attempting correction: {correction}")
                    await self.action_executor.execute(correction)
                else:
                    logger.warning(f"[verify] No correction available, retrying verification")
            else:
                # Give up — log failure and optionally rollback
                logger.error(f"[verify] Action '{action.type}' failed verification after "
                            f"{self.MAX_CORRECTION_ATTEMPTS} attempts")
                await self._handle_verification_failure(action, result)

    async def _query_relevant_state(self, action: CompletedAction) -> dict:
        """Query the specific state that this action should have changed."""
        match action.type:
            case "execute_command" if "weather" in action.params.get("command", ""):
                worlds = await self.mcp.list_worlds()
                return {"weather": worlds[0].has_storm if worlds else None}

            case "kick_player":
                players = await self.mcp.server_players()
                player_names = {p.name for p in players}
                return {"player_online": action.params["player"] in player_names}

            case "mutate_blocks":
                blocks = await self.mcp.query_blocks(
                    action.params["world"],
                    action.expected_region
                )
                return {"blocks": blocks}

            case "execute_command" if "gamerule" in action.params.get("command", ""):
                status = await self.mcp.server_status()
                return {"status": status}

            case _:
                # Generic: re-query server status
                return {"status": await self.mcp.server_status()}

    def _check_expectation(self, action: CompletedAction, actual: dict) -> VerifyResult:
        """Compare expected outcome with actual state."""
        match action.type:
            case "kick_player":
                expected_offline = True
                actual_online = actual.get("player_online", True)
                return VerifyResult(
                    matches=not actual_online,
                    expected="player offline",
                    actual="player online" if actual_online else "player offline"
                )

            case "execute_command" if "weather clear" in action.params.get("command", ""):
                has_storm = actual.get("weather", True)
                return VerifyResult(
                    matches=not has_storm,
                    expected="no storm",
                    actual="storm active" if has_storm else "no storm"
                )

            case _:
                # For actions without specific verification, check the API response was success
                return VerifyResult(matches=action.api_response.success,
                                    expected="success", actual=str(action.api_response))

    async def _plan_correction(self, action: CompletedAction, mismatch: VerifyResult) -> AgentAction | None:
        """
        Plan a correction for a failed verification.
        Simple cases are handled in code; complex cases go to the LLM.
        """
        match action.type:
            case "kick_player" if not mismatch.matches:
                # Player is still online — retry the kick
                return AgentAction(type="execute_command",
                                   params={"command": f"kick {action.params['player']} {action.params.get('reason', '')}"})

            case "execute_command":
                # Generic command retry
                return AgentAction(type="execute_command", params=action.params)

            case _:
                # Ask the LLM what to do
                return await self.reasoning.plan_correction(action, mismatch)

    async def _handle_verification_failure(self, action: CompletedAction, mismatch: VerifyResult):
        """Last resort when verification fails after all retries."""
        logger.error(f"[verify] UNRESOLVED: {action.type} -> {mismatch}")

        # For world mutations, rollback
        if action.type in ("mutate_blocks", "spawn_entity") and action.snapshot_id:
            logger.warning(f"[verify] Rolling back snapshot {action.snapshot_id}")
            await self.mcp.restore_snapshot(action.snapshot_id)

        # Record in memory for human review
        await self.memory.record_unresolved_action(action, mismatch)
```

### 7.2 Verification Timing

Different actions need different verification delays:

| Action | Verify After | What to Check |
|---|---|---|
| Command execution | 0.5s | Command output in API response |
| Kick player | 1.0s | Player no longer in `/server/players` |
| Weather change | 1.0s | World info shows correct weather |
| Block mutation | 0.5s | Block query shows new materials |
| Entity spawn | 0.5s | Entity query shows new entity |
| Gamerule change | 1.0s | Server status reflects change |
| Task schedule | 0.2s | Task appears in task list |
| Adapter invocation | 1.0s | Adapter-specific state check |

---

## 8. Recovery Loops (Autonomous)

These loops detect server health problems and fix them **without** waiting for human intervention.

### 8.1 TPS Recovery Loop

```
┌──────────────────────────────────────────────────────────────────┐
│                     TPS RECOVERY STATE MACHINE                    │
│                                                                   │
│  ┌──────────┐    TPS ≥ 18     ┌──────────┐    TPS drops          │
│  │ HEALTHY  │◄────────────────│RECOVERING│◄──────────┐           │
│  │          │                 │          │           │           │
│  │ TPS ≥ 18 │                 │ Actions  │           │           │
│  │ No action│                 │ working  │           │           │
│  └────┬─────┘                 └──────────┘           │           │
│       │ TPS < 18                                      │           │
│       ▼                                               │           │
│  ┌──────────┐    TPS < 15    ┌──────────┐    TPS < 10 ┌────────┐│
│  │ DEGRADED │───────────────▶│ STRESSED │────────────▶│CRITICAL││
│  │          │                │          │             │        ││
│  │ Actions: │                │ Actions: │             │Actions:││
│  │ -warn    │                │ -clear   │             │-kill   ││
│  │  staff   │                │  items   │             │ all    ││
│  │ -monitor │                │ -reduce  │             │ mobs   ││
│  │  closely │                │  mob cap │             │-reduce ││
│  │          │                │ -warn    │             │ view   ││
│  │          │                │  players │             │ dist   ││
│  │          │                │          │             │-safe   ││
│  │          │                │          │             │ mode   ││
│  └──────────┘                └──────────┘             └────────┘│
└──────────────────────────────────────────────────────────────────┘
```

```python
class TpsRecoveryLoop:
    """
    Autonomous TPS recovery with escalating interventions.
    Each severity level has a set of code-defined actions.
    The LLM is only consulted for choosing BETWEEN actions at the same level.
    """

    class TpsState(Enum):
        HEALTHY    = "healthy"     # TPS ≥ 18
        DEGRADED   = "degraded"    # 15 ≤ TPS < 18
        STRESSED   = "stressed"    # 10 ≤ TPS < 15
        CRITICAL   = "critical"    # TPS < 10

    ACTIONS_BY_STATE = {
        TpsState.DEGRADED: [
            # Code-only actions (no LLM needed)
            "notify_admins",
            "increase_monitoring_frequency",
        ],
        TpsState.STRESSED: [
            # LLM picks the best combination for the situation
            "clear_ground_items",       # /minecraft:kill @e[type=item]
            "reduce_mob_spawn_rate",    # gamerule randomTickSpeed 1
            "reduce_view_distance",     # server.properties tweak (if Paper API available)
            "warn_players",             # "Server experiencing lag, please be patient"
            "disable_redstone_heavy_chunks",  # via WorldGuard adapter if available
        ],
        TpsState.CRITICAL: [
            # Emergency — code executes ALL of these immediately, no LLM
            "kill_all_hostile_mobs",    # /kill @e[type=!player,type=!villager]
            "clear_all_ground_items",
            "set_view_distance_minimum",
            "enable_safe_mode",         # block all AI mutations to stop feedback loops
            "broadcast_emergency",      # "EMERGENCY: Server under heavy load"
            "cancel_all_agent_tasks",   # cancel any scheduled tasks we created
        ],
    }

    async def tick(self, snapshot: ServerSnapshot):
        current_state = self._classify_tps(snapshot.tps_1m)
        previous_state = self.state

        if current_state == previous_state:
            # State unchanged — check if recovery actions are working
            if current_state in (self.TpsState.STRESSED, self.TpsState.CRITICAL):
                await self._check_recovery_progress(snapshot)
            return

        # State transition detected
        logger.info(f"[tps-recovery] State transition: {previous_state.value} → {current_state.value}")
        self.state = current_state
        self.state_entered_at = datetime.utcnow()

        if current_state == self.TpsState.HEALTHY:
            await self._on_recovery_complete(snapshot, previous_state)
        elif current_state == self.TpsState.DEGRADED:
            await self._on_degraded(snapshot)
        elif current_state == self.TpsState.STRESSED:
            await self._on_stressed(snapshot)
        elif current_state == self.TpsState.CRITICAL:
            await self._on_critical(snapshot)

    async def _on_critical(self, snapshot: ServerSnapshot):
        """
        CRITICAL: Execute ALL emergency actions immediately. No LLM.
        This is the "pull the fire alarm" path.
        """
        logger.critical(f"[tps-recovery] CRITICAL TPS: {snapshot.tps_1m:.1f}")

        for action_name in self.ACTIONS_BY_STATE[self.TpsState.CRITICAL]:
            try:
                await self._execute_recovery_action(action_name, snapshot)
            except Exception as e:
                logger.error(f"[tps-recovery] Emergency action '{action_name}' failed: {e}")
                # Don't stop — keep trying remaining actions

    async def _on_stressed(self, snapshot: ServerSnapshot):
        """
        STRESSED: Ask the LLM which subset of actions to take.
        The LLM chooses from the pre-defined list, it doesn't invent actions.
        """
        available_actions = self.ACTIONS_BY_STATE[self.TpsState.STRESSED]
        chosen = await self.reasoning.choose_recovery_actions(
            snapshot=snapshot,
            available_actions=available_actions,
            context=f"TPS at {snapshot.tps_1m:.1f}, trend: {snapshot.tps_trend.name}"
        )
        for action_name in chosen:
            await self._execute_recovery_action(action_name, snapshot)

    async def _check_recovery_progress(self, snapshot: ServerSnapshot):
        """
        If we've been in a degraded state for too long, escalate.
        If we're recovering (TPS trending up), hold steady.
        """
        time_in_state = (datetime.utcnow() - self.state_entered_at).seconds

        if snapshot.tps_trend == TpsTrend.RECOVERING:
            logger.info(f"[tps-recovery] TPS recovering ({snapshot.tps_1m:.1f}), holding actions")
            return

        # Escalation timeout: if stressed for >60s with no improvement, go critical
        if self.state == self.TpsState.STRESSED and time_in_state > 60:
            logger.warning(f"[tps-recovery] Stressed for {time_in_state}s, escalating to CRITICAL")
            self.state = self.TpsState.CRITICAL
            await self._on_critical(snapshot)

    async def _on_recovery_complete(self, snapshot: ServerSnapshot, from_state: TpsState):
        """
        Server recovered. Undo temporary measures.
        """
        logger.info(f"[tps-recovery] Recovered from {from_state.value}! TPS: {snapshot.tps_1m:.1f}")

        # Undo: restore view distance, mob spawn rates, disable safe mode (if we enabled it)
        for undo_action in self.active_recovery_actions:
            if undo_action.has_undo:
                logger.info(f"[tps-recovery] Undoing: {undo_action.name}")
                await self._execute_undo(undo_action)
        self.active_recovery_actions.clear()

        # Announce recovery
        await self.mcp.execute_command(
            f'say §a[Server] Performance recovered. TPS: {snapshot.tps_1m:.1f}'
        )
```

### 8.2 Crash Recovery Loop

Detects and recovers from various server-level problems:

```python
class CrashRecoveryLoop:
    """
    Detects server instability and takes corrective action.
    Runs on a 10-second tick.
    """

    async def tick(self, snapshot: ServerSnapshot):
        # ── Check 1: Plugin crashes ──
        # If a plugin we depend on disappeared from the plugin list, log it
        current_plugins = {p.name for p in snapshot.plugins if p.enabled}
        expected_plugins = self.config.expected_plugins  # from config
        missing = expected_plugins - current_plugins
        if missing:
            await self._handle_missing_plugins(missing, snapshot)

        # ── Check 2: Player desync ──
        # If player count dropped suddenly (>50% in one tick), something went wrong
        if self.last_player_count > 0:
            drop_ratio = 1 - (snapshot.online_players / self.last_player_count)
            if drop_ratio > 0.5 and self.last_player_count >= 5:
                await self._handle_mass_disconnect(drop_ratio, snapshot)
        self.last_player_count = snapshot.online_players

        # ── Check 3: World load check ──
        # Verify expected worlds are loaded
        world_names = {w.name for w in snapshot.worlds}
        expected_worlds = self.config.expected_worlds  # e.g., {"world", "world_nether", "world_the_end"}
        missing_worlds = expected_worlds - world_names
        if missing_worlds:
            await self._handle_missing_worlds(missing_worlds)

        # ── Check 4: Entity count explosion ──
        for world in snapshot.worlds:
            if world.entity_count > self.config.max_entities_per_world:
                await self._handle_entity_overflow(world)

        # ── Check 5: Chunk leak detection ──
        for world in snapshot.worlds:
            if world.loaded_chunks > self.config.max_loaded_chunks:
                await self._handle_chunk_leak(world)

    async def _handle_entity_overflow(self, world: WorldState):
        """
        Too many entities — likely a mob grinder, spawner exploit, or lag machine.
        Escalation: warn → reduce → kill
        """
        overflow_duration = self.entity_overflow_tracker.get(world.name, 0)
        self.entity_overflow_tracker[world.name] = overflow_duration + 10  # 10s per tick

        if overflow_duration < 30:
            # Phase 1: warn and monitor
            logger.warning(f"[recovery] Entity overflow in {world.name}: {world.entity_count}")
            await self.mcp.execute_command(
                f'say §e[Server] High entity count in {world.name} ({world.entity_count}). Investigating...'
            )
        elif overflow_duration < 60:
            # Phase 2: reduce spawn rates
            await self.mcp.execute_command('gamerule doMobSpawning false')
            self._register_undo('gamerule doMobSpawning true')
        else:
            # Phase 3: cull entities
            await self.mcp.execute_command(
                f'kill @e[type=!player,type=!villager,type=!item_frame,type=!painting]'
            )
            await self.mcp.execute_command('gamerule doMobSpawning true')
            self.entity_overflow_tracker[world.name] = 0  # reset

    async def _handle_mass_disconnect(self, drop_ratio: float, snapshot: ServerSnapshot):
        """
        >50% of players disconnected at once.
        Could be: server lag spike, network issue, crash-restart, or attack.
        """
        logger.critical(f"[recovery] Mass disconnect detected: {drop_ratio:.0%} of players lost")

        # Don't take drastic action — log and monitor
        # The TPS loop will handle performance issues
        # Focus on: is the server still responsive?
        try:
            health = await self.mcp.health()
            if health.status == "ok":
                logger.info("[recovery] Server still responsive after mass disconnect")
                # Wait and see if players reconnect
            else:
                logger.critical("[recovery] Server unhealthy after mass disconnect!")
                await self._enter_safe_mode("Mass disconnect + unhealthy server")
        except Exception:
            logger.critical("[recovery] Server UNREACHABLE after mass disconnect!")
            # Watchdog will handle reconnection
```

### 8.3 Self-Correction Examples

| Scenario | Detection | Code Response | LLM Response (if needed) |
|---|---|---|---|
| Kicked player rejoined immediately (alt account?) | Verify loop: player name different but same IP (if available) | Log suspicious rejoin | Ask LLM: "Player X was kicked, now Y joined from same pattern. Should we investigate?" |
| Weather set to clear but storm is back | Verify loop: world query shows `hasStorm: true` | Retry the weather command | — |
| Mob cap reduced but entity count still rising | Recovery loop: entity count metric | Escalate: disable mob spawning entirely | — |
| Griefing happened during recovery (mobs killed but blocks damaged) | Moderation loop: BlockBreak events from one player surging | — | Ask LLM to classify: grief or legitimate mining? |
| Agent's own block mutation created a floating structure | Verify loop: block query shows unsupported blocks | Auto-rollback via snapshot | — |
| Scheduled restart task was cancelled by another admin | Verify loop: task not in task list | Log the cancellation, don't re-create (human override) | — |

---

## 9. Moderation Loops

### 9.1 Chat Moderation Pipeline

```
PlayerChatEvent (SSE)
     │
     ▼
┌──────────────────────────┐
│ Stage 1: REGEX FILTER     │  ← Code-only, instant, no LLM
│                           │
│ Check against:            │
│ - Banned words list       │
│ - URL/IP patterns         │
│ - Repeated char spam      │
│ - ALL CAPS detection      │
│ - Message rate (flood)    │
│                           │
│ Confidence: HIGH          │
└────┬───────────┬─────────┘
     │           │
     │ CLEAN     │ FLAGGED (regex match)
     │           ▼
     │    ┌─────────────────────┐
     │    │ Auto-action:         │
     │    │ severity = rule.level│
     │    │ (WARN / MUTE / KICK) │
     │    └─────────────────────┘
     │
     ▼
┌──────────────────────────┐
│ Stage 2: CONTEXT CHECK    │  ← Code-only
│                           │
│ Check against:            │
│ - Player history (prior   │
│   warnings in memory)     │
│ - Escalation ladder       │
│   position                │
│ - Current server mood     │
│   (TPS critical? skip     │
│   non-urgent moderation)  │
│                           │
│ If player has 0 history   │
│ and message looks benign, │
│ skip LLM entirely.        │
└────┬─────────────────────┘
     │
     │ NEEDS_JUDGMENT (ambiguous, could be toxic, or player has history)
     ▼
┌──────────────────────────┐
│ Stage 3: LLM CLASSIFY     │  ← LLM call
│                           │
│ Input:                    │
│ - The chat message        │
│ - 3 messages of context   │
│   (what was said before)  │
│ - Player history summary  │
│                           │
│ Output (tool call):       │
│ - classify_chat(          │
│     severity: SAFE|WARN|  │
│       MUTE|KICK,          │
│     reason: "...",        │
│     confidence: 0.0-1.0)  │
│                           │
│ If confidence < 0.7:      │
│ → default to WARN         │
│ (never escalate on        │
│  uncertain classification)│
└────┬─────────────────────┘
     │
     ▼
┌──────────────────────────┐
│ Stage 4: EXECUTE          │
│                           │
│ Apply the decided action  │
│ through the escalation    │
│ ladder (see §12)          │
└──────────────────────────┘
```

### 9.2 Grief Detection Pipeline

```python
class GriefDetector:
    """
    Detects potential griefing through behavioral analysis.
    Uses a scoring system, NOT just raw event counts.
    """

    def __init__(self):
        self.player_scores: dict[str, float] = defaultdict(float)
        self.player_events: dict[str, deque] = defaultdict(lambda: deque(maxlen=500))
        self.GRIEF_THRESHOLD = 50.0
        self.WARN_THRESHOLD = 25.0

    def score_event(self, event: ServerEvent) -> float:
        """Assign a grief score to an event. Higher = more suspicious."""
        player = event.data.get("player", "")

        match event.type:
            case "BlockBreakEvent":
                material = event.data.get("block", {}).get("material", "")
                score = 0.0

                # Breaking many blocks rapidly
                recent_breaks = self._count_recent(player, "BlockBreakEvent", seconds=10)
                if recent_breaks > 20:
                    score += 5.0 * (recent_breaks / 20)

                # Breaking valuable/protected blocks
                if material in ("DIAMOND_BLOCK", "EMERALD_BLOCK", "BEACON", "ENCHANTING_TABLE"):
                    score += 10.0

                # Breaking near spawn (more suspicious)
                location = event.data.get("block", {})
                if abs(location.get("x", 0)) < 100 and abs(location.get("z", 0)) < 100:
                    score += 3.0

                # Breaking in a pattern (same Y level = likely flattening)
                recent_y_levels = [e.data["block"]["y"] for e in self.player_events[player]
                                   if e.type == "BlockBreakEvent"][-20:]
                if len(recent_y_levels) >= 10 and len(set(recent_y_levels)) <= 2:
                    score += 8.0  # Suspiciously flat pattern

                return score

            case "BlockPlaceEvent":
                material = event.data.get("block", {}).get("material", "")
                score = 0.0

                # Placing lava/fire/TNT
                if material in ("LAVA", "FIRE", "TNT", "WITHER_SKELETON_SKULL"):
                    score += 15.0

                # Placing many blocks rapidly (could be building, or could be spam)
                recent_places = self._count_recent(player, "BlockPlaceEvent", seconds=10)
                if recent_places > 30:
                    score += 3.0

                return score

            case _:
                return 0.0

    async def process_event(self, event: ServerEvent):
        """Process an event and check if grief threshold is reached."""
        player = event.data.get("player", "")
        if not player:
            return

        self.player_events[player].append(event)
        score = self.score_event(event)
        self.player_scores[player] += score

        # Decay: reduce score over time (grief score halves every 60s)
        self._decay_scores()

        current_score = self.player_scores[player]

        if current_score >= self.GRIEF_THRESHOLD:
            # High confidence grief — code handles it directly
            await self.escalation.escalate(player, "grief_detection",
                f"Grief score {current_score:.1f} (threshold: {self.GRIEF_THRESHOLD})")
            self.player_scores[player] = 0  # reset after action

        elif current_score >= self.WARN_THRESHOLD:
            # Moderate suspicion — ask LLM to assess
            recent_activity = self._summarize_activity(player)
            classification = await self.reasoning.classify_grief(player, recent_activity, current_score)
            if classification.is_grief:
                await self.escalation.escalate(player, "grief_detection_llm",
                    f"LLM classified as grief: {classification.reason}")

    def _decay_scores(self):
        """Exponential decay — grief score halves every 60 seconds."""
        now = datetime.utcnow()
        if not hasattr(self, '_last_decay') or (now - self._last_decay).seconds >= 10:
            decay_factor = 0.5 ** (10 / 60)  # 10-second decay step
            for player in self.player_scores:
                self.player_scores[player] *= decay_factor
            self._last_decay = now
```

### 9.3 Player Join Handling

```python
class PlayerJoinHandler:
    """Handles player join events with first-time detection and welcome messages."""

    async def on_player_join(self, event: ServerEvent):
        player_name = event.data["player"]["name"]
        player_uuid = event.data["player"]["uuid"]

        # Check memory for this player
        player_record = await self.memory.get_player(player_uuid)

        if player_record is None:
            # ── First-time player ──
            await self.memory.create_player(player_uuid, player_name)

            # Ask LLM to compose a personalized welcome
            welcome_msg = await self.reasoning.compose_welcome(
                player_name=player_name,
                server_name=self.config.server_name,
                online_players=self.snapshot.online_players
            )
            await self.mcp.execute_command(f'msg {player_name} {welcome_msg}')

        else:
            # ── Returning player ──
            player_record.last_seen = datetime.utcnow()
            player_record.join_count += 1
            await self.memory.update_player(player_record)

            # Check if player has pending infractions
            if player_record.has_pending_warnings:
                logger.info(f"[moderation] Returning player {player_name} has pending warnings")
                # Don't auto-act — let the moderation loop handle new behavior

            # Check if player was previously banned (ban evading?)
            if player_record.was_banned and not player_record.ban_expired:
                logger.warning(f"[moderation] Previously banned player {player_name} rejoined!")
                # This needs LLM judgment — could be a ban evasion or expired ban
                await self.reasoning.assess_ban_evasion(player_name, player_record)
```

---

## 10. Memory & State Management

### 10.1 Three Memory Tiers

```
┌─────────────────────────────────────────────────┐
│              MEMORY ARCHITECTURE                 │
│                                                  │
│  ┌──────────────────────────────┐               │
│  │ Tier 1: HOT MEMORY           │  In-memory     │
│  │                               │  (Python dict) │
│  │ - Current ServerSnapshot      │               │
│  │ - Last 500 events (60s)       │               │
│  │ - Last 200 chat messages (5m) │               │
│  │ - Active grief scores         │               │
│  │ - Pending verifications       │               │
│  │ - Action governor counters    │               │
│  │                               │               │
│  │ TTL: Session (volatile)       │               │
│  └──────────────┬───────────────┘               │
│                 │ all state in-memory             │
│  ┌──────────────▼───────────────┐               │
│  │ Tier 2: WARM MEMORY           │  In-memory     │
│  │                               │  (Python objs) │
│  │ - Player profiles             │               │
│  │   (uuid, name, first_seen,    │               │
│  │    last_seen, join_count)     │               │
│  │ - Warning history             │               │
│  │   (player, reason, timestamp, │               │
│  │    severity, resolved)        │               │
│  │ - Agent action log            │               │
│  │   (what the AI did and why)   │               │
│  │ - Recovery event log          │               │
│  │   (TPS events, interventions) │               │
│  │                               │               │
│  │ TTL: Persistent (survives     │               │
│  │      agent restart via JSON   │               │
│  │      disk serialization)      │               │
│  └──────────┬──────┬────────────┘               │
│             │      │ periodic flush               │
│             │      │ (every 60s + on shutdown)     │
│             │      ▼                              │
│             │  ┌────────────────────────┐         │
│             │  │ DISK (JSON files)       │         │
│             │  │  data/players.json      │         │
│             │  │  data/warnings.json     │         │
│             │  │  data/actions.json      │         │
│             │  │  data/recovery.json     │         │
│             │  │                         │         │
│             │  │ Atomic writes:          │         │
│             │  │  write → .tmp           │         │
│             │  │  rename → .json         │         │
│             │  │                         │         │
│             │  │ Loaded on startup       │         │
│             │  └────────────────────────┘         │
│             │ query for context                   │
│  ┌──────────▼───────────────────┐               │
│  │ Tier 3: COLD MEMORY           │  MCP Plugin    │
│  │                               │  Audit Log     │
│  │ - Full audit trail of every   │               │
│  │   REST call the agent made    │               │
│  │ - Rollback snapshots          │               │
│  │                               │               │
│  │ Accessed via:                 │               │
│  │  GET /api/v1/audit            │               │
│  │  GET /api/v1/rollback/...     │               │
│  │                               │               │
│  │ TTL: Configured in plugin     │               │
│  │      (default 30 days)        │               │
│  └──────────────────────────────┘               │
└─────────────────────────────────────────────────┘
```

### 10.2 State Models (In-Memory, Serialized to JSON)

All warm state lives in Python dataclasses. The `StateStore` holds everything in memory,
serializes to JSON files periodically (every `flush_interval` seconds) and on graceful
shutdown, and deserializes from JSON on startup.

```python
from dataclasses import dataclass, field, asdict
from datetime import datetime
from typing import Optional
import json, os, tempfile

# ── Data Models ──

@dataclass
class PlayerRecord:
    uuid: str
    name: str
    first_seen: str                     # ISO-8601
    last_seen: str
    join_count: int = 1
    trust_score: float = 0.5            # 0.0 (untrusted) to 1.0 (trusted)
    is_banned: bool = False
    ban_reason: Optional[str] = None
    ban_expires: Optional[str] = None   # None = permanent
    notes: Optional[str] = None         # LLM-generated behavior summary

@dataclass
class WarningRecord:
    id: int
    player_uuid: str
    timestamp: str
    severity: str                       # INFO, WARN, MUTE, KICK, BAN
    reason: str
    source: str                         # "chat_moderation", "grief_detection", "manual"
    details: Optional[dict] = None      # Full context
    resolved: bool = False
    resolved_at: Optional[str] = None
    resolved_by: Optional[str] = None   # "auto_expire", "admin_override", "appeal"

@dataclass
class AgentActionRecord:
    id: int
    timestamp: str
    action_type: str
    target: Optional[str] = None        # player name, world name, etc.
    params: Optional[dict] = None
    reason: str = ""                    # Why the agent took this action
    result: str = ""                    # SUCCESS, FAILED, BLOCKED, DEFERRED
    verified: bool = False              # Was the verification loop satisfied?
    correction_attempts: int = 0

@dataclass
class RecoveryEventRecord:
    id: int
    timestamp: str
    event_type: str                     # TPS_DROP, ENTITY_OVERFLOW, MASS_DISCONNECT, etc.
    severity: str                       # DEGRADED, STRESSED, CRITICAL
    metrics: Optional[dict] = None      # TPS values, entity counts, etc.
    actions_taken: Optional[list] = None
    resolved: bool = False
    resolved_at: Optional[str] = None
    resolution: Optional[str] = None    # How the issue resolved


# ── State Store ──

class StateStore:
    """
    All agent state lives in memory. Periodically flushed to JSON files on disk.
    Uses atomic writes (write to temp file, then os.replace) to prevent corruption.
    """

    def __init__(self, data_dir: str = "./data"):
        self.data_dir = data_dir
        os.makedirs(data_dir, exist_ok=True)

        # In-memory collections
        self.players: dict[str, PlayerRecord] = {}       # keyed by UUID
        self.warnings: list[WarningRecord] = []
        self.actions: list[AgentActionRecord] = []
        self.recovery_events: list[RecoveryEventRecord] = []

        # Auto-increment counters
        self._next_warning_id: int = 1
        self._next_action_id: int = 1
        self._next_recovery_id: int = 1

    # ── Persistence ──

    def load_from_disk(self) -> None:
        """Load all state from JSON files. Called once on startup."""
        self.players = self._load_file("players.json", self._deserialize_players)
        self.warnings = self._load_file("warnings.json", self._deserialize_warnings)
        self.actions = self._load_file("actions.json", self._deserialize_actions)
        self.recovery_events = self._load_file("recovery.json", self._deserialize_recovery)

        # Restore auto-increment counters from loaded data
        if self.warnings:
            self._next_warning_id = max(w.id for w in self.warnings) + 1
        if self.actions:
            self._next_action_id = max(a.id for a in self.actions) + 1
        if self.recovery_events:
            self._next_recovery_id = max(r.id for r in self.recovery_events) + 1

    def flush_to_disk(self) -> None:
        """Atomically write all state to JSON files. Called periodically and on shutdown."""
        self._save_file("players.json", {k: asdict(v) for k, v in self.players.items()})
        self._save_file("warnings.json", [asdict(w) for w in self.warnings])
        self._save_file("actions.json", [asdict(a) for a in self.actions])
        self._save_file("recovery.json", [asdict(r) for r in self.recovery_events])

    def _save_file(self, filename: str, data: object) -> None:
        """Atomic write: write to .tmp, then rename over the target file."""
        path = os.path.join(self.data_dir, filename)
        tmp_path = path + ".tmp"
        with open(tmp_path, "w", encoding="utf-8") as f:
            json.dump(data, f, indent=2, default=str)
        os.replace(tmp_path, path)      # atomic on POSIX & Windows (same volume)

    def _load_file(self, filename: str, deserializer):
        """Load a JSON file, returning empty collection if missing or corrupt."""
        path = os.path.join(self.data_dir, filename)
        if not os.path.exists(path):
            return deserializer(None)
        try:
            with open(path, "r", encoding="utf-8") as f:
                return deserializer(json.load(f))
        except (json.JSONDecodeError, KeyError, TypeError) as e:
            logger.warning(f"Corrupt state file {filename}, starting fresh: {e}")
            # Keep a backup of the corrupt file for debugging
            backup = path + f".corrupt.{int(time.time())}"
            os.rename(path, backup)
            return deserializer(None)

    @staticmethod
    def _deserialize_players(raw) -> dict[str, "PlayerRecord"]:
        if raw is None:
            return {}
        return {k: PlayerRecord(**v) for k, v in raw.items()}

    @staticmethod
    def _deserialize_warnings(raw) -> list["WarningRecord"]:
        if raw is None:
            return []
        return [WarningRecord(**w) for w in raw]

    @staticmethod
    def _deserialize_actions(raw) -> list["AgentActionRecord"]:
        if raw is None:
            return []
        return [AgentActionRecord(**a) for a in raw]

    @staticmethod
    def _deserialize_recovery(raw) -> list["RecoveryEventRecord"]:
        if raw is None:
            return []
        return [RecoveryEventRecord(**r) for r in raw]
```

**Key design decisions:**

- **No database, no ORM, no SQL** — everything is a Python dataclass in memory.
- **Atomic writes** — `os.replace()` is atomic on both POSIX and Windows (same volume),
  so a crash mid-write cannot produce a corrupt state file.
- **Corrupt file recovery** — if a JSON file fails to parse, the store renames it to
  `.corrupt.<timestamp>` and starts fresh. No data is silently lost.
- **Separate files per collection** — `players.json`, `warnings.json`, `actions.json`,
  `recovery.json`. This keeps individual files small and limits blast radius of corruption.
- **Flush cadence** — configurable (default 60s). Also flushes on SIGTERM/SIGINT shutdown.
  In the worst case, you lose at most 60 seconds of state.

### 10.3 Trust Score System

Players earn trust over time. Higher trust = more leniency:

```python
class TrustScoreCalculator:
    """
    Trust score: 0.0 (hostile) to 1.0 (fully trusted).
    Starting score: 0.5 (neutral).
    """

    def calculate(self, player: PlayerRecord) -> float:
        score = 0.5

        # Positive signals
        score += min(player.join_count * 0.01, 0.2)          # +0.01 per join, cap +0.2
        days_since_first = (datetime.utcnow() - player.first_seen).days
        score += min(days_since_first * 0.005, 0.2)          # +0.005 per day, cap +0.2

        # Negative signals
        recent_warnings = player.warnings_in_last(days=7)
        score -= len(recent_warnings) * 0.1                   # -0.1 per warning (last 7 days)
        if player.was_kicked_in_last(days=7):
            score -= 0.15
        if player.was_banned:
            score -= 0.3

        return max(0.0, min(1.0, score))
```

Trust score affects moderation thresholds:

| Trust | Grief threshold | Chat leniency | Warnings before kick |
|---|---|---|---|
| 0.0 – 0.2 | 25 (low, quick to flag) | Strict | 1 |
| 0.2 – 0.5 | 40 | Normal | 2 |
| 0.5 – 0.8 | 60 | Relaxed | 3 |
| 0.8 – 1.0 | 80 (high, benefit of doubt) | Very relaxed | 5 |

---

## 11. Policy Engine (Hard Guardrails)

### 11.1 `rules.yml` — Human-Defined, Code-Enforced

```yaml
# rules.yml — These rules CANNOT be overridden by the LLM.
# The policy engine checks these before and after every LLM decision.

# ── Actions the AI may NEVER take ──
forbidden_actions:
  - op_player          # Never /op anyone
  - deop_player        # Never /deop anyone
  - stop_server        # Never /stop
  - ban_ip             # IP bans are human-only
  - whitelist_remove   # Only humans remove from whitelist
  - change_gamemode_creative  # Don't give creative mode

# ── Command blacklist (supplement to plugin's blacklist) ──
forbidden_commands:
  - "op"
  - "deop"
  - "stop"
  - "restart"
  - "ban-ip"
  - "pardon-ip"
  - "whitelist remove"
  - "gamemode creative"
  - "give.*command_block"
  - "give.*barrier"

# ── Rate limits (agent-side) ──
rate_limits:
  global_max_actions_per_minute: 15
  per_type:
    kick_player: 3         # max 3 kicks per minute
    warn_player: 10        # max 10 warnings per minute
    ban_player: 1          # max 1 ban per minute
    execute_command: 10     # max 10 commands per minute
    mutate_blocks: 2        # max 2 block mutations per minute
    broadcast_message: 5    # max 5 broadcasts per minute

# ── Cooldowns ──
cooldowns:
  kick_same_player: 300    # 5 minutes before kicking same player again
  warn_same_player: 60     # 1 minute between warnings to same player
  ban_same_player: 3600    # 1 hour (shouldn't happen, but safety)
  broadcast_same_message: 120  # 2 minutes between identical broadcasts

# ── Escalation requirements ──
escalation:
  min_warnings_before_mute: 1
  min_warnings_before_kick: 2
  min_warnings_before_ban: 3
  ban_requires_confirmation: true  # LLM must explicitly confirm
  ban_max_duration_hours: 24       # AI can only temp-ban, not perma-ban

# ── Moderation thresholds ──
moderation:
  chat_llm_confidence_threshold: 0.7   # Below this, default to WARN (not KICK)
  grief_auto_threshold: 50.0            # Above this, code auto-handles
  grief_llm_threshold: 25.0             # Above this, ask LLM
  max_chat_warnings_before_mute: 3
  mute_duration_minutes: 5

# ── Recovery thresholds ──
recovery:
  tps_degraded: 18.0
  tps_stressed: 15.0
  tps_critical: 10.0
  max_entities_per_world: 5000
  max_loaded_chunks: 10000
  entity_overflow_escalation_seconds: 60
  tps_stressed_escalation_seconds: 60

# ── Protected players (never kick/ban these) ──
protected_players:
  - "server_owner_uuid_here"
  # Ops are auto-protected (checked at runtime)

# ── Safe mode triggers ──
# The agent enters safe mode automatically if:
safe_mode_triggers:
  - tps_critical_for_30s
  - agent_loop_crash_5x
  - api_unreachable_60s
  - llm_unreachable_120s
```

### 11.2 Policy Engine Implementation

```python
class PolicyEngine:
    """
    Hard guardrails. Checks EVERY action before execution.
    Returns ALLOW or BLOCK with a reason.
    The LLM cannot override a BLOCK.
    """

    def __init__(self, rules: Rules):
        self.rules = rules
        self.command_patterns = [re.compile(p) for p in rules.forbidden_commands]

    def check(self, action: AgentAction) -> PolicyResult:
        """Check an action against all policy rules. Returns ALLOW or BLOCK."""

        # 1. Forbidden action types
        if action.action_type in self.rules.forbidden_actions:
            return PolicyResult.block(f"Forbidden action type: {action.action_type}")

        # 2. Forbidden commands
        if action.action_type == "execute_command":
            command = action.params.get("command", "")
            for pattern in self.command_patterns:
                if pattern.search(command):
                    return PolicyResult.block(f"Forbidden command pattern: {pattern.pattern}")

        # 3. Protected players
        if action.target_player:
            if self._is_protected(action.target_player):
                if action.action_type in ("kick_player", "ban_player", "mute_player"):
                    return PolicyResult.block(f"Player '{action.target_player}' is protected")

        # 4. Escalation requirements
        if action.action_type == "kick_player" and action.target_player:
            warnings = self.memory.count_recent_warnings(action.target_player, days=1)
            if warnings < self.rules.escalation.min_warnings_before_kick:
                return PolicyResult.block(
                    f"Cannot kick: only {warnings} warnings "
                    f"(need {self.rules.escalation.min_warnings_before_kick})")

        if action.action_type == "ban_player" and action.target_player:
            warnings = self.memory.count_recent_warnings(action.target_player, days=7)
            if warnings < self.rules.escalation.min_warnings_before_ban:
                return PolicyResult.block(
                    f"Cannot ban: only {warnings} warnings "
                    f"(need {self.rules.escalation.min_warnings_before_ban})")

        # 5. Ban duration cap
        if action.action_type == "ban_player":
            duration = action.params.get("duration_hours", float("inf"))
            if duration > self.rules.escalation.ban_max_duration_hours:
                return PolicyResult.block(
                    f"Ban duration {duration}h exceeds max {self.rules.escalation.ban_max_duration_hours}h")

        return PolicyResult.allow()
```

### 11.3 `rules.yml` Complete Schema Definition

The following defines every valid field in `rules.yml`, its type, default value, and
validation constraints. The agent validates the full schema at startup (Step 1 of §19)
and fails fast on any invalid or unknown field.

```python
from dataclasses import dataclass, field

@dataclass
class RulesSchema:
    """
    Complete typed schema for rules.yml.
    Every field maps 1:1 to a YAML key. No extra keys are allowed.
    """

    # ── forbidden_actions: list[str] ──
    # Action type names the agent may NEVER execute.
    # Validated against known action types at load time.
    # Default: [] (empty = no restrictions beyond built-in safety)
    forbidden_actions: list[str] = field(default_factory=list)

    # ── forbidden_commands: list[str] ──
    # Regex patterns matched against command strings.
    # Each entry is compiled as re.compile(pattern, re.IGNORECASE).
    # Invalid regex → startup failure with clear error message.
    # Default: [] (but production config MUST include basics like "op", "stop")
    forbidden_commands: list[str] = field(default_factory=list)

    # ── rate_limits ──
    rate_limits: "RateLimitRules" = field(default_factory=lambda: RateLimitRules())

    # ── cooldowns ──
    cooldowns: "CooldownRules" = field(default_factory=lambda: CooldownRules())

    # ── escalation ──
    escalation: "EscalationRules" = field(default_factory=lambda: EscalationRules())

    # ── moderation ──
    moderation: "ModerationRules" = field(default_factory=lambda: ModerationRules())

    # ── recovery ──
    recovery: "RecoveryRules" = field(default_factory=lambda: RecoveryRules())

    # ── protected_players: list[str] ──
    # UUIDs (preferred) or player names. Ops are auto-protected at runtime.
    # These players can NEVER be kicked, banned, or muted by the agent.
    protected_players: list[str] = field(default_factory=list)

    # ── safe_mode_triggers: list[str] ──
    # Condition identifiers that trigger automatic safe mode.
    # Valid values (enum-like, validated at load):
    #   "tps_critical_for_30s"    — TPS below recovery.tps_critical for 30s
    #   "agent_loop_crash_5x"     — any single loop has crashed 5 times
    #   "api_unreachable_60s"     — MCP API ping fails for 60 consecutive seconds
    #   "llm_unreachable_120s"    — LLM API fails for 120 consecutive seconds
    #   "feedback_loop_detected"  — FeedbackLoopDetector triggers
    safe_mode_triggers: list[str] = field(default_factory=lambda: [
        "tps_critical_for_30s", "agent_loop_crash_5x",
        "api_unreachable_60s", "llm_unreachable_120s"
    ])

@dataclass
class RateLimitRules:
    """Rate limiting rules. All values are per-minute maximums."""
    # Global cap across all action types combined.
    # Type: int, Range: 1-100, Default: 15
    global_max_actions_per_minute: int = 15

    # Per-action-type caps. Keys must be valid action type names.
    # Type: dict[str, int], Default: see below
    # Unknown action type keys → warning at load (not fatal, future-proofing)
    per_type: dict[str, int] = field(default_factory=lambda: {
        "kick_player": 3,
        "warn_player": 10,
        "ban_player": 1,
        "mute_player": 5,
        "execute_command": 10,
        "mutate_blocks": 2,
        "broadcast_message": 5,
        "schedule_task": 5,
        "invoke_adapter": 5,
    })

@dataclass
class CooldownRules:
    """Per-player cooldowns. All values are in seconds."""
    # Minimum seconds between same action type on same player.
    # Type: int, Range: 0-86400, Default: see below
    kick_same_player: int = 300         # 5 minutes
    warn_same_player: int = 60          # 1 minute
    ban_same_player: int = 3600         # 1 hour
    mute_same_player: int = 300         # 5 minutes
    broadcast_same_message: int = 120   # 2 minutes (hashed message comparison)

@dataclass
class EscalationRules:
    """Controls escalation ladder progression."""
    # Minimum prior warnings required before each severity level.
    # Agent checks warnings within the last N days (configurable per level).
    # Type: int, Range: 0-10, Defaults: 1, 2, 3
    min_warnings_before_mute: int = 1
    min_warnings_before_kick: int = 2
    min_warnings_before_ban: int = 3

    # Warning lookback window per severity level (days).
    # Type: int, Range: 1-30
    mute_warning_lookback_days: int = 1
    kick_warning_lookback_days: int = 1
    ban_warning_lookback_days: int = 7

    # Whether ban actions require LLM to call a confirmation tool.
    # Type: bool, Default: true
    ban_requires_confirmation: bool = True

    # Maximum ban duration the AI can issue (hours).
    # Type: int, Range: 1-168 (1 week), Default: 24
    # Permanent bans are NEVER allowed by the agent.
    ban_max_duration_hours: int = 24

@dataclass
class ModerationRules:
    """Chat and grief moderation thresholds."""
    # LLM confidence threshold for accepting chat classifications.
    # Below this → default to one severity level LOWER.
    # Type: float, Range: 0.5-1.0, Default: 0.7
    chat_llm_confidence_threshold: float = 0.7

    # Grief score thresholds (from GriefDetector, 0-100 scale).
    # Above grief_auto_threshold → code handles directly (no LLM).
    # Above grief_llm_threshold → invoke grief_assessment skill.
    # Below grief_llm_threshold → ignore (normal activity).
    # Type: float, Range: 0.0-100.0
    grief_auto_threshold: float = 50.0
    grief_llm_threshold: float = 25.0

    # Chat escalation: number of chat warnings before automatic mute.
    # Type: int, Range: 1-10, Default: 3
    max_chat_warnings_before_mute: int = 3

    # Default mute duration (minutes).
    # Type: int, Range: 1-1440, Default: 5
    mute_duration_minutes: int = 5

@dataclass
class RecoveryRules:
    """TPS recovery thresholds and entity limits."""
    # TPS state classification thresholds.
    # Must satisfy: tps_critical < tps_stressed < tps_degraded ≤ 20.0
    # Type: float, Range: 1.0-20.0
    tps_degraded: float = 18.0     # Below this → DEGRADED state
    tps_stressed: float = 15.0     # Below this → STRESSED state
    tps_critical: float = 10.0     # Below this → CRITICAL state

    # Entity count thresholds (per world).
    # Type: int, Range: 100-50000
    max_entities_per_world: int = 5000

    # Loaded chunk threshold (across all worlds).
    # Type: int, Range: 100-100000
    max_loaded_chunks: int = 10000

    # How long to wait in a degraded state before escalating recovery actions.
    # Type: int (seconds), Range: 10-300
    entity_overflow_escalation_seconds: int = 60
    tps_stressed_escalation_seconds: int = 60
```

**Validation at startup:**

```python
def validate_rules(rules: RulesSchema) -> list[str]:
    """
    Validate rules at startup. Returns list of error messages.
    Non-empty list → abort startup.
    """
    errors = []

    # Validate forbidden_commands are valid regex
    for pattern in rules.forbidden_commands:
        try:
            re.compile(pattern)
        except re.error as e:
            errors.append(f"forbidden_commands: invalid regex '{pattern}': {e}")

    # Validate TPS thresholds are ordered
    r = rules.recovery
    if not (r.tps_critical < r.tps_stressed < r.tps_degraded):
        errors.append(f"recovery: TPS thresholds must be ordered: "
                      f"critical({r.tps_critical}) < stressed({r.tps_stressed}) "
                      f"< degraded({r.tps_degraded})")

    # Validate escalation ordering
    e = rules.escalation
    if not (e.min_warnings_before_mute <= e.min_warnings_before_kick
            <= e.min_warnings_before_ban):
        errors.append("escalation: warning thresholds must be ordered: "
                      "mute ≤ kick ≤ ban")

    # Validate safe_mode_triggers are known values
    known_triggers = {"tps_critical_for_30s", "agent_loop_crash_5x",
                      "api_unreachable_60s", "llm_unreachable_120s",
                      "feedback_loop_detected"}
    for trigger in rules.safe_mode_triggers:
        if trigger not in known_triggers:
            errors.append(f"safe_mode_triggers: unknown trigger '{trigger}'. "
                          f"Valid: {known_triggers}")

    # Validate confidence threshold range
    if not (0.5 <= rules.moderation.chat_llm_confidence_threshold <= 1.0):
        errors.append("moderation.chat_llm_confidence_threshold must be 0.5-1.0")

    return errors
```

---

## 12. Escalation Ladder

### 12.1 The Ladder

Every moderation action follows this escalation path. **You cannot skip rungs.**

```
┌─────────────────────────────────────────────────────────────────┐
│                      ESCALATION LADDER                           │
│                                                                  │
│  ┌──────────────┐                                                │
│  │ Rung 1: NOTE │  Internal record only. No player-visible      │
│  │              │  action. Agent remembers this for context.     │
│  └──────┬───────┘                                                │
│         │  If behavior continues (or severity is higher)         │
│         ▼                                                        │
│  ┌──────────────┐                                                │
│  │ Rung 2: WARN │  Private message to the player:               │
│  │              │  "/msg Player Please don't [reason]"           │
│  │              │  Recorded in player history.                   │
│  └──────┬───────┘                                                │
│         │  If 2+ warnings in 10 minutes                          │
│         ▼                                                        │
│  ┌──────────────┐                                                │
│  │ Rung 3: MUTE │  Player can't chat for N minutes.             │
│  │              │  "/mute Player 5m [reason]"                    │
│  │              │  (Requires Essentials adapter)                 │
│  └──────┬───────┘                                                │
│         │  If behavior continues after unmute                    │
│         ▼                                                        │
│  ┌──────────────┐                                                │
│  │ Rung 4: KICK │  Player removed from server.                  │
│  │              │  "/kick Player [reason]"                       │
│  │              │  Requires min_warnings_before_kick warnings.   │
│  └──────┬───────┘                                                │
│         │  If player returns and continues                       │
│         ▼                                                        │
│  ┌──────────────┐                                                │
│  │ Rung 5: TEMPBAN│ Player banned for max 24 hours.              │
│  │              │  "/tempban Player 24h [reason]"                │
│  │              │  Requires min_warnings_before_ban warnings.    │
│  │              │  AI cannot permaban — that's human-only.       │
│  └──────┬───────┘                                                │
│         │  If player evades or situation is severe               │
│         ▼                                                        │
│  ┌──────────────┐                                                │
│  │ Rung 6: REFER│  Agent cannot handle this. Escalate to human: │
│  │  TO HUMAN    │  - Log full context to audit                  │
│  │              │  - DM admins via Discord webhook (optional)    │
│  │              │  - Place player on watch list                  │
│  └──────────────┘                                                │
└─────────────────────────────────────────────────────────────────┘
```

### 12.2 Escalation Engine

```python
class EscalationEngine:
    """
    Manages the escalation ladder per player.
    Tracks current rung and enforces the escalation policy.
    """

    async def escalate(self, player: str, source: str, reason: str):
        """Move a player up one rung on the escalation ladder."""
        record = await self.memory.get_player_by_name(player)
        if record is None:
            record = await self.memory.create_player_by_name(player)

        current_rung = self._get_current_rung(record)
        next_rung = min(current_rung + 1, 6)

        logger.info(f"[escalation] {player}: rung {current_rung} → {next_rung} "
                    f"(source: {source}, reason: {reason})")

        # Record the warning regardless of rung
        await self.memory.add_warning(record.uuid, next_rung, reason, source)

        # Execute the rung action
        match next_rung:
            case 1:  # NOTE
                logger.info(f"[escalation] {player}: internal note recorded")

            case 2:  # WARN
                warn_msg = await self.reasoning.compose_warning(player, reason)
                await self.mcp.execute_command(f'msg {player} {warn_msg}')

            case 3:  # MUTE
                duration = self.config.moderation.mute_duration_minutes
                await self.mcp.execute_command(f'mute {player} {duration}m {reason}')
                await self.mcp.execute_command(
                    f'msg {player} §cYou have been muted for {duration} minutes: {reason}')

            case 4:  # KICK
                # Policy engine will verify min warnings are met
                kick_msg = await self.reasoning.compose_kick_reason(player, reason)
                await self.mcp.execute_command(f'kick {player} {kick_msg}')

            case 5:  # TEMPBAN
                ban_hours = min(24, self._calculate_ban_duration(record))
                await self.mcp.execute_command(f'tempban {player} {ban_hours}h {reason}')

            case 6:  # REFER TO HUMAN
                await self._refer_to_human(player, record, reason)

    def _get_current_rung(self, record: PlayerRecord) -> int:
        """Determine current escalation rung based on recent history."""
        recent = record.warnings_in_last(hours=24)
        if not recent:
            return 0
        max_severity = max(w.severity_level for w in recent)
        return max_severity

    async def _refer_to_human(self, player: str, record: PlayerRecord, reason: str):
        """Escalate to human admins — the AI has reached its limit."""
        logger.critical(f"[escalation] HUMAN REFERRAL: {player} — {reason}")

        # Broadcast to admins in-game
        await self.mcp.execute_command(
            f'say §c[AI Admin] Requesting human review for {player}: {reason}')

        # Optional: Discord webhook
        if self.config.discord_webhook_url:
            await self._send_discord_alert(player, record, reason)
```

---

## 13. Heartbeat & Watchdog System

### 13.1 The Watchdog

The watchdog runs in a **separate thread** from the async event loop. If the event loop freezes (LLM hangs, deadlock, etc.), the watchdog detects it and takes action.

```python
class Watchdog:
    """
    Monitors the health of the agent itself.
    Runs in its own thread, separate from the async event loop.
    """

    def __init__(self, loop_manager: LoopManager, config: WatchdogConfig):
        self.loop_manager = loop_manager
        self.config = config
        self.heartbeats: dict[str, datetime] = {}
        self.thread = threading.Thread(target=self._run, daemon=True, name="watchdog")

    def start(self):
        self.thread.start()

    def _run(self):
        """Watchdog main loop (runs in its own thread)."""
        while True:
            time.sleep(5)  # Check every 5 seconds

            now = datetime.utcnow()

            # 1. Check API connectivity
            if not self._check_api_alive():
                self.api_down_since = self.api_down_since or now
                down_seconds = (now - self.api_down_since).seconds
                logger.warning(f"[watchdog] API unreachable for {down_seconds}s")

                if down_seconds > self.config.api_down_safe_mode_seconds:
                    self._emergency_safe_mode("API unreachable")
            else:
                self.api_down_since = None

            # 2. Check LLM connectivity
            if not self._check_llm_alive():
                self.llm_down_since = self.llm_down_since or now
                down_seconds = (now - self.llm_down_since).seconds
                logger.warning(f"[watchdog] LLM unreachable for {down_seconds}s")

                if down_seconds > self.config.llm_down_safe_mode_seconds:
                    # LLM down — agent can still do code-only actions
                    # but disable all LLM-dependent loops
                    self._disable_llm_dependent_loops()
            else:
                if self.llm_down_since:
                    self._enable_llm_dependent_loops()
                self.llm_down_since = None

            # 3. Check loop heartbeats (each loop pings the watchdog every tick)
            for loop_name, last_beat in self.heartbeats.items():
                age = (now - last_beat).seconds
                expected_interval = self.loop_manager.get_interval(loop_name)
                max_silence = max(expected_interval * 3, 30)  # 3x expected interval or 30s

                if age > max_silence:
                    logger.critical(f"[watchdog] Loop '{loop_name}' appears frozen "
                                   f"(last heartbeat {age}s ago)")
                    self._restart_loop(loop_name)

            # 4. Check memory usage
            process = psutil.Process()
            mem_mb = process.memory_info().rss / 1024 / 1024
            if mem_mb > self.config.max_memory_mb:
                logger.warning(f"[watchdog] High memory: {mem_mb:.0f}MB")
                self._trigger_memory_cleanup()

    def _check_api_alive(self) -> bool:
        """Synchronous ping to the MCP API (runs in watchdog thread)."""
        try:
            resp = requests.get(f"{self.config.api_url}/api/v1/ping",
                              headers={"Authorization": f"Bearer {self.config.token}"},
                              timeout=5)
            return resp.status_code == 200
        except Exception:
            return False

    def _restart_loop(self, loop_name: str):
        """Force-restart a frozen loop by cancelling and recreating its task."""
        logger.warning(f"[watchdog] Restarting loop: {loop_name}")
        # Schedule the restart on the event loop (cross-thread)
        asyncio.run_coroutine_threadsafe(
            self.loop_manager.restart_loop(loop_name),
            self.event_loop
        )
```

### 13.2 Heartbeat Protocol

Every loop pings the watchdog on each tick:

```python
# Inside each loop's tick function:
async def tick(self):
    self.watchdog.heartbeat("recovery")  # signal alive
    # ... do work ...
```

### 13.3 Degraded Mode (LLM Unavailable)

When the LLM is down, the agent doesn't stop — it falls back to code-only behavior:

| Loop | With LLM | Without LLM (degraded) |
|---|---|---|
| Observe | Same | Same (no LLM needed) |
| Recovery | LLM picks from action menu | Code picks all actions for the severity level |
| Moderation (chat) | LLM classifies ambiguous messages | Regex-only filtering, all ambiguous messages get WARN |
| Moderation (grief) | LLM classifies medium-suspicion | Auto-escalate anything above threshold |
| Admin (welcome) | LLM composes personalized welcome | Static welcome message from config |
| Verify | Same | Same (no LLM needed) |
| Memory | Same | Same (no LLM needed) |

---

## 14. Failure Modes & Self-Healing

### 14.1 Failure Catalog

| Failure | Detection | Auto-Recovery | Fallback |
|---|---|---|---|
| **MCP API unreachable** | Ping fails | Exponential backoff retry (1s, 2s, 4s, 8s, 16s, 30s) | After 60s: enter safe mode, disable all action loops |
| **MCP API returns 429 (rate limited)** | HTTP 429 + `Retry-After` header | Wait for `Retry-After` seconds, then resume | Reduce action frequency by 50% |
| **MCP API returns 401 (token invalid)** | HTTP 401 | Cannot auto-recover (token is config) | Log CRITICAL, stop all actions, alert admin |
| **MCP API returns 500 (server error)** | HTTP 500 | Retry 2x with backoff | Log error, skip this action, continue loop |
| **LLM API unreachable** | HTTP timeout / connection error | Exponential backoff retry | Switch to degraded mode (code-only decisions) |
| **LLM API returns garbage** | JSON parse error or unexpected schema | Retry 1x with clearer prompt | Log error, use code-only fallback for this decision |
| **LLM tool call violates policy** | Policy engine BLOCK | Log the violation, do NOT execute | Inform LLM on next invocation that its action was blocked |
| **SSE stream disconnected** | Connection closed / error | Auto-reconnect with backoff (1s, 2s, 4s...) | Fall back to polling-only mode |
| **Observe loop crash** | Watchdog no heartbeat | Watchdog restarts the loop | Other loops work from stale snapshot (logged) |
| **Recovery loop crash** | Watchdog no heartbeat | Watchdog restarts the loop | TPS issues go unmanaged (dangerous — enter safe mode after 5 crashes) |
| **Moderation loop crash** | Watchdog no heartbeat | Watchdog restarts the loop | Chat goes unmoderated (logged) |
| **State file write failure** | Exception on JSON flush | Retry 2x, then log to file fallback | All state is still in-memory, just not yet persisted to disk |
| **Agent process crash** | OS-level (systemd/supervisor) | Process supervisor restarts agent | Agent boots fresh, re-reads warm state from JSON files on disk |
| **Agent's own action caused TPS drop** | Recovery loop detects TPS drop + recent agent actions in audit | Cancel all agent-scheduled tasks, enter safe mode | Agent stops itself from making things worse |

### 14.2 The Anti-Feedback-Loop Protection

This is **critical**. The agent could cause a problem, detect the problem, try to fix it, make it worse, detect the worse problem, and spiral. Protection:

```python
class FeedbackLoopDetector:
    """
    Detects when the agent's own actions are causing problems.
    If detected, the agent stops all actions and enters safe mode.
    """

    def __init__(self):
        self.action_history: deque[tuple[datetime, str]] = deque(maxlen=100)
        self.problem_history: deque[tuple[datetime, str]] = deque(maxlen=100)

    def record_action(self, action_type: str):
        self.action_history.append((datetime.utcnow(), action_type))

    def record_problem(self, problem_type: str):
        self.problem_history.append((datetime.utcnow(), problem_type))

    def is_feedback_loop(self) -> bool:
        """
        Heuristic: if we've had >3 problems in the last 60 seconds,
        AND we've taken >5 actions in the same period,
        AND the problems started AFTER the actions,
        then we're probably causing our own problems.
        """
        now = datetime.utcnow()
        recent_actions = [(t, a) for t, a in self.action_history if (now - t).seconds < 60]
        recent_problems = [(t, p) for t, p in self.problem_history if (now - t).seconds < 60]

        if len(recent_problems) < 3 or len(recent_actions) < 5:
            return False

        # Check temporal correlation: did actions precede problems?
        first_action = min(t for t, _ in recent_actions)
        first_problem = min(t for t, _ in recent_problems)

        if first_action < first_problem:
            # Actions came before problems — suspicious
            logger.critical("[anti-feedback] Possible feedback loop detected: "
                          f"{len(recent_actions)} actions, {len(recent_problems)} problems in 60s")
            return True

        return False
```

### 14.3 Response Parsing & Error Handling

Every HTTP response from the plugin goes through `ResponseParser` before any loop
processes it. This is the single point where network/API errors become typed results.

```python
from dataclasses import dataclass
from enum import Enum
from typing import TypeVar, Generic

T = TypeVar("T")

class ApiErrorKind(Enum):
    """Classifies API errors into categories that drive retry/abort decisions."""
    OK = "ok"
    TRANSIENT = "transient"        # 500, 502, 503, 504, timeout — safe to retry
    RATE_LIMITED = "rate_limited"   # 429 — wait and retry
    AUTH_FAILURE = "auth_failure"   # 401, 403 — cannot auto-recover
    NOT_FOUND = "not_found"        # 404 — capability/resource doesn't exist
    BAD_REQUEST = "bad_request"    # 400 — our request is malformed, do NOT retry
    MALFORMED = "malformed"        # 200 but body isn't valid JSON or wrong shape
    NETWORK = "network"            # Connection refused, DNS failure, timeout

@dataclass
class ApiResult(Generic[T]):
    """Wraps every API call result. Loops check .ok before using .data."""
    ok: bool
    data: T | None = None
    error_kind: ApiErrorKind = ApiErrorKind.OK
    error_message: str = ""
    status_code: int = 0
    retry_after: float | None = None   # seconds, from 429 Retry-After header

class ResponseParser:
    """
    Parses raw httpx responses into typed ApiResult[T].
    Single responsibility: HTTP response → typed result or typed error.
    """

    @staticmethod
    def parse(response: httpx.Response, model: type[T]) -> ApiResult[T]:
        """
        Parse an HTTP response into a typed ApiResult.

        Decision tree:
          - 2xx → try parse JSON into model → OK or MALFORMED
          - 429 → RATE_LIMITED (extract Retry-After)
          - 401/403 → AUTH_FAILURE
          - 400 → BAD_REQUEST (log the request, never retry)
          - 404 → NOT_FOUND
          - 500/502/503/504 → TRANSIENT (safe to retry)
        """
        code = response.status_code

        # ── Success range ──
        if 200 <= code < 300:
            try:
                raw = response.json()
            except (json.JSONDecodeError, ValueError) as e:
                return ApiResult(ok=False, error_kind=ApiErrorKind.MALFORMED,
                                 error_message=f"Invalid JSON: {e}", status_code=code)
            try:
                data = _deserialize(raw, model)
                return ApiResult(ok=True, data=data, status_code=code)
            except (TypeError, KeyError, ValueError) as e:
                return ApiResult(ok=False, error_kind=ApiErrorKind.MALFORMED,
                                 error_message=f"Schema mismatch for {model.__name__}: {e}",
                                 status_code=code)

        # ── Rate limited ──
        if code == 429:
            retry_after = _parse_retry_after(response.headers.get("Retry-After"))
            return ApiResult(ok=False, error_kind=ApiErrorKind.RATE_LIMITED,
                             error_message="Rate limited", status_code=429,
                             retry_after=retry_after or 5.0)

        # ── Auth ──
        if code in (401, 403):
            return ApiResult(ok=False, error_kind=ApiErrorKind.AUTH_FAILURE,
                             error_message=f"Auth error: {code}", status_code=code)

        # ── Bad request ──
        if code == 400:
            body = response.text[:500]  # capture error detail, truncated
            return ApiResult(ok=False, error_kind=ApiErrorKind.BAD_REQUEST,
                             error_message=f"Bad request: {body}", status_code=400)

        # ── Not found ──
        if code == 404:
            return ApiResult(ok=False, error_kind=ApiErrorKind.NOT_FOUND,
                             error_message="Resource not found", status_code=404)

        # ── Server errors (transient) ──
        if code >= 500:
            return ApiResult(ok=False, error_kind=ApiErrorKind.TRANSIENT,
                             error_message=f"Server error: {code}", status_code=code)

        # ── Unexpected ──
        return ApiResult(ok=False, error_kind=ApiErrorKind.TRANSIENT,
                         error_message=f"Unexpected status: {code}", status_code=code)

    @staticmethod
    def from_network_error(error: Exception) -> ApiResult:
        """Wrap connection/timeout errors."""
        return ApiResult(ok=False, error_kind=ApiErrorKind.NETWORK,
                         error_message=str(error))
```

**Retry decision matrix** (used by `McpClient` internally):

| `ApiErrorKind` | Retry? | Max Retries | Backoff | Loop Behavior |
| --- | --- | --- | --- | --- |
| `TRANSIENT` | ✅ Yes | 2 | Exponential (1s, 2s) | Log warning, continue |
| `RATE_LIMITED` | ✅ Yes | 1 | Wait `retry_after` seconds | Reduce action frequency |
| `NETWORK` | ✅ Yes | 3 | Exponential (1s, 2s, 4s) | After all retries fail → watchdog alerts |
| `AUTH_FAILURE` | ❌ No | 0 | — | Log CRITICAL, stop all actions, alert admin |
| `BAD_REQUEST` | ❌ No | 0 | — | Log error with full request, skip this action |
| `NOT_FOUND` | ❌ No | 0 | — | Log warning, remove capability from tool registry |
| `MALFORMED` | ❌ No | 0 | — | Log warning with raw body, skip. If 3+ in 60s → alert |

### 14.4 SSE Reconnection & State Resync

When the SSE stream disconnects (network blip, server restart, etc.), events that occur
during the gap are **lost forever** — the plugin does not queue them. The agent must
treat the reconnect gap as a blind spot and explicitly re-sync.

```python
class SseListener:
    """SSE stream manager with reconnection and state resync."""

    async def _on_disconnect(self, error: Exception | None):
        """
        Called when the SSE stream drops. Strategy:
        1. Record the disconnect timestamp
        2. Reconnect with exponential backoff
        3. After reconnect: perform FULL STATE RESYNC
        4. Resume normal event processing
        """
        disconnect_time = datetime.utcnow()
        logger.warning(f"[sse] Disconnected: {error}. Starting reconnect...")

        # ── Reconnect loop ──
        delay = self.config.reconnect_delay_seconds  # starts at 5s
        max_delay = self.config.max_reconnect_delay_seconds  # caps at 60s

        while not self._shutdown_requested:
            try:
                await asyncio.sleep(delay)
                await self.connect()
                # Re-subscribe to events (subscription may have been lost)
                await self.mcp.subscribe_events(self.config.event_types)
                logger.info(f"[sse] Reconnected after {delay}s")
                break
            except Exception as e:
                logger.warning(f"[sse] Reconnect failed ({delay}s): {e}")
                delay = min(delay * 2, max_delay)

        if self._shutdown_requested:
            return

        # ── Full state resync ──
        # We missed events during the gap. Instead of guessing what happened,
        # we rebuild the full server snapshot from scratch.
        reconnect_time = datetime.utcnow()
        gap_seconds = (reconnect_time - disconnect_time).total_seconds()
        logger.info(f"[sse] Resyncing state after {gap_seconds:.0f}s blind spot")

        # Re-fetch everything the observe loop normally builds incrementally
        try:
            fresh_snapshot = await self.observer.build_full_snapshot()
            self.snapshot_store.replace(fresh_snapshot)

            # Reconcile player state: detect joins/leaves during gap
            await self._reconcile_players(fresh_snapshot)

            logger.info(f"[sse] State resync complete. "
                        f"Gap: {gap_seconds:.0f}s, "
                        f"Players now: {fresh_snapshot.online_players}")
        except Exception as e:
            logger.error(f"[sse] State resync failed: {e}. "
                         "Operating with potentially stale state.")

    async def _reconcile_players(self, fresh_snapshot: ServerSnapshot):
        """
        Compare current player list with what we had before disconnect.
        Generate synthetic join/leave events for any changes so the
        moderation and admin loops stay in sync.
        """
        old_players = set(self.last_known_players.keys())
        new_players = set(fresh_snapshot.players.keys())

        for uuid in new_players - old_players:
            # Player joined during gap — generate synthetic join event
            player = fresh_snapshot.players[uuid]
            self.event_bus.publish(ServerEvent(
                type="PlayerJoinEvent",
                data={"player": {"uuid": uuid, "name": player.name},
                      "synthetic": True, "reason": "sse_resync"},
                timestamp=datetime.utcnow().isoformat()
            ))

        for uuid in old_players - new_players:
            # Player left during gap — generate synthetic leave event
            self.event_bus.publish(ServerEvent(
                type="PlayerQuitEvent",
                data={"player": self.last_known_players[uuid].name,
                      "uuid": uuid,
                      "synthetic": True, "reason": "sse_resync"},
                timestamp=datetime.utcnow().isoformat()
            ))

        self.last_known_players = dict(fresh_snapshot.players)
```

**Key design decision:** Synthetic events include `"synthetic": True` so that loops can
distinguish real-time events from resync artifacts. The moderation loop should NOT escalate
on synthetic events (e.g., don't welcome a player who joined 30 seconds ago during the gap).

---

## 15. LLM Tool Definitions (Dynamic)

> **Important:** The tools available to the LLM are NOT hardcoded in the agent. They
> come from two sources, composed dynamically per LLM invocation:
>
> 1. **Skill-specific tools** — Each skill (§20) defines its own small set of tools
>    (e.g., `classify_chat`, `choose_recovery_actions`). These are reasoning tools
>    that shape the LLM's structured output.
>
> 2. **Action tools** — These are the agent's moderation/admin tools. They are a
>    fixed set because they represent the agent's **decision space**, not the plugin's
>    API surface. The action executor (§21.3) translates these into actual REST calls.
>
> The agent discovers the plugin's available capabilities from `GET /api/v1/catalog`
> at startup (see §21: MCP Tool Discovery). The tool registry determines what the
> action executor CAN do, but the LLM is given a curated subset of action tools
> relevant to the current skill invocation.

### 15.1 Agent Action Tools

These are the tools the agent uses to take moderation and administrative actions.
They are included alongside the skill-specific tools when the skill needs to
take action (e.g., the moderation loop might include `warn_player` + `kick_player`
alongside `classify_chat`).

```python
AGENT_ACTION_TOOLS = [
    {
        "name": "no_action",
        "description": "Explicitly decide to take no action. Use when the situation doesn't require intervention.",
        "parameters": {
            "type": "object",
            "properties": {
                "reason": {"type": "string", "description": "Why no action is needed"}
            },
            "required": ["reason"]
        }
    },
    {
        "name": "send_message",
        "description": "Send a private message to a player.",
        "parameters": {
            "type": "object",
            "properties": {
                "player": {"type": "string", "description": "Player name"},
                "message": {"type": "string", "description": "Message to send (no color codes)"}
            },
            "required": ["player", "message"]
        }
    },
    {
        "name": "broadcast",
        "description": "Send a message visible to all players on the server.",
        "parameters": {
            "type": "object",
            "properties": {
                "message": {"type": "string", "description": "Broadcast message"},
                "prefix": {"type": "string", "description": "Prefix like [Server] or [Admin]", "default": "[Server]"}
            },
            "required": ["message"]
        }
    },
    {
        "name": "warn_player",
        "description": "Issue an official warning to a player. Recorded in their history.",
        "parameters": {
            "type": "object",
            "properties": {
                "player": {"type": "string"},
                "reason": {"type": "string"},
                "message": {"type": "string", "description": "Warning message sent to the player"}
            },
            "required": ["player", "reason", "message"]
        }
    },
    {
        "name": "mute_player",
        "description": "Prevent a player from chatting for a duration. Requires prior warning(s).",
        "parameters": {
            "type": "object",
            "properties": {
                "player": {"type": "string"},
                "duration_minutes": {"type": "integer", "default": 5},
                "reason": {"type": "string"}
            },
            "required": ["player", "reason"]
        }
    },
    {
        "name": "kick_player",
        "description": "Remove a player from the server. Requires 2+ prior warnings.",
        "parameters": {
            "type": "object",
            "properties": {
                "player": {"type": "string"},
                "reason": {"type": "string"}
            },
            "required": ["player", "reason"]
        }
    },
    {
        "name": "tempban_player",
        "description": "Temporarily ban a player. Max 24 hours. Requires 3+ prior warnings.",
        "parameters": {
            "type": "object",
            "properties": {
                "player": {"type": "string"},
                "duration_hours": {"type": "integer", "minimum": 1, "maximum": 24},
                "reason": {"type": "string"}
            },
            "required": ["player", "duration_hours", "reason"]
        }
    },
    {
        "name": "execute_command",
        "description": "Execute a Minecraft server command. Subject to command blacklist.",
        "parameters": {
            "type": "object",
            "properties": {
                "command": {"type": "string", "description": "Command without leading slash"}
            },
            "required": ["command"]
        }
    },
    {
        "name": "create_snapshot",
        "description": "Create a rollback snapshot of a world region before making changes.",
        "parameters": {
            "type": "object",
            "properties": {
                "world": {"type": "string"},
                "min_x": {"type": "integer"}, "min_y": {"type": "integer"}, "min_z": {"type": "integer"},
                "max_x": {"type": "integer"}, "max_y": {"type": "integer"}, "max_z": {"type": "integer"},
                "description": {"type": "string"}
            },
            "required": ["world", "min_x", "min_y", "min_z", "max_x", "max_y", "max_z"]
        }
    },
    {
        "name": "rollback_snapshot",
        "description": "Restore a world region from a previous snapshot.",
        "parameters": {
            "type": "object",
            "properties": {
                "snapshot_id": {"type": "string"}
            },
            "required": ["snapshot_id"]
        }
    },
    {
        "name": "schedule_task",
        "description": "Schedule a command to run after a delay or on a repeating interval.",
        "parameters": {
            "type": "object",
            "properties": {
                "command": {"type": "string"},
                "delay_seconds": {"type": "integer", "default": 0},
                "repeat_seconds": {"type": "integer", "default": 0, "description": "0 = one-shot"},
                "description": {"type": "string"}
            },
            "required": ["command"]
        }
    },
    {
        "name": "cancel_task",
        "description": "Cancel a previously scheduled task.",
        "parameters": {
            "type": "object",
            "properties": {
                "task_id": {"type": "integer"}
            },
            "required": ["task_id"]
        }
    },
    {
        "name": "invoke_adapter",
        "description": "Call a third-party plugin adapter (Vault, WorldGuard, LuckPerms, etc.).",
        "parameters": {
            "type": "object",
            "properties": {
                "adapter": {"type": "string", "description": "Adapter name (vault, worldguard, luckperms, etc.)"},
                "action": {"type": "string", "description": "Action to invoke"},
                "params": {"type": "object", "description": "Action-specific parameters"}
            },
            "required": ["adapter", "action"]
        }
    },
    {
        "name": "refer_to_human",
        "description": "Escalate a situation to human admins. Use when the AI cannot safely resolve the issue.",
        "parameters": {
            "type": "object",
            "properties": {
                "situation": {"type": "string", "description": "Description of the situation"},
                "urgency": {"type": "string", "enum": ["low", "medium", "high", "critical"]},
                "recommended_action": {"type": "string", "description": "What you would do if authorized"}
            },
            "required": ["situation", "urgency"]
        }
    }
]
```

### 15.2 Tool Composition Per Invocation

When the agent invokes a skill, it composes the tool list from:

```python
def compose_tools_for_skill(skill: SkillDefinition, needs_actions: bool) -> list[dict]:
    """
    Build the tool list for a single LLM invocation.

    - Always include the skill's own tools (classify_chat, diagnose, etc.)
    - Include action tools ONLY when the skill might need to take action.
      For example: chat_moderation needs action tools (warn, mute, kick),
      but tps_recovery only needs choose_recovery_actions.
    """
    tools = list(skill.tools)  # skill-specific tools

    if needs_actions:
        # Add a curated subset of action tools relevant to this context.
        # NOT all tools — only the ones this skill might reasonably use.
        tools.extend(AGENT_ACTION_TOOLS)

    return tools
```

> **Note:** The old `query_server`, `query_player`, `query_player_history`, and
> `set_safe_mode` tools have been removed from the LLM tool set. Server queries are
> performed by the observe loop (code-driven), and safe mode is managed by the recovery
> state machine (code-driven). The LLM's job is to *decide*, not to *observe*.

---

## 16. Configuration

### 16.1 `agent_config.yml`

```yaml
# AI Server Admin configuration

# ── Connection to mcp-ai-tooling ──
mcp:
  base_url: "http://127.0.0.1:8190"
  token: "CHANGE_ME_YOUR_AGENT_TOKEN"
  timeout_seconds: 10
  retry_attempts: 3
  retry_backoff_base: 2.0          # exponential backoff: 2^attempt seconds

# ── LLM Configuration ──
llm:
  provider: "anthropic"             # anthropic | openai | local
  model: "claude-sonnet-4-20250514"
  api_key: "CHANGE_ME"
  max_tokens: 1024
  temperature: 0.3                  # low temp for consistent decisions
  timeout_seconds: 30
  fallback_provider: null           # optional secondary LLM

# ── Agent Identity ──
agent:
  name: "ServerAdmin"               # display name in chat
  server_name: "My Minecraft Server"

# ── Loop Intervals ──
loops:
  observe_interval_seconds: 5
  recovery_interval_seconds: 10
  admin_interval_seconds: 30
  memory_flush_interval_seconds: 60
  watchdog_interval_seconds: 5

# ── SSE Event Subscriptions ──
sse:
  event_types:
    - "PlayerJoinEvent"
    - "PlayerQuitEvent"
    - "PlayerChatEvent"
    - "BlockBreakEvent"
    - "BlockPlaceEvent"
    - "EntityDeathEvent"
    - "EntitySpawnEvent"
    - "WeatherChangeEvent"
  reconnect_delay_seconds: 5
  max_reconnect_delay_seconds: 60

# ── Memory ──
memory:
  state_dir: "./data"                   # directory for JSON state files
  flush_interval_seconds: 60            # how often to write state to disk
  hot_event_window_seconds: 60
  hot_event_max_count: 500
  hot_chat_window_seconds: 300
  hot_chat_max_count: 200
  max_warnings_in_memory: 10000         # prune oldest beyond this
  max_actions_in_memory: 50000          # prune oldest beyond this
  max_recovery_events_in_memory: 5000   # prune oldest beyond this

# ── Server expectations (for crash recovery) ──
expected:
  plugins: ["mcp-ai-tooling"]       # plugins that should always be loaded
  worlds: ["world", "world_nether", "world_the_end"]
  min_tps: 18.0

# ── Watchdog ──
watchdog:
  api_down_safe_mode_seconds: 60
  llm_down_safe_mode_seconds: 120
  max_memory_mb: 512
  loop_timeout_multiplier: 3        # heartbeat timeout = interval * this

# ── Notifications (optional) ──
notifications:
  discord_webhook_url: null          # set to enable Discord alerts
  alert_on:
    - "human_referral"
    - "safe_mode_activated"
    - "tps_critical"
    - "agent_crash"
```

---

## 17. Module Breakdown & File Structure

```
ai-server-admin/
├── docs/
│   ├── HLD.md                          # Existing plugin design
│   └── AI-SERVER-ADMIN.md              # This document
│
├── mcp-ai-tooling/                     # Existing Bukkit plugin
│   └── (unchanged)
│
├── agent/                              # NEW — AI Server Admin
│   ├── pyproject.toml                  # Python project config (dependencies, scripts)
│   ├── README.md
│   │
│   ├── config/
│   │   ├── agent_config.yml            # Agent configuration
│   │   └── rules.yml                   # Hard policy rules
│   │
│   ├── src/
│   │   ├── __init__.py
│   │   ├── main.py                     # Entry point, wires everything, runs loops
│   │   │
│   │   ├── client/                     # MCP REST client
│   │   │   ├── __init__.py
│   │   │   ├── mcp_client.py           # Typed HTTP client for all endpoints
│   │   │   ├── sse_listener.py         # SSE stream consumer
│   │   │   └── models.py              # Response data classes
│   │   │
│   │   ├── observe/                    # Observation subsystem
│   │   │   ├── __init__.py
│   │   │   ├── observer.py            # Polls + merges SSE into ServerSnapshot
│   │   │   ├── metrics.py             # Derived metric computation (TPS trend, rates)
│   │   │   └── models.py             # ServerSnapshot, PlayerState, WorldState
│   │   │
│   │   ├── reason/                     # LLM reasoning engine
│   │   │   ├── __init__.py
│   │   │   ├── llm_engine.py          # LLM API wrapper + tool-call dispatch
│   │   │   ├── context_builder.py     # Builds LLM context from snapshot + events
│   │   │   └── skill_registry.py      # Loads & indexes skill library
│   │   │
│   │   ├── skills/                     # Skill prompt library (small, focused prompts)
│   │   │   ├── __init__.py
│   │   │   ├── base.py                # SkillDefinition dataclass + SkillRegistry
│   │   │   ├── tps_recovery.py        # Skill: diagnose and choose TPS recovery actions
│   │   │   ├── chat_moderation.py     # Skill: classify chat toxicity
│   │   │   ├── grief_assessment.py    # Skill: evaluate grief suspicion
│   │   │   ├── player_interaction.py  # Skill: friendly mode + sanction mode messaging
│   │   │   ├── server_diagnostics.py  # Skill: interpret server health anomalies
│   │   │   ├── welcome_messages.py    # Skill: compose contextual welcome messages
│   │   │   └── situation_summary.py   # Skill: summarize complex multi-event situations
│   │   │
│   │   ├── act/                        # Action execution
│   │   │   ├── __init__.py
│   │   │   ├── action_executor.py     # Maps tool calls → MCP REST calls
│   │   │   ├── action_governor.py     # Rate limits, cooldowns, caps
│   │   │   └── action_validator.py    # Schema + sanity validation
│   │   │
│   │   ├── verify/                     # Verification & self-correction
│   │   │   ├── __init__.py
│   │   │   ├── verifier.py            # Post-action state verification
│   │   │   └── corrections.py        # Self-correction planning
│   │   │
│   │   ├── loops/                      # All autonomous loops
│   │   │   ├── __init__.py
│   │   │   ├── loop_manager.py        # Lifecycle manager for all loops
│   │   │   ├── observe_loop.py        # Observation loop (5s)
│   │   │   ├── recovery_loop.py       # TPS + crash recovery (10s)
│   │   │   ├── moderation_loop.py     # Chat + grief moderation (event-driven)
│   │   │   ├── admin_loop.py          # Welcome, AFK, maintenance (30s)
│   │   │   ├── verify_loop.py         # Post-action verification (event-driven)
│   │   │   └── memory_loop.py         # Persistence flush (60s)
│   │   │
│   │   ├── policy/                     # Hard guardrails
│   │   │   ├── __init__.py
│   │   │   ├── policy_engine.py       # rules.yml enforcement
│   │   │   └── escalation.py         # Escalation ladder logic
│   │   │
│   │   ├── memory/                     # State management
│   │   │   ├── __init__.py
│   │   │   ├── hot_memory.py          # In-memory event buffer
│   │   │   ├── state_store.py         # In-memory state with JSON disk serialization
│   │   │   ├── trust_score.py         # Player trust calculation
│   │   │   └── models.py             # PlayerRecord, WarningRecord, etc.
│   │   │
│   │   ├── detect/                     # Detection subsystems
│   │   │   ├── __init__.py
│   │   │   ├── grief_detector.py      # Behavioral grief scoring
│   │   │   ├── chat_filter.py         # Regex + pattern chat filter
│   │   │   ├── tps_analyzer.py        # TPS state machine
│   │   │   └── feedback_loop_detector.py  # Anti-feedback-loop
│   │   │
│   │   ├── watchdog/                   # Health monitoring
│   │   │   ├── __init__.py
│   │   │   └── watchdog.py            # Separate-thread health monitor
│   │   │
│   │   ├── events/                     # Event bus
│   │   │   ├── __init__.py
│   │   │   ├── event_bus.py           # Priority async event routing
│   │   │   └── models.py             # ServerEvent, Priority enum
│   │   │
│   │   └── util/                       # Utilities
│   │       ├── __init__.py
│   │       ├── config_loader.py       # YAML config + validation
│   │       └── logging_setup.py       # Structured logging
│   │
│   ├── tests/
│   │   ├── __init__.py
│   │   ├── conftest.py                # Shared fixtures (mock MCP client, etc.)
│   │   ├── test_mcp_client.py
│   │   ├── test_observer.py
│   │   ├── test_tps_analyzer.py
│   │   ├── test_grief_detector.py
│   │   ├── test_chat_filter.py
│   │   ├── test_policy_engine.py
│   │   ├── test_escalation.py
│   │   ├── test_action_governor.py
│   │   ├── test_verifier.py
│   │   ├── test_feedback_loop.py
│   │   ├── test_trust_score.py
│   │   └── test_integration.py
│   │
│   └── data/                           # Runtime data (gitignored)
│       ├── players.json               # Player profiles (created at runtime)
│       ├── warnings.json              # Warning history (created at runtime)
│       ├── actions.json               # Agent action log (created at runtime)
│       └── recovery.json              # Recovery event log (created at runtime)
```

---

## 18. Data Flow Diagrams

### 18.1 Complete Flow: Chat Message → Moderation → Verification

```
Player types "you suck noob" in chat
     │
     ▼
[Minecraft Server] ─── Bukkit fires AsyncPlayerChatEvent
     │
     ▼
[mcp-ai-tooling] ─── BukkitEventRelay captures event ─── pushes to SSE
     │
     ▼
[Agent: SSE Listener] ─── receives SSE event
     │
     ▼
[Agent: Event Bus] ─── classifies as P1/MODERATION ─── routes to moderation queue
     │
     ▼
[Agent: Moderation Loop] picks up event
     │
     ├─── Stage 1: Regex filter
     │    "suck" matches mild toxicity pattern → FLAGGED (but not definitive)
     │
     ├─── Stage 2: Context check
     │    Player "griefer123" has 1 prior warning → needs LLM assessment
     │
     ├─── Stage 3: LLM classify
     │    Input: message + context + player history
     │    Output: classify_chat(severity="WARN", reason="mild toxicity", confidence=0.85)
     │
     ├─── Stage 3.5: Confidence check
     │    0.85 ≥ 0.7 threshold → accept classification
     │
     └─── Stage 4: Escalation ladder
          Player has 1 prior warning + this WARN = 2 total
          Rung 2 → send private warning
               │
               ▼
          [Agent: Action Executor]
               │
               ├─── Policy check: ALLOW (not protected player, not rate-limited)
               ├─── Governor check: ALLOW (under warn_player limit)
               │
               └─── Execute: POST /api/v1/commands/execute
                    {"command": "msg griefer123 §c[Warning] Please keep chat respectful..."}
                         │
                         ▼
                    [mcp-ai-tooling] ─── dispatches on main thread ─── Bukkit executes /msg
                         │
                         ▼
                    [Agent: Verify Loop] (queued)
                         │
                         ├─── Wait 0.5s
                         ├─── No direct state to verify for /msg (command output = success)
                         ├─── API returned success=true
                         └─── Verification: PASS
                              │
                              ▼
                         [Agent: Memory]
                         └─── Record warning in state store (in-memory, flushed to disk periodically)
                              player=griefer123, severity=WARN,
                              source=chat_moderation, reason="mild toxicity"
```

### 18.2 Complete Flow: TPS Drop → Recovery → Undo

```
Server TPS drops from 20.0 to 13.5 (loaded mob farm)
     │
     ▼
[Agent: Observe Loop] ─── GET /api/v1/health → tps_approx: 13.5
     │
     ▼
[Agent: Metrics Computer]
     ├─── TPS trend: DECLINING (slope: -1.2 over last 60s)
     └─── Updates snapshot.tps_trend = DECLINING
     │
     ▼
[Agent: Recovery Loop] ─── tick()
     │
     ├─── _classify_tps(13.5) → STRESSED
     ├─── Previous state was HEALTHY
     ├─── State transition: HEALTHY → STRESSED
     │
     └─── _on_stressed(snapshot)
          │
          ├─── Available actions: [clear_items, reduce_mob_cap, reduce_view_dist, warn_players, ...]
          │
          ├─── [LLM] choose_recovery_actions(
          │         context="TPS 13.5, declining, 15 players online, entity count 3200",
          │         available=[...])
          │    Returns: actions=["clear_ground_items", "warn_players"],
          │             reasoning="Entity count high, clear items first, warn players"
          │
          ├─── Execute: POST /commands/execute {"command": "kill @e[type=item]"}
          │    Record undo: (none needed, items are transient)
          │
          ├─── Execute: POST /commands/execute {"command": "say §e[Server] Experiencing lag..."}
          │
          ├─── [Verify Loop] confirms commands succeeded
          │
          └─── Register recovery state: {entered: now, actions: [...]}
     │
     ▼
[10 seconds later — next recovery tick]
     │
     ├─── TPS now 14.8, trend: RECOVERING
     ├─── State still STRESSED but improving
     ├─── _check_recovery_progress(): "TPS recovering, holding actions"
     │
     ▼
[10 seconds later — next recovery tick]
     │
     ├─── TPS now 18.5
     ├─── State transition: STRESSED → HEALTHY
     │
     └─── _on_recovery_complete()
          │
          ├─── Undo any temporary measures (none in this case)
          ├─── Execute: POST /commands/execute {"command": "say §a[Server] Performance recovered!"}
          └─── Clear recovery state
```

---

## 19. Agent Startup Sequence

The agent must perform a strict ordered bootstrap before entering its main loop. Every step
depends on the prior step succeeding. Failure at any step halts startup and logs a CRITICAL error.

```python
async def startup(config: AgentConfig) -> Agent:
    """
    Ordered bootstrap sequence. Each step depends on the prior step.
    On failure at any step: log CRITICAL, do NOT start loops, exit.
    """

    # ── Step 1: Load configuration ──
    # Parse agent_config.yml + rules.yml. Validate all required fields.
    # Fail fast on missing API keys, invalid YAML, unknown fields.
    config = load_and_validate_config("config/agent_config.yml")
    rules = load_and_validate_rules("config/rules.yml")

    # ── Step 2: Load persisted state from disk ──
    # Read JSON state files (players.json, warnings.json, etc.)
    # If files are corrupt → rename to .corrupt, start fresh, log warning.
    # If files don't exist → first run, start with empty state.
    state_store = StateStore(config.memory.state_dir)
    state_store.load_from_disk()

    # ── Step 3: Connect to MCP API ──
    # Verify the plugin is reachable: GET /api/v1/ping
    # Retry with exponential backoff up to 30s. If still unreachable → abort.
    mcp = McpClient(config.mcp.base_url, config.mcp.token)
    await mcp.ping()  # raises on failure

    # ── Step 4: Discover server capabilities from catalog ──
    # GET /api/v1/catalog → fetch all registered Capability objects.
    # The agent builds its available tool set from what the plugin reports,
    # NOT from a hardcoded list. If the plugin adds new commands or adapters,
    # the agent learns them at startup.
    catalog = await mcp.catalog()
    tool_registry = ToolRegistry.from_catalog(catalog)

    # ── Step 5: Fetch initial server state ──
    # GET /api/v1/health → TPS, player count
    # GET /api/v1/server/status → version, world count
    # GET /api/v1/server/players → current player list
    # GET /api/v1/world → world list with entity counts, loaded chunks, time
    # Build the first ServerSnapshot (server_time_ticks comes from world data).
    initial_snapshot = await build_initial_snapshot(mcp)

    # ── Step 6: Open SSE stream + subscribe to events ──
    # Connect to GET /api/v1/events (SSE endpoint, Authorization: Bearer)
    # POST event subscription with configured event types.
    # The SSE stream must be open BEFORE loops start, so no events are missed.
    sse = SseListener(mcp)
    await sse.connect()
    subscription = await mcp.subscribe_events(config.sse.event_types)
    # Store subscription ID so we can unsubscribe on shutdown.
    agent_state.sse_subscription_id = subscription["subscriptionId"]

    # ── Step 7: Verify LLM connectivity (non-fatal) ──
    # Send a minimal test prompt to the LLM API.
    # If it fails → log WARNING, start in degraded mode (code-only decisions).
    # The agent can still function without the LLM.
    llm = LlmEngine(config.llm)
    llm_available = await llm.test_connectivity()
    if not llm_available:
        logger.warning("[startup] LLM unreachable — starting in DEGRADED mode")

    # ── Step 8: Initialize skill library ──
    # Load all skill definitions. Each skill is a small focused prompt
    # that the agent selects as a tool when it needs that type of reasoning.
    skill_registry = SkillRegistry.load_all()

    # ── Step 9: Wire components and start loops ──
    # Create all loop instances, event bus, watchdog.
    # Register signal handlers for SIGTERM/SIGINT → graceful shutdown.
    agent = Agent(mcp, state_store, tool_registry, skill_registry, llm, config, rules)
    agent.start_watchdog()
    await agent.start_all_loops()

    logger.info("[startup] Agent fully operational. "
                f"Tools: {tool_registry.count}, Skills: {skill_registry.count}, "
                f"LLM: {'ONLINE' if llm_available else 'DEGRADED'}")
    return agent
```

---

## 20. Skill Library Architecture

### 20.1 Design Philosophy: Small Prompts, Not Monolithic Ones

Instead of one large system prompt, the agent uses a **library of small, focused skill
prompts** that are selected contextually as tools. This provides:

- **Smaller context window** — only the relevant skill prompt is loaded per LLM call
- **Longer effective memory** — less prompt overhead = more room for situation context
- **Specialized accuracy** — each skill is optimized for its specific task
- **Maintainability** — edit one skill without affecting others
- **Extensibility** — add new skills without changing existing ones

### 20.2 Skill Definition

```python
@dataclass(frozen=True)
class SkillDefinition:
    """A single focused skill the agent can invoke."""
    id: str                           # e.g., "chat_moderation"
    name: str                         # Human-readable name
    description: str                  # When to use this skill (for skill selection)
    system_prompt: str                # The focused system prompt for this skill
    tools: list[dict]                 # Tool/function schemas available to this skill
    max_tokens: int = 512             # Token budget for this skill's response
    temperature: float = 0.2          # Lower = more consistent

class SkillRegistry:
    """Indexes all available skills. The agent selects the right skill per situation."""

    def __init__(self):
        self.skills: dict[str, SkillDefinition] = {}

    def register(self, skill: SkillDefinition):
        self.skills[skill.id] = skill

    def get(self, skill_id: str) -> SkillDefinition:
        return self.skills[skill_id]

    def select_for_event(self, event: ServerEvent) -> SkillDefinition | None:
        """Rule-based skill selection. Returns the best skill for this event type."""
        match event.type:
            case "PlayerChatEvent":
                return self.skills["chat_moderation"]
            case "BlockBreakEvent" | "BlockPlaceEvent":
                return self.skills["grief_assessment"]
            case "PlayerJoinEvent":
                return self.skills["welcome_messages"]
            case _:
                return self.skills.get("situation_summary")

    @property
    def count(self) -> int:
        return len(self.skills)

    @classmethod
    def load_all(cls) -> "SkillRegistry":
        """Load all skill definitions from the skills/ package."""
        registry = cls()
        from . import skills
        for skill in skills.ALL_SKILLS:
            registry.register(skill)
        return registry
```

### 20.3 Core Skills

#### Skill: `chat_moderation`

```python
CHAT_MODERATION = SkillDefinition(
    id="chat_moderation",
    name="Chat Moderation",
    description="Classify whether a chat message is toxic, spam, or appropriate.",
    system_prompt="""You are a Minecraft server chat moderator.

Your ONLY job: classify the chat message as SAFE, NOTE, WARN, MUTE, or KICK.

Rules:
- SAFE: Normal chat, jokes, questions, friendly banter.
- NOTE: Mildly questionable but not actionable. Log for context.
- WARN: Rude, mildly toxic, or disrespectful. Player gets a private warning.
- MUTE: Repeated toxicity, spam, or harassment. Player is muted for 5 minutes.
- KICK: Severe toxicity, slurs, threats, or doxxing. Player is removed.

Context you will receive:
- The message in question
- The last 3 messages from this player (if any)
- Player's warning history summary

IMPORTANT:
- When in doubt, classify as NOTE or WARN. Never escalate on uncertainty.
- If confidence < 0.7, default to one severity level LOWER than your instinct.
- Sarcasm and Minecraft-specific slang ("noob", "ez") are usually SAFE in gaming context.
""",
    tools=[{
        "name": "classify_chat",
        "description": "Return your classification for this chat message.",
        "parameters": {
            "type": "object",
            "properties": {
                "severity": {"type": "string", "enum": ["SAFE", "NOTE", "WARN", "MUTE", "KICK"]},
                "reason": {"type": "string", "description": "Brief explanation"},
                "confidence": {"type": "number", "minimum": 0.0, "maximum": 1.0}
            },
            "required": ["severity", "reason", "confidence"]
        }
    }],
    max_tokens=256,
    temperature=0.1
)
```

#### Skill: `grief_assessment`

```python
GRIEF_ASSESSMENT = SkillDefinition(
    id="grief_assessment",
    name="Grief Assessment",
    description="Evaluate whether a player's block activity pattern indicates griefing.",
    system_prompt="""You are a Minecraft grief detection specialist.

You will receive a summary of a player's recent block activity (break/place rates, materials,
locations, patterns). Your job: classify as NORMAL, SUSPICIOUS, or GRIEF.

Rules:
- NORMAL: Mining, building, farming — typical gameplay.
- SUSPICIOUS: Unusual patterns but could be legitimate (clearing land, large builds).
- GRIEF: Destructive patterns near other players' builds, lava/TNT placement, rapid
  destruction of valuable blocks near spawn, systematic flattening.

Consider:
- Player trust score (0.0–1.0). High-trust players get benefit of doubt.
- Location context. Near spawn = more suspicious. In wilderness = more likely legitimate.
- Material context. Breaking diamond blocks ≠ breaking dirt.
""",
    tools=[{
        "name": "classify_grief",
        "description": "Return your grief assessment.",
        "parameters": {
            "type": "object",
            "properties": {
                "classification": {"type": "string", "enum": ["NORMAL", "SUSPICIOUS", "GRIEF"]},
                "reason": {"type": "string"},
                "confidence": {"type": "number", "minimum": 0.0, "maximum": 1.0},
                "recommended_action": {"type": "string", "enum": ["NONE", "MONITOR", "WARN", "ROLLBACK_AND_WARN"]}
            },
            "required": ["classification", "reason", "confidence"]
        }
    }],
    max_tokens=256,
    temperature=0.1
)
```

#### Skill: `player_interaction`

This skill replaces the old `personality.yml`. It has two modes:

```python
PLAYER_INTERACTION = SkillDefinition(
    id="player_interaction",
    name="Player Interaction",
    description="Compose messages to players. Two modes: friendly (welcomes, help, "
                "announcements) and sanction (warnings, explanations for kicks/mutes).",
    system_prompt="""You are a Minecraft server administrator communicating with players.

You have TWO modes:

FRIENDLY MODE (for welcomes, help, announcements):
- Warm, brief, uses Minecraft culture naturally
- Use color codes: §a for green (positive), §e for yellow (info), §b for aqua (fun)
- Keep messages under 80 characters when possible
- Reference server-specific context (player count, time of day) when given

SANCTION MODE (for warnings, mute/kick explanations):
- Professional, clear, firm but not hostile
- Use §c for red (warning), §6 for gold (caution)
- Always state: what the player did, why it's a problem, what happens next
- Never be sarcastic, insulting, or condescending
- If this is their first warning, be gentler. If repeated, be firmer.

You will be told which mode to use and given context about the situation.
""",
    tools=[{
        "name": "compose_message",
        "description": "Compose a message to send to a player or broadcast.",
        "parameters": {
            "type": "object",
            "properties": {
                "message": {"type": "string", "description": "The formatted message to send"},
                "mode": {"type": "string", "enum": ["friendly", "sanction"]},
                "target": {"type": "string", "description": "Player name or 'broadcast'"}
            },
            "required": ["message", "mode", "target"]
        }
    }],
    max_tokens=256,
    temperature=0.4  # slightly higher for creative friendly messages
)
```

#### Skill: `tps_recovery`

```python
TPS_RECOVERY = SkillDefinition(
    id="tps_recovery",
    name="TPS Recovery Advisor",
    description="Choose which recovery actions to take when TPS is in STRESSED state.",
    system_prompt="""You are a Minecraft server performance specialist.

The server TPS has dropped to a concerning level (STRESSED state, 10-15 TPS).
You will be given:
- Current TPS and trend (declining/stable/recovering)
- Entity count per world
- Online player count
- Available recovery actions (you MUST choose from this list only)

Choose the MINIMUM actions needed to stabilize. Prefer least-disruptive first:
1. Clear ground items (least disruptive)
2. Reduce random tick speed (mild)
3. Warn players (informational)
4. Reduce mob spawn rate (moderate)
5. Reduce view distance (moderate)
6. Disable heavy redstone chunks (if available)

Do NOT choose all actions unless TPS is dropping rapidly. If TPS is already
recovering (positive trend), choose fewer actions or none.
""",
    tools=[{
        "name": "choose_recovery_actions",
        "description": "Choose which recovery actions to execute.",
        "parameters": {
            "type": "object",
            "properties": {
                "actions": {"type": "array", "items": {"type": "string"}},
                "reasoning": {"type": "string"}
            },
            "required": ["actions", "reasoning"]
        }
    }],
    max_tokens=256,
    temperature=0.1
)
```

#### Skill: `server_diagnostics`

```python
SERVER_DIAGNOSTICS = SkillDefinition(
    id="server_diagnostics",
    name="Server Diagnostics",
    description="Interpret complex server health anomalies that don't fit simple thresholds.",
    system_prompt="""You are a Minecraft server diagnostics specialist.

You will be given a server health summary with metrics that appear anomalous.
Your job: diagnose the likely cause and recommend an action.

Common patterns:
- High entity count + low TPS = mob farm or spawner issue → clear entities
- High loaded chunks + normal entities = player exploration or chunk leak → investigate
- Mass disconnect + normal TPS = network issue, not server issue → monitor
- TPS drops only during specific times = scheduled task or world border issue

Output your diagnosis and a recommended action from the available set.
""",
    tools=[{
        "name": "diagnose",
        "description": "Provide diagnosis and recommendation.",
        "parameters": {
            "type": "object",
            "properties": {
                "diagnosis": {"type": "string"},
                "likely_cause": {"type": "string"},
                "recommended_action": {"type": "string"},
                "urgency": {"type": "string", "enum": ["low", "medium", "high", "critical"]}
            },
            "required": ["diagnosis", "likely_cause", "recommended_action", "urgency"]
        }
    }],
    max_tokens=512,
    temperature=0.2
)
```

#### Skill: `welcome_messages`

```python
WELCOME_MESSAGES = SkillDefinition(
    id="welcome_messages",
    name="Welcome Messages",
    description="Compose a welcome message for a joining player.",
    system_prompt="""You are a friendly Minecraft server greeter.

Compose a SHORT welcome message (under 100 characters).
You will be told if the player is new or returning, and given context
(player count, time of day, server name).

For NEW players: warm welcome, mention /help or rules.
For RETURNING players: welcome back, brief and casual.

Use §a (green) for the prefix. Keep it natural — not corporate.
""",
    tools=[{
        "name": "compose_welcome",
        "description": "Compose the welcome message.",
        "parameters": {
            "type": "object",
            "properties": {
                "message": {"type": "string"},
                "is_new_player": {"type": "boolean"}
            },
            "required": ["message"]
        }
    }],
    max_tokens=128,
    temperature=0.5
)
```

#### Skill: `situation_summary`

```python
SITUATION_SUMMARY = SkillDefinition(
    id="situation_summary",
    name="Situation Summary",
    description="Summarize a complex multi-event situation for logging or human review.",
    system_prompt="""You are a server admin summarizer.

Given a set of recent events and agent actions, produce a concise 2-3 sentence
summary of what happened, what the agent did, and the current status.
This summary is for the human admin reviewing logs. Be factual, not dramatic.
""",
    tools=[{
        "name": "summarize",
        "description": "Return a concise summary.",
        "parameters": {
            "type": "object",
            "properties": {
                "summary": {"type": "string", "description": "2-3 sentence factual summary"},
                "severity": {"type": "string", "enum": ["info", "warning", "critical"]}
            },
            "required": ["summary", "severity"]
        }
    }],
    max_tokens=256,
    temperature=0.2
)
```

### 20.4 How Skills Are Invoked

```python
class LlmEngine:
    """Invokes skills via the LLM. Each invocation uses only one skill's prompt."""

    async def invoke_skill(self, skill_id: str, context: str) -> dict:
        """
        Call the LLM with a specific skill's prompt + tools.
        Returns the tool call result parsed as a dict.
        """
        skill = self.skill_registry.get(skill_id)

        messages = [
            {"role": "system", "content": skill.system_prompt},
            {"role": "user", "content": context}
        ]

        response = await self.client.messages.create(
            model=self.config.model,
            max_tokens=skill.max_tokens,
            temperature=skill.temperature,
            messages=messages,
            tools=skill.tools,
            tool_choice={"type": "auto"}
        )

        # Extract tool call from response
        for block in response.content:
            if block.type == "tool_use":
                return {"tool": block.name, "args": block.input}

        # No tool call — unexpected
        logger.warning(f"[llm] Skill '{skill_id}' returned no tool call")
        return {"tool": "no_action", "args": {"reason": "LLM did not call a tool"}}
```

---

## 21. MCP Tool Discovery

### 21.1 The Agent Discovers, Not Hardcodes

The plugin's `GET /api/v1/catalog` endpoint returns all registered `Capability` objects.
Each capability includes:

```python
@dataclass
class DiscoveredCapability:
    """A capability discovered from the plugin's catalog at startup."""
    id: str                   # e.g., "command.kick", "query.worlds", "action.set_blocks"
    name: str                 # Human-readable name
    description: str          # What this capability does
    type: str                 # COMMAND, QUERY, ACTION, EVENT, SERVICE
    source_plugin: str        # Which plugin registered it
    parameters: list[dict]    # Parameter schemas (name, type, required, description)
    result_schema: str        # Expected result type
    required_permission: str  # Permission needed
    tags: set[str]           # Searchable tags
    read_only: bool          # True = safe to call without side effects
    requires_main_thread: bool
    confidence: str          # HIGH, MEDIUM, LOW
```

### 21.2 ToolRegistry — Dynamic Tool Set

```python
class ToolRegistry:
    """
    Dynamically builds the agent's available tool set from the plugin catalog.
    The agent only knows about tools the plugin exposes. If the plugin adds
    a new command or adapter, the agent discovers it at startup (or on
    catalog.updated SSE event).
    """

    def __init__(self):
        self.capabilities: dict[str, DiscoveredCapability] = {}
        self.by_type: dict[str, list[DiscoveredCapability]] = defaultdict(list)

    @classmethod
    def from_catalog(cls, catalog_response: dict) -> "ToolRegistry":
        registry = cls()
        for cap_data in catalog_response.get("capabilities", []):
            cap = DiscoveredCapability(**cap_data)
            registry.capabilities[cap.id] = cap
            registry.by_type[cap.type].append(cap)
        return registry

    def get_commands(self) -> list[DiscoveredCapability]:
        """All command-type capabilities the agent can execute."""
        return self.by_type.get("COMMAND", [])

    def get_queries(self) -> list[DiscoveredCapability]:
        """All query-type capabilities (read-only, safe)."""
        return self.by_type.get("QUERY", [])

    def get_actions(self) -> list[DiscoveredCapability]:
        """All mutation-type capabilities (have side effects)."""
        return self.by_type.get("ACTION", [])

    def get_adapters(self) -> list[DiscoveredCapability]:
        """All adapter-type capabilities (third-party plugin bridges)."""
        return [c for c in self.capabilities.values() if "adapter" in c.tags]

    def can_execute(self, cap_id: str) -> bool:
        """Check if this capability exists in the discovered set."""
        return cap_id in self.capabilities

    def refresh(self, catalog_response: dict) -> None:
        """Re-sync from catalog (called on catalog.updated SSE event)."""
        self.__init__()
        for cap_data in catalog_response.get("capabilities", []):
            cap = DiscoveredCapability(**cap_data)
            self.capabilities[cap.id] = cap
            self.by_type[cap.type].append(cap)

    @property
    def count(self) -> int:
        return len(self.capabilities)
```

### 21.3 Action Executor Uses Discovered Tools

```python
class ActionExecutor:
    """
    Maps agent decisions to MCP REST calls.
    All moderation actions (kick, mute, ban, warn) are executed as commands
    via POST /api/v1/commands/execute because the plugin doesn't have
    dedicated endpoints for these — they go through the Bukkit command system.
    """

    # Command templates for moderation actions.
    # These map agent tool calls to actual Minecraft commands.
    COMMAND_TEMPLATES = {
        "kick_player":    "kick {player} {reason}",
        "warn_player":    "msg {player} §c[Warning] {message}",
        "mute_player":    "mute {player} {duration_minutes}m {reason}",
        "tempban_player": "tempban {player} {duration_hours}h {reason}",
        "broadcast":      "say {prefix} {message}",
        "send_message":   "msg {player} {message}",
    }

    async def execute(self, action: AgentAction) -> ActionResult:
        """Execute an action through the MCP REST API."""

        # Check if this is a moderation action (uses command templates)
        if action.action_type in self.COMMAND_TEMPLATES:
            template = self.COMMAND_TEMPLATES[action.action_type]
            command = template.format(**action.params)
            return await self.mcp.execute_command(command)

        # Check if this maps to a discovered capability
        if self.tool_registry.can_execute(action.capability_id):
            cap = self.tool_registry.capabilities[action.capability_id]
            match cap.type:
                case "COMMAND":
                    return await self.mcp.execute_command(action.params["command"])
                case "QUERY":
                    return await self._execute_query(cap, action.params)
                case "ACTION":
                    return await self._execute_mutation(cap, action.params)
                case _:
                    return ActionResult(success=False, error=f"Unsupported type: {cap.type}")

        return ActionResult(success=False, error=f"Unknown action: {action.action_type}")
```

---

## 22. Thread Safety & Concurrency Model

### 22.1 Core Principle: Never Block the Game Thread

The Minecraft server runs on a single main thread. Any blocking operation on that thread
causes the entire server to freeze (TPS drops to 0). The AI agent runs in a **separate
process** entirely, communicating only via HTTP. However, we must also ensure the agent
itself is responsive and never deadlocked.

### 22.2 Concurrency Architecture

```
┌──────────────────────────────────────────────────────────┐
│                   AI Agent Process                        │
│                                                           │
│  Thread 1: asyncio event loop (main)                      │
│  ├── All 6 loops (observe, recovery, moderation, etc.)    │
│  ├── HTTP client calls (httpx async)                      │
│  ├── SSE stream processing                                │
│  ├── LLM API calls (async)                                │
│  └── Event bus routing                                    │
│                                                           │
│  Thread 2: Watchdog (daemon thread)                       │
│  ├── Heartbeat monitoring                                 │
│  ├── API liveness checks (synchronous requests)           │
│  └── Force-restart frozen loops (cross-thread signal)     │
│                                                           │
│  Shared State (needs protection):                         │
│  ├── StateStore (players, warnings, actions, recovery)    │
│  ├── HotMemory (recent_events, recent_chat)               │
│  ├── ActionGovernor counters                              │
│  └── GriefDetector scores                                 │
└──────────────────────────────────────────────────────────┘
```

### 22.3 Lock Strategy

```python
import asyncio
import threading

class ThreadSafeStateStore(StateStore):
    """
    StateStore with locking for cross-thread safety.

    Within the asyncio event loop (Thread 1): all loops are cooperative coroutines.
    They NEVER run concurrently — asyncio is single-threaded. So reads/writes from
    within the event loop do NOT need locks.

    The Watchdog (Thread 2) reads state for health checks. This IS concurrent.
    We use a threading.Lock for the watchdog's reads and the flush_to_disk operation.

    Rule: asyncio locks for async code, threading locks for cross-thread access.
    """

    def __init__(self, data_dir: str = "./data"):
        super().__init__(data_dir)
        self._disk_lock = threading.Lock()     # protects JSON file I/O
        self._async_flush_lock = asyncio.Lock()  # prevents concurrent async flushes

    async def async_flush_to_disk(self) -> None:
        """
        Called by the memory loop (runs in Thread 1).
        Uses asyncio.Lock to prevent overlapping flushes.
        Uses threading.Lock around actual file I/O.
        Runs file I/O in executor to avoid blocking the event loop.
        """
        async with self._async_flush_lock:
            loop = asyncio.get_running_loop()
            await loop.run_in_executor(None, self._thread_safe_flush)

    def _thread_safe_flush(self) -> None:
        """Actual flush, protected by threading lock for watchdog safety."""
        with self._disk_lock:
            self.flush_to_disk()

    def watchdog_get_stats(self) -> dict:
        """Called by watchdog (Thread 2). Minimal read, lock-protected."""
        with self._disk_lock:
            return {
                "player_count": len(self.players),
                "warning_count": len(self.warnings),
                "action_count": len(self.actions),
            }
```

### 22.4 Tolerance-First Rules

1. **Catch, log, continue.** Every loop wraps its tick in a try/except. A crash in one
   tick must not kill the loop. Log the error, sleep, retry.

2. **Timeouts on all I/O.** Every HTTP call (MCP API, LLM API) has a configurable timeout
   (default 10s for MCP, 30s for LLM). No call is allowed to hang indefinitely.

3. **Graceful degradation over crash.** If the LLM is down, fall back to code-only. If the
   API is slow, reduce poll frequency. If state flush fails, keep running from memory.

4. **Idempotent actions.** Actions should be safe to retry. If we kick a player who's already
   offline, that's a no-op, not an error.

5. **No shared mutable state between threads without locks.** The asyncio loop is single-threaded
   so internal state is safe. Only the watchdog thread needs lock protection.

---

## 23. Safe Shutdown Procedures

### 23.1 Agent Shutdown Sequence

Triggered by SIGTERM, SIGINT, or the watchdog detecting an unrecoverable state.

```python
async def graceful_shutdown(agent: Agent, reason: str) -> None:
    """
    Ordered shutdown. Justification for each step:
    """

    logger.info(f"[shutdown] Initiating graceful shutdown: {reason}")

    # ── Step 1: Stop accepting new work ──
    # Set a flag that prevents loops from starting new LLM calls or actions.
    # Justification: prevents new side effects while we're winding down.
    agent.shutting_down = True

    # ── Step 2: Cancel pending LLM calls ──
    # Any in-flight LLM requests are cancelled with a short grace period (5s).
    # Justification: LLM calls can take 10-30s. We don't want to wait that long.
    await agent.llm.cancel_pending(timeout=5.0)

    # ── Step 3: Stop all loops ──
    # Signal each loop to finish its current tick and exit.
    # Wait up to 10s for loops to complete their current work.
    # Justification: lets in-progress verifications complete so we don't leave
    # actions in an unverified state.
    await agent.loop_manager.stop_all(timeout=10.0)

    # ── Step 4: Cancel agent-created scheduled tasks on the server ──
    # Any tasks we scheduled via /api/v1/tasks/schedule should be cancelled.
    # Justification: if the agent is going away, its scheduled tasks should not
    # continue executing without oversight.
    for task_id in agent.active_task_ids:
        try:
            await agent.mcp.cancel_task(task_id)
        except Exception as e:
            logger.warning(f"[shutdown] Failed to cancel task {task_id}: {e}")

    # ── Step 5: Unsubscribe from SSE events ──
    # Clean up the subscription so the plugin doesn't hold resources.
    # Justification: prevents resource leaks in the plugin's SSE session manager.
    try:
        await agent.mcp.unsubscribe_events(agent.sse_subscription_id)
    except Exception:
        pass  # server might already be down

    # ── Step 6: Close SSE stream ──
    await agent.sse_listener.close()

    # ── Step 7: Flush all state to disk ──
    # This is the critical step. Write all in-memory state to JSON files.
    # Justification: without this, up to 60s of state is lost.
    try:
        agent.state_store.flush_to_disk()
        logger.info("[shutdown] State flushed to disk successfully")
    except Exception as e:
        logger.error(f"[shutdown] CRITICAL: State flush failed: {e}")
        # Last resort: dump state to a crash file
        agent.state_store.emergency_dump("data/crash_state.json")

    # ── Step 8: Close HTTP client ──
    await agent.mcp.close()

    # ── Step 9: Stop watchdog thread ──
    agent.watchdog.stop()

    logger.info("[shutdown] Agent shutdown complete")


# Register signal handlers
import signal

def setup_signal_handlers(agent: Agent, loop: asyncio.AbstractEventLoop):
    for sig in (signal.SIGTERM, signal.SIGINT):
        loop.add_signal_handler(sig,
            lambda s=sig: asyncio.create_task(
                graceful_shutdown(agent, f"Received {signal.Signals(s).name}")))
```

### 23.2 Server Shutdown Awareness

If the **Minecraft server** is shutting down (not just the agent), the SSE stream will
disconnect and `/api/v1/ping` will fail. The agent detects this:

```python
# In the watchdog:
if not self._check_api_alive():
    # API is down. Is it a restart or a crash?
    # Wait 60s before entering safe mode.
    # If the server comes back, re-bootstrap (re-discover catalog, re-subscribe SSE).
    # If it doesn't, shut down the agent gracefully.
    if down_seconds > self.config.api_down_safe_mode_seconds:
        if down_seconds > 300:  # 5 minutes
            logger.critical("[watchdog] Server unreachable for 5 minutes. Shutting down agent.")
            asyncio.run_coroutine_threadsafe(
                graceful_shutdown(self.agent, "Server unreachable for 5 minutes"),
                self.event_loop)
```

---

## 24. Response Model Definitions

These dataclasses represent the actual JSON shapes returned by the plugin's REST endpoints.

```python
from dataclasses import dataclass, field
from typing import Optional

# ── GET /api/v1/ping ──
@dataclass
class PingResponse:
    pong: bool
    ts: int                             # Server wall-clock millis

# ── GET /api/v1/health ──
@dataclass
class HealthResponse:
    status: str                         # "ok"
    online_players: int
    max_players: int
    tps_approx: float                   # Single TPS value (1-min avg)

# ── GET /api/v1/server/status ──
@dataclass
class ServerStatusResponse:
    version: str                        # e.g., "git-Paper-123 (MC: 1.21)"
    bukkit_version: str
    online_mode: bool
    online_players: int
    max_players: int
    worlds: int                         # world count
    plugins_loaded: int
    uptime_ms: int                      # NOTE: currently wall-clock, not true uptime (see §25)

# ── GET /api/v1/server/players ──
@dataclass
class PlayerInfo:
    name: str
    uuid: str
    world: str
    health: float
    game_mode: str                      # SURVIVAL, CREATIVE, etc.
    op: bool

@dataclass
class PlayerListResponse:
    players: list[PlayerInfo]
    count: int

# ── GET /api/v1/server/plugins ──
@dataclass
class PluginInfo:
    name: str
    version: str
    enabled: bool
    authors: list[str]

@dataclass
class PluginListResponse:
    plugins: list[PluginInfo]
    count: int

# ── GET /api/v1/world ──
@dataclass
class WorldInfo:
    name: str
    uuid: str
    environment: str                    # NORMAL, NETHER, THE_END
    difficulty: str
    time: int                           # World time ticks (source of truth for agent timing)
    hasStorm: bool
    isThundering: bool
    loadedChunks: int
    entityCount: int
    playerCount: int
    spawnLocation: dict                 # {world, x, y, z, yaw, pitch}

@dataclass
class WorldListResponse:
    worlds: list[WorldInfo]

# ── GET /api/v1/world/entities ──
@dataclass
class EntityInfo:
    uuid: str
    type: str                           # ZOMBIE, CREEPER, ITEM, etc.
    location: dict
    customName: Optional[str]

@dataclass
class EntityListResponse:
    entities: list[EntityInfo]
    total: int
    world: str

# ── POST /api/v1/commands/execute ──
@dataclass
class CommandResult:
    success: bool
    output: Optional[str] = None
    error: Optional[str] = None

# ── POST /api/v1/world/blocks/set ──
@dataclass
class MutationResult:
    success: bool
    message: Optional[str] = None
    error_code: Optional[str] = None

# ── GET /api/v1/catalog ──
@dataclass
class CapabilityParam:
    name: str
    type: str                           # string, integer, number, boolean, object, array
    description: str
    required: bool
    defaultValue: Optional[object] = None

@dataclass
class CapabilityInfo:
    id: str
    name: str
    description: str
    type: str                           # COMMAND, QUERY, ACTION, EVENT, SERVICE
    sourcePlugin: str
    parameters: list[CapabilityParam]
    requiredPermission: str
    tags: list[str]
    readOnly: bool
    requiresMainThread: bool
    confidence: str                     # HIGH, MEDIUM, LOW

@dataclass
class CatalogResponse:
    capabilities: list[CapabilityInfo]
    count: int
    catalogVersion: int
    generatedAt: str

# ── SSE Events (from GET /api/v1/events) ──
@dataclass
class SseEvent:
    type: str                           # Event type name
    data: dict                          # Event-specific payload
    timestamp: str                      # ISO-8601 from SSE stream

# SSE event payloads (data field):
# PlayerJoinEvent:  {player: {uuid, name}, joinMessage}
# PlayerQuitEvent:  {player, uuid}
# PlayerChatEvent:  {player: {uuid, name}, message, format}
# BlockBreakEvent:  {player, block: {material, x, y, z, world}}
# BlockPlaceEvent:  {player, block: {material, x, y, z, world}}
# EntityDeathEvent: {entityType, entityName, world, killedBy?}
# EntitySpawnEvent: {entityType, uuid, world, x, y, z}
# WeatherChangeEvent: {world, toWeatherState}

# ── GET /api/v1/tasks ──
@dataclass
class TaskInfo:
    id: str
    command: str
    delay_ticks: int
    period_ticks: int
    status: str

# ── GET /api/v1/rollback/snapshots ──
@dataclass
class SnapshotInfo:
    id: str
    world: str
    region: dict
    created_at: str
    block_count: int

# ── GET /api/v1/audit ──
@dataclass
class AuditEntry:
    agent_id: str
    action: str
    params: dict
    result: str
    timestamp: str
    duration_ms: int
```

---

## 25. Implementation Phases (Revised)

Phase ordering has been revised so that foundational systems (state, concurrency) are built
early, and no later phase is blocked by a missing dependency.

| Phase | What | Effort | Dependencies | Key Interfaces |
| --- | --- | --- | --- | --- |
| **Phase 1: Foundation + State** | `mcp_client.py`, `sse_listener.py`, `models.py` (§24 response types), `state_store.py`, `hot_memory.py`. Full typed client + in-memory state with JSON persistence. | 3 days | None | `McpClient` (interface), `StateStore` (interface), all response dataclasses |
| **Phase 2: Observe + Metrics** | `observer.py`, `metrics.py`, `ServerSnapshot`, `event_bus.py`. Agent connects, polls, subscribes SSE, builds snapshots. Uses `server_time_ticks` from world data. | 2 days | Phase 1 | `Observer.build_snapshot() -> ServerSnapshot`, `EventBus.publish(event)` |
| **Phase 3: Core Loops + Watchdog** | `loop_manager.py`, `watchdog.py`, `observe_loop.py`. Startup sequence (§19). Signal handlers. Graceful shutdown (§23). | 2 days | Phase 2 | `LoopManager.start_all()`, `LoopManager.stop_all()`, `Watchdog.start()` |
| **Phase 4: Policy + Governor** | `policy_engine.py`, `action_governor.py`, `action_validator.py`, `rules.yml`. Hard guardrails before anything can execute. | 1 day | Phase 1 | `PolicyEngine.check(action) -> ALLOW/BLOCK`, `ActionGovernor.may_execute(action) -> bool` |
| **Phase 5: Tool Discovery** | `tool_registry.py`, `catalog` integration. Agent discovers capabilities from plugin at startup and on `catalog.updated` events. | 1 day | Phase 2 | `ToolRegistry.from_catalog(response)`, `ToolRegistry.can_execute(id) -> bool` |
| **Phase 6: Skill Library + LLM** | `llm_engine.py`, `skill_registry.py`, `context_builder.py`, all skills (§20). Agent can reason with focused prompts. | 3 days | Phase 3 | `LlmEngine.invoke_skill(id, context) -> dict`, `SkillRegistry.select_for_event(event) -> Skill` |
| **Phase 7: Actions + Verification** | `action_executor.py`, `verifier.py`, `corrections.py`, `verify_loop.py`. Command templates (§21.3). Full execute → verify → correct pipeline. | 2 days | Phase 4, 5, 6 | `ActionExecutor.execute(action) -> ActionResult`, `Verifier.verify_action(action)` |
| **Phase 8: Recovery** | `tps_analyzer.py`, `recovery_loop.py`, `feedback_loop_detector.py`. TPS state machine, auto-recovery. | 2 days | Phase 7 | `TpsRecoveryLoop.tick(snapshot)`, `FeedbackLoopDetector.is_feedback_loop() -> bool` |
| **Phase 9: Moderation** | `chat_filter.py`, `grief_detector.py`, `moderation_loop.py`, `escalation.py`. Chat + grief pipeline using skills. | 3 days | Phase 7 | `EscalationEngine.escalate(player, source, reason)` |
| **Phase 10: Admin** | `admin_loop.py`: welcome messages, AFK detection, maintenance. | 1 day | Phase 9 | — |
| **Phase 11: Integration + Polish** | Config validation, thread safety audit (§22), structured logging, Discord notifications, comprehensive tests. | 2 days | All | — |

**Total estimated effort: ~22 days**

### 25.1 Key Interface Contracts

These interfaces MUST be defined in Phase 1 so that all later phases can code against them:

```python
from abc import ABC, abstractmethod

class IStateStore(ABC):
    """Contract for state persistence. Implemented by StateStore."""
    @abstractmethod
    def load_from_disk(self) -> None: ...
    @abstractmethod
    def flush_to_disk(self) -> None: ...
    @abstractmethod
    def get_player(self, uuid: str) -> PlayerRecord | None: ...
    @abstractmethod
    def add_warning(self, warning: WarningRecord) -> None: ...
    @abstractmethod
    def add_action(self, action: AgentActionRecord) -> None: ...
    @abstractmethod
    def get_warnings_for_player(self, uuid: str, days: int = 7) -> list[WarningRecord]: ...

class IMcpClient(ABC):
    """Contract for plugin communication. Implemented by McpClient."""
    @abstractmethod
    async def ping(self) -> PingResponse: ...
    @abstractmethod
    async def health(self) -> HealthResponse: ...
    @abstractmethod
    async def server_status(self) -> ServerStatusResponse: ...
    @abstractmethod
    async def server_players(self) -> PlayerListResponse: ...
    @abstractmethod
    async def list_worlds(self) -> WorldListResponse: ...
    @abstractmethod
    async def execute_command(self, command: str) -> CommandResult: ...
    @abstractmethod
    async def catalog(self) -> CatalogResponse: ...
    @abstractmethod
    async def subscribe_events(self, types: list[str]) -> dict: ...
    @abstractmethod
    async def open_sse_stream(self) -> AsyncIterator[SseEvent]: ...

class ILlmEngine(ABC):
    """Contract for LLM reasoning. Implemented by LlmEngine."""
    @abstractmethod
    async def invoke_skill(self, skill_id: str, context: str) -> dict: ...
    @abstractmethod
    async def test_connectivity(self) -> bool: ...

class IPolicyEngine(ABC):
    """Contract for policy checks. Implemented by PolicyEngine."""
    @abstractmethod
    def check(self, action: "AgentAction") -> "PolicyResult": ...

class IActionGovernor(ABC):
    """Contract for rate limiting. Implemented by ActionGovernor."""
    @abstractmethod
    async def may_execute(self, action: "AgentAction") -> tuple[bool, str]: ...
    @abstractmethod
    def record_action(self, action: "AgentAction") -> None: ...
```

---

## 27. Logging & Observability

### 27.1 Library Choice: `structlog`

The agent uses [`structlog`](https://www.structlog.org/) for structured, JSON-native logging.
Reasons:

- **Structured by default** — every log entry is a key-value dict, not a formatted string
- **Zero-config JSON output** — pipe to file or log aggregator with no extra tooling
- **Context binding** — attach `loop=`, `player=`, `action=` to a logger instance that
  carries them through all subsequent calls
- **Python stdlib compatible** — works with standard `logging` handlers for file rotation

### 27.2 Log Format

Every log entry is a single JSON line:

```json
{
  "timestamp": "2026-03-22T14:30:05.123Z",
  "level": "warning",
  "event": "action_blocked_by_policy",
  "loop": "moderation",
  "player": "griefer123",
  "action_type": "kick_player",
  "policy_rule": "min_warnings_before_kick",
  "detail": "Cannot kick: only 1 warning (need 2)"
}
```

Human-readable format for development (auto-detected when stdout is a TTY):

```
14:30:05.123 [WARN ] moderation | action_blocked_by_policy player=griefer123 action=kick_player rule=min_warnings_before_kick
```

### 27.3 Logger Configuration

```python
import structlog
import logging
from logging.handlers import RotatingFileHandler

def configure_logging(config: LoggingConfig):
    """Called once at startup (Step 1 of §19, after config load)."""

    # ── File handler with rotation ──
    file_handler = RotatingFileHandler(
        filename=config.log_file,       # default: "logs/agent.log"
        maxBytes=config.max_bytes,       # default: 10 MB
        backupCount=config.backup_count, # default: 5 (keeps agent.log.1 through .5)
        encoding="utf-8"
    )

    # ── Structlog pipeline ──
    structlog.configure(
        processors=[
            structlog.contextvars.merge_contextvars,
            structlog.processors.add_log_level,
            structlog.processors.TimeStamper(fmt="iso"),
            # Dev mode: colorized console output
            # Prod mode: JSON lines
            structlog.dev.ConsoleRenderer() if config.dev_mode
            else structlog.processors.JSONRenderer()
        ],
        wrapper_class=structlog.make_filtering_bound_logger(
            logging.getLevelName(config.root_level)  # default: "INFO"
        ),
        logger_factory=structlog.PrintLoggerFactory(),
    )

    # Route stdlib logging (from httpx, asyncio, etc.) through structlog
    logging.basicConfig(
        handlers=[file_handler],
        level=logging.WARNING,  # only WARNING+ from third-party libs
        format="%(message)s"
    )
```

### 27.4 Log Levels by Module

| Module | Default Level | What Gets Logged |
| --- | --- | --- |
| `agent.startup` | INFO | Startup steps, config loaded, component counts |
| `agent.shutdown` | INFO | Shutdown steps, state flush result |
| `agent.observe` | DEBUG | Every snapshot built (verbose — DEBUG only) |
| `agent.recovery` | INFO | State transitions, recovery actions chosen |
| `agent.moderation` | INFO | Every moderation decision (severity, confidence, action) |
| `agent.admin` | INFO | Welcome messages, AFK detections, maintenance |
| `agent.verify` | INFO | Verification results (PASS/FAIL), corrections applied |
| `agent.memory` | DEBUG | Flush events, prune counts (verbose — DEBUG only) |
| `agent.mcp_client` | WARNING | Only errors and retries (not every successful request) |
| `agent.sse` | INFO | Connect, disconnect, reconnect, resync events |
| `agent.llm` | INFO | Skill invoked, token usage, latency. NEVER log prompt content at INFO. |
| `agent.policy` | WARNING | Only BLOCK decisions (ALLOW is the happy path, no need to log) |
| `agent.governor` | WARNING | Only DEFER/BLOCK decisions |
| `agent.watchdog` | WARNING | Only anomalies (missed heartbeat, loop restart) |

**Security rule:** Prompt content (system prompt + user message sent to LLM) is logged
only at DEBUG level and **never** includes player messages verbatim in production. Chat
content is hashed for correlation (`msg_hash=a1b2c3`) without exposing the text.

### 27.5 Context Binding Pattern

```python
# Each loop binds its identity to the logger at creation
class ModerationLoop:
    def __init__(self):
        self.log = structlog.get_logger().bind(loop="moderation")

    async def _handle_chat(self, event: ServerEvent):
        player = event.data["player"]["name"]
        # Bind player context for all log calls in this handler
        log = self.log.bind(player=player, event_type="PlayerChatEvent")

        result = await self.llm.invoke_skill("chat_moderation", context)
        log.info("chat_classified",
                 severity=result["severity"],
                 confidence=result["confidence"])

        if result["severity"] in ("WARN", "MUTE", "KICK"):
            log.info("moderation_action",
                     action=result["severity"],
                     reason=result["reason"])
```

### 27.6 Discord Webhook (Optional)

For high-severity events, the agent can POST to a Discord webhook. This is opt-in
via config and only fires for events that need human attention:

```python
class DiscordNotifier:
    """Optional Discord webhook integration for admin alerts."""

    # Events that trigger Discord notifications:
    NOTIFY_EVENTS = {
        "agent_entered_safe_mode",
        "player_banned",
        "player_referred_to_human",
        "feedback_loop_detected",
        "api_unreachable_60s",
        "llm_unreachable_120s",
        "state_flush_failed",
        "agent_shutdown_unclean",
    }

    async def notify(self, event: str, detail: str, urgency: str = "medium"):
        if not self.config.discord_webhook_url:
            return
        if event not in self.NOTIFY_EVENTS:
            return

        color = {"low": 0x3498db, "medium": 0xf39c12,
                 "high": 0xe74c3c, "critical": 0x992d22}[urgency]

        payload = {
            "embeds": [{
                "title": f"🤖 Server Admin Alert: {event}",
                "description": detail,
                "color": color,
                "timestamp": datetime.utcnow().isoformat(),
                "footer": {"text": f"Agent: {self.config.agent_name}"}
            }]
        }
        try:
            await self.http.post(self.config.discord_webhook_url, json=payload)
        except Exception as e:
            # Never let notification failure affect agent operation
            structlog.get_logger().warning("discord_notify_failed", error=str(e))
```

Config addition for §16 `agent_config.yml`:

```yaml
# ── Logging ──
logging:
  log_file: "./logs/agent.log"
  root_level: "INFO"               # DEBUG, INFO, WARNING, ERROR
  max_bytes: 10485760              # 10 MB per log file
  backup_count: 5                  # Keep 5 rotated files
  dev_mode: false                  # true = colorized console, false = JSON lines

# ── Notifications (optional) ──
notifications:
  discord_webhook_url: null        # Set to Discord webhook URL to enable
```

---

## 28. Plugin Improvement Tasks

The following are improvements to `mcp-ai-tooling` that would enhance the AI agent's
capabilities. These are **not blockers** — the agent can function without them — but they
would improve accuracy and reduce workarounds.

| ID | Task | Current State | Proposed Improvement | Priority |
| --- | --- | --- | --- | --- |
| P-1 | **TPS in `/server/status`** | TPS only in `/health` (single value `tps_approx`). `WorldQueryExecutor` has `tps1m/tps5m/tps15m` but is capability-routed only. | Add `tps_1m`, `tps_5m`, `tps_15m` fields to `ServerController.serverStatus()` response. | HIGH |
| P-2 | **True server uptime** | `uptime_ms` in `/server/status` is `System.currentTimeMillis()` (wall-clock, not uptime). | Compute real uptime: store plugin `onEnable()` timestamp, return `System.currentTimeMillis() - startTime`. | MEDIUM |
| P-3 | **World full-time in world list** | World summary includes `time` (day time 0-24000) but not `fullTime` (total ticks since world creation). | Add `fullTime` field to `buildWorldSummary()` via `world.getFullTime()`. Useful for the agent to track relative server time. | MEDIUM |
| P-4 | **Player location in player list** | `ServerController.listPlayers()` does not include location. `WorldQueryExecutor.buildPlayerList()` does, but is capability-routed. | Add `location` field to `ServerController.listPlayers()`. Needed for proximity-based grief detection. | LOW |
| P-5 | **AsyncChatEvent (Paper native)** | `BukkitEventRelay` now uses `AsyncPlayerChatEvent` (deprecated in Paper). | Add Paper-native `AsyncChatEvent` handler with fallback to Bukkit event for non-Paper servers. | LOW |
| P-6 | **SSE event filtering** | SSE broadcasts all subscribed events to all clients. | Support per-subscription event type filtering so the agent only receives what it subscribed to. | LOW |
| P-7 | **Command output capture** | `CommandResult` doesn't include the server's text output from command execution. | Capture command feedback text and include in response for agent verification. | MEDIUM |

---

*End of AI Server Administrator Design Document — v1.1.0-DRAFT*
