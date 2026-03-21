# High-Level Design: `mcp-ai-tooling`

## Minecraft Server Plugin — Machine-Readable AI Tooling Interface

| Meta               | Value                                      |
|---------------------|--------------------------------------------|
| **Document Version** | 1.0.0-DRAFT                               |
| **Date**            | 2026-03-20                                  |
| **Status**          | Draft — Awaiting Review                     |
| **Target Platform** | Bukkit / Spigot / Paper 1.20.4 – 1.21.x    |
| **Java**            | 17+                                        |
| **Confidence**      | 97 % target — iterative refinement expected |

---

## Table of Contents

1. [Problem Statement](#1-problem-statement)
2. [Target Users & Personas](#2-target-users--personas)
3. [Use Cases](#3-use-cases)
4. [Functional Requirements](#4-functional-requirements)
5. [Non-Functional Requirements](#5-non-functional-requirements)
6. [Architecture Overview](#6-architecture-overview)
7. [Package & Module Structure](#7-package--module-structure)
8. [Class & Interface Design](#8-class--interface-design)
9. [Data Model](#9-data-model)
10. [Plugin Lifecycle](#10-plugin-lifecycle)
11. [API Design](#11-api-design)
12. [API Discovery Approach](#12-api-discovery-approach)
13. [Security & Sandbox](#13-security--sandbox)
14. [Persistence](#14-persistence)
15. [Error Handling & Recovery](#15-error-handling--recovery)
16. [Test Plan](#16-test-plan)
17. [Upgrade Strategy & Version Support](#17-upgrade-strategy--version-support)
18. [Daily Operational Concerns](#18-daily-operational-concerns)
19. [Documentation & Usage Examples](#19-documentation--usage-examples)
20. [Risks & Mitigation](#20-risks--mitigation)
21. [Acceptance Criteria ("Done")](#21-acceptance-criteria-done)
22. [Open Questions / Follow-Ups](#22-open-questions--follow-ups)
23. [Glossary](#23-glossary)

---

## 1. Problem Statement

Modern AI agents (LLM-based orchestrators, autonomous task planners, server-management copilots) need a **structured, machine-readable control surface** to interact with a Minecraft server. Today's options are limited to:

* Raw RCON — flat text, no schema, no discovery.
* Manual plugin scripting — bespoke per-server, no standard contract.
* Mod-specific APIs — fragmented, undocumented for AI consumption.

**`mcp-ai-tooling`** bridges this gap by:

1. **Discovering** every publicly-exposed API element at runtime — vanilla commands, plugin commands, registered services, annotated methods, and known third-party hooks.
2. **Normalizing** those elements into a **Capability Catalog** with typed schemas.
3. **Exposing** the catalog and an execution gateway over a **RESTful HTTP API** (the primary interface) with optional Server-Sent Events (SSE) for real-time push — the modern standard for machine-to-machine communication. An in-process Java API is also provided for local plugin integration.
4. **Gating** every action through a layered security model (permissions, rate limits, safe-mode, ACLs).

The result: an AI agent can ask *"what can I do on this server?"*, receive a typed answer, and then safely perform those actions — all without bespoke integration per mod or per server version.

---

## 2. Target Users & Personas

| Persona | Description | Primary Interaction |
|---|---|---|
| **AI Orchestrator** | An external LLM agent or autonomous system (e.g., Claude, GPT, custom agent loop) that connects over the network or in-process to discover capabilities and issue actions. | REST HTTP client (primary); reads capability catalog JSON; issues command & action payloads. SSE for real-time event streams. |
| **Server Administrator** | Runs the Minecraft server, installs `mcp-ai-tooling`, configures security policies, monitors agent activity. | `config.yml`, in-game `/mcptool` commands, admin dashboard, log review. |
| **Plugin Developer** | Authors third-party plugins and wants their APIs to be discoverable by the AI surface. | Annotates methods with `@McpExposed`, registers capabilities via the Java API, or relies on automatic command-map discovery. |
| **Modpack Curator** | Assembles a server with many mods and wants the AI tooling to "just work" across all of them without manual wiring. | Relies on reflection-based auto-discovery; may add adapter configs for specific mods. |

---

## 3. Use Cases

### UC-01 — Discover Server State
> The AI agent connects, requests the capability catalog, and receives a JSON document describing every available command, queryable object, event subscription, and action — with parameter types, permission requirements, and descriptions.

### UC-02 — Execute a Command
> The agent issues `{"action": "command.execute", "command": "/weather clear"}` and receives a structured result including success/failure, output text, and any side-effect metadata.

### UC-03 — Query World State
> The agent requests block data, entity lists, player inventories, chunk load status, or biome information for a given coordinate range.

### UC-04 — Modify World State
> The agent places/removes blocks, spawns/despawns entities, modifies player attributes — all gated through permissions and safe-mode checks.

### UC-05 — Schedule a Task
> The agent schedules a deferred or repeating action (e.g., "run `/say Hello` every 60 seconds for 5 minutes") via the BukkitScheduler-backed task engine.

### UC-06 — Subscribe to Events
> The agent registers interest in specific Bukkit events (player join, block break, entity death) and receives a real-time stream of structured event payloads via Server-Sent Events (SSE).

### UC-07 — Cross-Plugin Invocation
> The agent discovers that WorldGuard is installed, queries region data, or that Vault is installed and checks a player's balance — all through the normalized capability model, not raw plugin API calls.

### UC-08 — Dynamic Capability Extension
> A third-party plugin loads *after* `mcp-ai-tooling` and registers new capabilities at runtime. The catalog updates live and connected agents receive a `catalog.updated` notification.

### UC-09 — Safe-Mode Activation
> An admin enables safe-mode (`/mcptool safemode on`). All mutating actions from AI agents are blocked; only read queries are permitted. World state is protected.

### UC-10 — Audit & Rollback
> Every mutating action is logged. The admin can review the audit trail and trigger a transactional rollback of the last N world changes.

---

## 4. Functional Requirements

| ID | Requirement | Priority |
|----|-------------|----------|
| **FR-01** | Discover all registered Bukkit commands via `CommandMap` and `PluginCommand` inspection at startup and on plugin load/unload events. | P0 |
| **FR-02** | Discover annotated methods (`@McpExposed`, `@McpCommand`, `@McpAction`, `@McpQuery`) in all loaded plugin classes via reflection/annotation scanning. | P0 |
| **FR-03** | Discover registered services via `ServicesManager` and expose their public methods. | P1 |
| **FR-04** | Discover event listeners registered via `PluginManager` and allow agents to subscribe/unsubscribe. | P1 |
| **FR-05** | Produce a **Capability Catalog** (JSON) describing every discovered element with: name, description, parameter schema (JSON Schema), return type, required permissions, category, source plugin. | P0 |
| **FR-06** | Expose a **Command Execution Gateway** that accepts structured action requests and dispatches them on the correct thread (main thread for Bukkit API calls). | P0 |
| **FR-07** | Expose a **World Query API** for blocks, entities, players, chunks, biomes, scoreboards. | P0 |
| **FR-08** | Expose a **World Mutation API** for block placement, entity spawn/modify/remove, inventory manipulation. | P1 |
| **FR-09** | Expose an **Event Subscription API** (push-based, SSE stream over HTTP). | P1 |
| **FR-10** | Support **third-party hook adapters** for: Vault, LuckPerms, WorldGuard, WorldEdit, PlaceholderAPI, Essentials, Citizens, MythicMobs (adapter pattern, opt-in). | P1 |
| **FR-11** | Provide a **Java API** (`McpToolingAPI`) for other plugins to register custom capabilities programmatically. | P1 |
| **FR-12** | Support **dynamic catalog updates** when plugins load/unload at runtime. | P2 |
| **FR-13** | Provide a **task scheduling API** for deferred/repeating actions backed by `BukkitScheduler`. | P2 |
| **FR-14** | Provide **audit logging** of all agent actions with timestamps, agent identity, action, parameters, result. | P0 |
| **FR-15** | Support **transactional rollback** for block/entity changes (snapshot-based). | P2 |

---

## 5. Non-Functional Requirements

| ID | Requirement | Target |
|----|-------------|--------|
| **NFR-01** | Capability catalog generation completes in < 50 ms for a server with ≤ 50 plugins. | < 50 ms |
| **NFR-02** | Command execution round-trip (agent → plugin → server → response) < 100 ms p95 on local connection. | < 100 ms p95 |
| **NFR-03** | Zero main-thread blocking for discovery, serialization, network I/O. All heavy work on async threads; Bukkit API calls scheduled to main thread via `BukkitScheduler`. | 0 main-thread blocks |
| **NFR-04** | Graceful degradation: if a third-party plugin's API throws, the adapter catches, logs, and returns an error — never crashes the server. | 100 % fault isolation |
| **NFR-05** | Memory overhead < 20 MB for capability catalog + connection state for ≤ 10 concurrent agents. | < 20 MB |
| **NFR-06** | Supports hot reload (`/mcptool reload`) without server restart; active REST sessions are unaffected. | Hot-reloadable |
| **NFR-07** | Compatible with Bukkit, Spigot, Paper, Folia (detect scheduler model). | Multi-platform |
| **NFR-08** | All network endpoints require authentication (token-based). | Auth required |
| **NFR-09** | Plugin must not depend on any third-party plugin at compile time (all adapters use soft-depend + reflection). | Zero hard deps |

---

## 6. Architecture Overview

### 6.1 Component Diagram (ASCII)

```
┌─────────────────────────────────────────────────────────────────────┐
│                         Minecraft Server (Paper 1.21)               │
│                                                                     │
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐              │
│  │  Vanilla API  │  │ Plugin A     │  │ Plugin B     │   ...        │
│  │  (Bukkit)     │  │ (WorldGuard) │  │ (Vault)      │              │
│  └──────┬───────┘  └──────┬───────┘  └──────┬───────┘              │
│         │                 │                 │                       │
│  ┌──────▼─────────────────▼─────────────────▼───────────────────┐  │
│  │                mcp-ai-tooling Plugin                          │  │
│  │                                                               │  │
│  │  ┌─────────────────────────────────────────────────────────┐  │  │
│  │  │                 Discovery Engine                         │  │  │
│  │  │  ┌──────────┐ ┌──────────┐ ┌──────────┐ ┌───────────┐  │  │  │
│  │  │  │ CmdMap   │ │ Annotation│ │ Service  │ │ Event     │  │  │  │
│  │  │  │ Scanner  │ │ Scanner  │ │ Scanner  │ │ Scanner   │  │  │  │
│  │  │  └────┬─────┘ └────┬─────┘ └────┬─────┘ └─────┬─────┘  │  │  │
│  │  │       └──────┬─────┴──────┬─────┘             │         │  │  │
│  │  │              ▼            ▼                    ▼         │  │  │
│  │  │       ┌──────────────────────────────────────────┐      │  │  │
│  │  │       │         Capability Registry              │      │  │  │
│  │  │       │    (Normalized Capability Catalog)       │      │  │  │
│  │  │       └──────────────┬───────────────────────────┘      │  │  │
│  │  └──────────────────────┼──────────────────────────────────┘  │  │
│  │                         │                                     │  │
│  │  ┌──────────────────────▼───────────────────────────────────┐ │  │
│  │  │              Execution Gateway                            │ │  │
│  │  │  ┌──────────┐ ┌──────────┐ ┌──────────┐ ┌────────────┐  │ │  │
│  │  │  │ Command  │ │ World    │ │ Event    │ │ Task       │  │ │  │
│  │  │  │ Executor │ │ Accessor │ │ Relay    │ │ Scheduler  │  │ │  │
│  │  │  └──────────┘ └──────────┘ └──────────┘ └────────────┘  │ │  │
│  │  └──────────────────────┬───────────────────────────────────┘ │  │
│  │                         │                                     │  │
│  │  ┌──────────────────────▼───────────────────────────────────┐ │  │
│  │  │              Security Layer                               │ │  │
│  │  │  ┌──────────┐ ┌──────────┐ ┌──────────┐ ┌────────────┐  │ │  │
│  │  │  │ AuthN    │ │ Perms    │ │ Rate     │ │ SafeMode   │  │ │  │
│  │  │  │ (Tokens) │ │ Engine   │ │ Limiter  │ │ Guard      │  │ │  │
│  │  │  └──────────┘ └──────────┘ └──────────┘ └────────────┘  │ │  │
│  │  └──────────────────────┬───────────────────────────────────┘ │  │
│  │                         │                                     │  │
│  │  ┌──────────────────────▼───────────────────────────────────┐ │  │
│  │  │              Transport Layer                              │ │  │
│  │  │  ┌────────────────────────────┐  ┌────────────────────┐  │ │  │
│  │  │  │ REST API (Primary)         │  │ In-Process         │  │ │  │
│  │  │  │ (Javalin — HTTP + SSE)     │  │ (Java API)         │  │ │  │
│  │  │  └────────────────────────────┘  └────────────────────┘  │ │  │
│  │  └──────────────────────────────────────────────────────────┘ │  │
│  │                                                               │  │
│  │  ┌───────────────────────────────────────────────────────────┐│  │
│  │  │  Adapter Layer (soft-depend, reflection-based)            ││  │
│  │  │  ┌───────┐ ┌──────────┐ ┌──────────┐ ┌──────────────┐   ││  │
│  │  │  │ Vault │ │LuckPerms │ │WorldGuard│ │PlaceholderAPI│...││  │
│  │  │  └───────┘ └──────────┘ └──────────┘ └──────────────┘   ││  │
│  │  └───────────────────────────────────────────────────────────┘│  │
│  │                                                               │  │
│  │  ┌───────────────────────────────────────────────────────────┐│  │
│  │  │  Persistence & Audit                                      ││  │
│  │  │  ┌──────────┐ ┌──────────┐ ┌──────────────┐              ││  │
│  │  │  │ Config   │ │ Audit    │ │ Rollback     │              ││  │
│  │  │  │ (YAML)   │ │ Log (DB) │ │ Snapshots    │              ││  │
│  │  │  └──────────┘ └──────────┘ └──────────────┘              ││  │
│  │  └───────────────────────────────────────────────────────────┘│  │
│  └───────────────────────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────────────┘
          ▲                          ▲
          │ REST / HTTP + SSE        │ In-Process (Java API)
          │                          │
    ┌─────▼──────────────────────────▼────────┐
    │         AI Agent / Orchestrator          │
    │  (Claude, GPT, Custom Agent, MCP Client) │
    └──────────────────────────────────────────┘
```

### 6.2 Layer Summary

| Layer | Responsibility | Thread Model |
|-------|---------------|--------------|
| **Transport** | Accept HTTP connections, route REST requests, serialize/deserialize JSON, serve SSE event streams. | Javalin I/O threads (off main). |
| **Security** | Authenticate, authorize, rate-limit, safe-mode check. | Off main thread (stateless checks). |
| **Execution Gateway** | Route action requests to the correct executor. Ensure Bukkit API calls happen on the main thread via `BukkitScheduler.runTask()`. | Dispatch to main thread as needed. |
| **Discovery Engine** | Scan and index all capabilities. Produce the Capability Catalog. | Async on enable; incremental on plugin load/unload events. |
| **Capability Registry** | In-memory normalized index of all capabilities. Thread-safe (ConcurrentHashMap + copy-on-write for catalog snapshots). | Lock-free reads, synchronized writes. |
| **Adapter Layer** | Wrap third-party plugin APIs behind a uniform `PluginAdapter` interface. Loaded via reflection; never a compile-time dependency. | Adapters call through to underlying plugin; thread model follows Bukkit rules. |
| **Persistence & Audit** | Config loading, audit log writes, rollback snapshot storage. | Async I/O (HikariCP for DB, async file writes). |

### 6.3 Key Sequence Flows

#### 6.3.1 Discovery Pipeline (Startup)

```
 Server Start
     │
     ▼
 onEnable()
     │
     ├──▶ ConfigManager.load()              [async file I/O]
     │
     ├──▶ SecurityManager.init()            [load tokens, ACLs]
     │
     ├──▶ DiscoveryEngine.fullScan()        [async]
     │       │
     │       ├── CommandMapScanner.scan()    → CommandCapability[]
     │       ├── AnnotationScanner.scan()    → AnnotatedCapability[]
     │       ├── ServiceScanner.scan()       → ServiceCapability[]
     │       ├── EventScanner.scan()         → EventCapability[]
     │       └── AdapterManager.discover()   → AdapterCapability[]
     │               │
     │               ▼
     │       CapabilityRegistry.rebuild(all)
     │       CatalogSnapshot = registry.snapshot()
     │
     ├──▶ TransportLayer.start()            [bind HTTP server (REST + SSE)]
     │
     └──▶ Log "mcp-ai-tooling enabled, {N} capabilities discovered"
```

#### 6.3.2 Command Execution Flow

```
 Agent                    Transport        Security         Gateway           Bukkit
   │                         │                │                │                │
   │── POST /api/v1/command ▶│                │                │                │
   │   (JSON body)           │                │                │                │
   │                         │── authN ──────▶│                │                │
   │                         │◀── ok ─────────│                │                │
   │                         │── authZ ──────▶│                │                │
   │                         │◀── ok ─────────│                │                │
   │                         │── rate check ─▶│                │                │
   │                         │◀── ok ─────────│                │                │
   │                         │                │                │                │
   │                         │── dispatch ───────────────────▶│                │
   │                         │                │                │                │
   │                         │                │                │── scheduleSync─▶│
   │                         │                │                │  (main thread)  │
   │                         │                │                │◀── result ──────│
   │                         │                │                │                │
   │                         │◀── result ─────────────────────│                │
   │◀── 200 OK (JSON) ──────│                │                │                │
   │                         │                │                │                │
```

#### 6.3.3 World Modification with Rollback

```
 Agent               Gateway          WorldAccessor         SnapshotStore
   │                    │                   │                      │
   │── modify blocks ──▶│                   │                      │
   │                    │── snapshot ────────────────────────────▶│
   │                    │                   │                 (save before)
   │                    │── apply changes ─▶│                      │
   │                    │◀── ok ────────────│                      │
   │◀── success ────────│                   │                      │
   │                    │                   │                      │
   │                    │   ... later ...   │                      │
   │── rollback ───────▶│                   │                      │
   │                    │── restore ────────────────────────────▶│
   │                    │◀── snapshot ──────────────────────────│
   │                    │── apply restore ─▶│                      │
   │◀── rolled back ────│                   │                      │
```

---

## 7. Package & Module Structure

```
com.mcpai.tooling
├── McpAiToolingPlugin.java              // Main plugin entry (extends JavaPlugin)
├── api/                                  // Public Java API for third-party plugins
│   ├── McpToolingAPI.java               // Façade: register capabilities, query catalog
│   ├── annotation/
│   │   ├── McpExposed.java              // Mark a class for discovery
│   │   ├── McpCommand.java              // Mark a method as a command action
│   │   ├── McpAction.java              // Mark a method as a mutation action
│   │   └── McpQuery.java               // Mark a method as a read-only query
│   ├── capability/
│   │   ├── Capability.java             // Core capability model
│   │   ├── CapabilityType.java         // Enum: COMMAND, QUERY, ACTION, EVENT, SERVICE
│   │   ├── CapabilityParam.java        // Parameter descriptor (name, type, required, desc)
│   │   ├── CapabilityResult.java       // Return type descriptor
│   │   └── CapabilityCatalog.java      // Immutable snapshot of all capabilities
│   └── event/
│       ├── CapabilitiesChangedEvent.java // Bukkit event: catalog changed
│       └── AgentActionEvent.java        // Bukkit event: agent performed action
│
├── discovery/                            // Discovery engine
│   ├── DiscoveryEngine.java             // Orchestrates all scanners
│   ├── DiscoveryScanner.java            // Interface for a scanner
│   ├── scanner/
│   │   ├── CommandMapScanner.java       // Scans Bukkit CommandMap
│   │   ├── AnnotationScanner.java       // Scans classpath for @Mcp* annotations
│   │   ├── ServiceScanner.java          // Scans ServicesManager
│   │   ├── EventListenerScanner.java    // Scans registered EventHandlers
│   │   └── ReflectionFallbackScanner.java // Generic reflection for public methods
│   └── registry/
│       └── CapabilityRegistry.java      // Thread-safe capability store
│
├── execution/                            // Action execution
│   ├── ExecutionGateway.java            // Routes actions to executors
│   ├── ExecutionContext.java            // Agent identity + action metadata
│   ├── ExecutionResult.java             // Structured result
│   ├── executor/
│   │   ├── ActionExecutor.java          // Interface
│   │   ├── CommandExecutor.java         // Dispatches server commands
│   │   ├── WorldQueryExecutor.java      // Read-only world queries
│   │   ├── WorldMutationExecutor.java   // Block/entity modifications
│   │   ├── EventSubscriptionExecutor.java // Manages event subscriptions
│   │   ├── TaskSchedulerExecutor.java   // Deferred/repeating tasks
│   │   └── AdapterExecutor.java         // Delegates to plugin adapters
│   └── threading/
│       ├── MainThreadDispatcher.java    // Ensures Bukkit API on main thread
│       └── AsyncDispatcher.java         // Off-main-thread execution
│
├── security/                             // Security layer
│   ├── SecurityManager.java             // Orchestrates auth/authz
│   ├── auth/
│   │   ├── TokenAuthenticator.java      // Bearer token validation
│   │   └── AgentIdentity.java           // Authenticated agent info
│   ├── authz/
│   │   ├── PermissionEngine.java        // Permission node checks
│   │   ├── AclManager.java             // Per-agent ACLs
│   │   └── SafeModeGuard.java          // Blocks mutations when safe-mode on
│   └── ratelimit/
│       └── RateLimiter.java             // Token-bucket per-agent rate limiting
│
├── transport/                            // Network layer
│   ├── TransportManager.java            // Manages all transport bindings
│   ├── protocol/
│   │   ├── RequestHandler.java          // REST request routing and dispatch
│   │   ├── McpRequest.java             // Deserialized request model
│   │   ├── McpResponse.java            // Structured response model
│   │   └── McpError.java               // Structured error codes + HTTP status mapping
│   ├── rest/
│   │   ├── RestTransport.java           // Javalin-based REST server (primary transport)
│   │   ├── CatalogController.java       // /api/v1/catalog endpoints
│   │   ├── ServerController.java        // /api/v1/server endpoints
│   │   ├── CommandController.java       // /api/v1/command endpoints
│   │   ├── WorldController.java         // /api/v1/world endpoints
│   │   ├── AdapterController.java       // /api/v1/adapter endpoints
│   │   ├── TaskController.java          // /api/v1/task endpoints
│   │   ├── AuditController.java         // /api/v1/audit endpoints
│   │   └── RollbackController.java      // /api/v1/rollback endpoints
│   ├── sse/
│   │   ├── SseTransport.java            // Server-Sent Events for real-time push
│   │   └── SseSessionManager.java       // Track active SSE connections
│   └── inprocess/
│       └── InProcessTransport.java      // Direct Java API calls (no network)
│
├── adapter/                              // Third-party plugin adapters
│   ├── AdapterManager.java              // Discovers and loads adapters
│   ├── PluginAdapter.java               // Interface all adapters implement
│   ├── impl/
│   │   ├── VaultAdapter.java
│   │   ├── LuckPermsAdapter.java
│   │   ├── WorldGuardAdapter.java
│   │   ├── WorldEditAdapter.java
│   │   ├── PlaceholderAPIAdapter.java
│   │   ├── EssentialsAdapter.java
│   │   ├── CitizensAdapter.java
│   │   └── MythicMobsAdapter.java
│   └── generic/
│       └── GenericReflectionAdapter.java // Fallback for unknown plugins
│
├── persistence/                          // Storage
│   ├── ConfigManager.java               // YAML config load/save
│   ├── audit/
│   │   ├── AuditLogger.java            // Async audit log writer
│   │   └── AuditEntry.java             // Audit record model
│   ├── rollback/
│   │   ├── SnapshotManager.java        // Block/entity state snapshots
│   │   └── WorldSnapshot.java          // Snapshot data structure
│   └── db/
│       ├── DatabaseManager.java         // HikariCP connection pool
│       └── MigrationRunner.java         // Schema migrations
│
└── util/                                 // Utilities
    ├── JsonUtil.java                    // Gson/Jackson helpers
    ├── ReflectionUtil.java              // Safe reflection wrappers
    ├── ThreadUtil.java                  // Thread context helpers
    ├── VersionUtil.java                 // Server version detection
    └── FoliaCompat.java                 // Folia scheduler compatibility
```

---

## 8. Class & Interface Design

### 8.1 Core Interfaces

#### `DiscoveryScanner`
```java
public interface DiscoveryScanner {
    /** Unique identifier for this scanner. */
    String id();

    /** Run the scan and return discovered capabilities. Thread-safe, may be called from async thread. */
    CompletableFuture<List<Capability>> scan(ScanContext context);

    /** Priority — lower runs first. */
    int priority();
}
```

#### `ActionExecutor`
```java
public interface ActionExecutor {
    /** Which capability types this executor handles. */
    Set<CapabilityType> supportedTypes();

    /**
     * Execute an action. MUST NOT block the calling thread for Bukkit API calls —
     * use MainThreadDispatcher internally.
     */
    CompletableFuture<ExecutionResult> execute(ExecutionContext ctx, Capability capability, Map<String, Object> params);
}
```

#### `PluginAdapter`
```java
public interface PluginAdapter {
    /** The plugin name this adapter wraps (e.g., "WorldGuard"). */
    String targetPlugin();

    /** Check if the target plugin is loaded and compatible. */
    boolean isAvailable();

    /** Return capabilities exposed by this adapter. */
    List<Capability> discoverCapabilities();

    /** Execute an adapter-specific action. */
    CompletableFuture<ExecutionResult> execute(String actionName, Map<String, Object> params, ExecutionContext ctx);
}
```

#### `McpToolingAPI` (Public Façade)
```java
public interface McpToolingAPI {
    /** Get the current capability catalog snapshot. */
    CapabilityCatalog getCatalog();

    /** Register a custom capability programmatically. */
    void registerCapability(Capability capability, ActionExecutor executor);

    /** Unregister a capability. */
    void unregisterCapability(String capabilityId);

    /** Listen for catalog changes. */
    void onCatalogChanged(Consumer<CapabilityCatalog> listener);

    /** Execute an action programmatically (in-process). */
    CompletableFuture<ExecutionResult> execute(String capabilityId, Map<String, Object> params, AgentIdentity agent);
}
```

### 8.2 Key Classes

#### `Capability`
```java
public record Capability(
    String id,                          // e.g., "minecraft:weather_clear" or "worldguard:region_list"
    String name,                        // Human-readable name
    String description,                 // What it does
    CapabilityType type,                // COMMAND, QUERY, ACTION, EVENT, SERVICE
    String sourcePlugin,                // "minecraft", "WorldGuard", etc.
    List<CapabilityParam> parameters,   // Input params with JSON Schema types
    CapabilityResult resultSchema,      // Output schema
    String requiredPermission,          // e.g., "mcp.action.weather"
    Set<String> tags,                   // Categorization tags
    boolean readOnly,                   // true = no side effects
    boolean requiresMainThread          // true = must run on Bukkit main thread
) {}
```

#### `ExecutionContext`
```java
public record ExecutionContext(
    String requestId,                   // Unique request correlation ID
    AgentIdentity agent,                // Who is asking
    Instant timestamp,                  // When
    Map<String, String> metadata        // Extra headers / trace context
) {}
```

#### `ExecutionResult`
```java
public record ExecutionResult(
    String requestId,
    boolean success,
    Object data,                        // Structured result data
    String message,                     // Human-readable message
    List<SideEffect> sideEffects,       // What changed (for audit)
    long durationMs                     // Execution time
) {}
```

#### `MainThreadDispatcher`
```java
public class MainThreadDispatcher {
    private final Plugin plugin;

    /**
     * Run a Supplier on the main thread and return a future.
     * If already on main thread, execute immediately.
     * Uses BukkitScheduler.runTask() internally.
     */
    public <T> CompletableFuture<T> runOnMain(Supplier<T> task) {
        if (Bukkit.isPrimaryThread()) {
            return CompletableFuture.completedFuture(task.get());
        }
        CompletableFuture<T> future = new CompletableFuture<>();
        Bukkit.getScheduler().runTask(plugin, () -> {
            try {
                future.complete(task.get());
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        return future;
    }

    /**
     * Folia-compatible variant: uses RegionScheduler if available.
     */
    public <T> CompletableFuture<T> runOnRegion(Location loc, Supplier<T> task) {
        // ... Folia detection and dispatch
    }
}
```

### 8.3 Class Relationship Diagram

```
                     ┌────────────────────┐
                     │ McpAiToolingPlugin  │
                     │   (JavaPlugin)      │
                     └──┬──┬──┬──┬──┬──┬──┘
                        │  │  │  │  │  │
         ┌──────────────┘  │  │  │  │  └───────────────┐
         ▼                 ▼  │  ▼  │                   ▼
  ConfigManager    DiscoveryEngine │  SecurityManager  TransportManager
                        │     │  │        │
              ┌─────────┴──┐  │  │  ┌─────┴──────┐
              ▼            ▼  │  ▼  ▼            ▼
        [Scanners]    CapabilityRegistry    [Auth/Perms]
              │            │  │  │
              └─────┬──────┘  │  │
                    ▼         │  │
             ExecutionGateway─┘  │
                    │            │
         ┌──────┬──┴──┬─────┐   │
         ▼      ▼     ▼     ▼   │
    CmdExec  WorldQ  WorldM  AdapterExec
                                 │
                          AdapterManager
                                 │
                    ┌────────┬───┴───┬────────┐
                    ▼        ▼       ▼        ▼
               VaultAdapt  WGAdapt  LPAdapt  GenericAdapt
```

---

## 9. Data Model

### 9.1 Capability Catalog (JSON Schema)

```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "title": "McpCapabilityCatalog",
  "type": "object",
  "properties": {
    "serverVersion": { "type": "string" },
    "pluginVersion": { "type": "string" },
    "generatedAt": { "type": "string", "format": "date-time" },
    "capabilities": {
      "type": "array",
      "items": { "$ref": "#/$defs/Capability" }
    }
  },
  "$defs": {
    "Capability": {
      "type": "object",
      "required": ["id", "name", "type", "sourcePlugin"],
      "properties": {
        "id":                { "type": "string" },
        "name":              { "type": "string" },
        "description":       { "type": "string" },
        "type":              { "enum": ["COMMAND", "QUERY", "ACTION", "EVENT", "SERVICE"] },
        "sourcePlugin":      { "type": "string" },
        "parameters": {
          "type": "array",
          "items": { "$ref": "#/$defs/Param" }
        },
        "resultSchema":      { "type": "object" },
        "requiredPermission": { "type": "string" },
        "tags":              { "type": "array", "items": { "type": "string" } },
        "readOnly":          { "type": "boolean" },
        "requiresMainThread": { "type": "boolean" }
      }
    },
    "Param": {
      "type": "object",
      "required": ["name", "type"],
      "properties": {
        "name":        { "type": "string" },
        "type":        { "type": "string", "description": "JSON Schema type or $ref" },
        "description": { "type": "string" },
        "required":    { "type": "boolean" },
        "default":     {}
      }
    }
  }
}
```

### 9.2 World Object Model

```
WorldState
├── Server
│   ├── version: String
│   ├── tps: double
│   ├── onlinePlayers: PlayerInfo[]
│   ├── worlds: WorldInfo[]
│   └── plugins: PluginInfo[]
│
├── WorldInfo
│   ├── name: String
│   ├── uuid: UUID
│   ├── environment: NORMAL | NETHER | THE_END
│   ├── difficulty: Difficulty
│   ├── time: long
│   ├── weather: CLEAR | RAIN | THUNDER
│   ├── spawnLocation: Location
│   └── loadedChunks: int
│
├── PlayerInfo
│   ├── uuid: UUID
│   ├── name: String
│   ├── location: Location
│   ├── health: double
│   ├── foodLevel: int
│   ├── gameMode: GameMode
│   ├── inventory: ItemStack[] (summary)
│   └── permissions: String[] (relevant subset)
│
├── EntityInfo
│   ├── uuid: UUID
│   ├── type: EntityType
│   ├── location: Location
│   ├── customName: String?
│   └── metadata: Map<String, Object>
│
├── BlockInfo
│   ├── location: Location
│   ├── material: Material
│   ├── blockData: String (serialized BlockData)
│   └── lightLevel: int
│
└── Location
    ├── world: String
    ├── x: double
    ├── y: double
    └── z: double
```

### 9.3 Command Metadata Model

```java
public record CommandMetadata(
    String name,                  // e.g., "weather"
    String description,           // "Sets the weather"
    String usage,                 // "/weather <clear|rain|thunder>"
    List<String> aliases,         // ["w"]
    String permission,            // "minecraft.command.weather"
    String permissionMessage,
    String pluginName,            // "minecraft" or plugin name
    List<TabCompleteHint> tabCompletions  // Discovered via reflection on TabCompleter
) {}
```

### 9.4 Configuration Format (`config.yml`)

```yaml
# mcp-ai-tooling configuration
# ─────────────────────────────

general:
  debug: false
  locale: en_US

transport:
  rest:
    enabled: true
    host: "127.0.0.1"
    port: 8190
    cors-origins: ["*"]
    # All REST endpoints served under /api/v1/
    # SSE event stream available at /api/v1/events/stream
  sse:
    enabled: true
    # SSE shares the same HTTP server as REST (same host/port)
    max-connections: 20
    heartbeat-interval-seconds: 30

security:
  # Token-based auth
  tokens:
    - id: "agent-1"
      token: "CHANGE_ME_RANDOM_SECRET_1"
      permissions: ["mcp.*"]
      rate-limit: 100  # requests/second
    - id: "readonly-agent"
      token: "CHANGE_ME_RANDOM_SECRET_2"
      permissions: ["mcp.query.*", "mcp.catalog.*"]
      rate-limit: 50

  safe-mode:
    enabled: false
    # When enabled, block all mutating actions from agents
    allowed-readonly-types: ["QUERY", "EVENT"]

  command-filter:
    # Blacklist commands that agents may NEVER execute
    blacklist:
      - "stop"
      - "restart"
      - "op"
      - "deop"
      - "ban"
      - "ban-ip"
      - "whitelist"
    # Optional whitelist mode (if set, ONLY these commands are allowed)
    whitelist: []

discovery:
  # Scanner priorities (lower = runs first)
  scanners:
    command-map: { enabled: true, priority: 10 }
    annotation:  { enabled: true, priority: 20 }
    service:     { enabled: true, priority: 30 }
    event:       { enabled: true, priority: 40 }
    reflection-fallback: { enabled: false, priority: 100 }

  # Plugins to exclude from discovery
  exclude-plugins: []

  # Packages to scan for annotations (empty = all)
  annotation-packages: []

adapters:
  vault:        { enabled: true }
  luckperms:    { enabled: true }
  worldguard:   { enabled: true }
  worldedit:    { enabled: true }
  placeholderapi: { enabled: true }
  essentials:   { enabled: true }
  citizens:     { enabled: false }
  mythicmobs:   { enabled: false }

persistence:
  type: sqlite  # sqlite | mysql
  sqlite:
    file: "data/mcp-ai-tooling.db"
  mysql:
    host: "localhost"
    port: 3306
    database: "mcp_ai_tooling"
    username: "mcp"
    password: "CHANGE_ME"
    pool-size: 5

  audit:
    enabled: true
    retention-days: 30

  rollback:
    enabled: true
    max-snapshots: 1000
    max-blocks-per-snapshot: 10000
```

### 9.5 Audit Entry Schema

```json
{
  "id": "long (auto)",
  "timestamp": "ISO-8601",
  "agentId": "string",
  "requestId": "UUID",
  "capabilityId": "string",
  "action": "COMMAND | QUERY | MUTATION | EVENT_SUB",
  "parameters": {},
  "result": "SUCCESS | FAILURE | DENIED | RATE_LIMITED",
  "durationMs": "long",
  "sideEffects": [],
  "errorMessage": "string?"
}
```

---

## 10. Plugin Lifecycle

### 10.1 Startup (`onEnable`)

```java
@Override
public void onEnable() {
    // 1. Load configuration
    saveDefaultConfig();
    this.configManager = new ConfigManager(this);
    this.configManager.load();

    // 2. Initialize persistence
    this.databaseManager = new DatabaseManager(configManager);
    this.databaseManager.init();  // async: connect, run migrations
    this.auditLogger = new AuditLogger(databaseManager);

    // 3. Initialize security
    this.securityManager = new SecurityManager(configManager);

    // 4. Initialize execution gateway
    this.mainThreadDispatcher = new MainThreadDispatcher(this);
    this.executionGateway = new ExecutionGateway(mainThreadDispatcher, securityManager, auditLogger);

    // 5. Initialize discovery engine and run full scan (async)
    this.capabilityRegistry = new CapabilityRegistry();
    this.discoveryEngine = new DiscoveryEngine(this, capabilityRegistry, configManager);

    // 6. Initialize adapter manager (soft-depend checks)
    this.adapterManager = new AdapterManager(this, configManager);
    this.adapterManager.discoverAdapters();

    // 7. Run discovery (async, off main thread)
    this.discoveryEngine.fullScan().thenAccept(count -> {
        getLogger().info("Discovery complete: " + count + " capabilities indexed.");
    });

    // 8. Register plugin events (listen for plugin load/unload for re-scan)
    getServer().getPluginManager().registerEvents(new PluginLifecycleListener(this), this);

    // 9. Start transports (REST HTTP server with SSE support)
    this.transportManager = new TransportManager(this, configManager, executionGateway, capabilityRegistry, securityManager);
    this.transportManager.start();

    // 10. Register admin commands (/mcptool)
    this.getCommand("mcptool").setExecutor(new McpToolCommand(this));

    // 11. Expose API via ServicesManager
    getServer().getServicesManager().register(
        McpToolingAPI.class,
        new McpToolingAPIImpl(capabilityRegistry, executionGateway),
        this,
        ServicePriority.Normal
    );

    getLogger().info("mcp-ai-tooling v" + getDescription().getVersion() + " enabled.");
}
```

### 10.2 Shutdown (`onDisable`)

```java
@Override
public void onDisable() {
    // 1. Stop accepting new connections
    if (transportManager != null) transportManager.stop();

    // 2. Drain in-flight requests (wait up to 5s)
    if (executionGateway != null) executionGateway.drainAndShutdown(Duration.ofSeconds(5));

    // 3. Flush audit log
    if (auditLogger != null) auditLogger.flush();

    // 4. Close database connections
    if (databaseManager != null) databaseManager.shutdown();

    // 5. Unregister services
    getServer().getServicesManager().unregisterAll(this);

    getLogger().info("mcp-ai-tooling disabled.");
}
```

### 10.3 Enable Order & Dependencies

**`plugin.yml`:**
```yaml
name: mcp-ai-tooling
version: '${project.version}'
main: com.mcpai.tooling.McpAiToolingPlugin
api-version: '1.20'
load: POSTWORLD
authors: [mcp-ai-team]
description: AI-facing MCP tooling interface for Minecraft servers

softdepend:
  - Vault
  - LuckPerms
  - WorldGuard
  - WorldEdit
  - PlaceholderAPI
  - Essentials
  - Citizens
  - MythicMobs

commands:
  mcptool:
    description: Admin commands for mcp-ai-tooling
    usage: /mcptool <reload|status|safemode|catalog|tokens>
    permission: mcp.admin

permissions:
  mcp.admin:
    description: Full admin access to mcp-ai-tooling
    default: op
  mcp.action.*:
    description: All agent actions
    default: false
  mcp.query.*:
    description: All read-only queries
    default: false
  mcp.catalog.*:
    description: Capability catalog access
    default: false
```

### 10.4 Reload Handling

```
/mcptool reload
     │
     ├──▶ configManager.reload()
     ├──▶ securityManager.reload()         // refresh tokens, ACLs
     ├──▶ discoveryEngine.fullScan()       // re-scan all capabilities
     ├──▶ adapterManager.refresh()         // re-check adapter availability
     ├──▶ transportManager.reconfigure()   // update ports/settings (if changed, rebind)
     └──▶ Push SSE notification to connected agents: catalog.updated
```

**Critical rule:** Reload MUST NOT disconnect active SSE streams. Config changes that affect transport binding (port changes) log a warning and require server restart.

---

## 11. API Design

### 11.1 RESTful HTTP API (Primary Transport)

All agent communication uses a **standard RESTful HTTP API** — the modern standard for machine-to-machine integration. The API follows REST conventions: resources are nouns, HTTP methods indicate intent, standard status codes communicate outcomes, and JSON is the wire format.

> **Design rationale:** REST over HTTP is universally supported by every AI agent framework, programming language, and HTTP client. It requires no special protocol libraries (unlike gRPC/protobuf), no persistent connection management (unlike WebSocket), and is trivially cacheable, proxyable, and debuggable with standard tools (curl, Postman, browser). Server-Sent Events (SSE) handle the one case where push is needed (event subscriptions) while remaining a simple HTTP response stream.

#### Base URL
```
http://{host}:{port}/api/v1
```

#### Authentication
Every request must include an `Authorization` header:
```
Authorization: Bearer <token>
```
Unauthenticated requests receive `401 Unauthorized`.

#### Standard Response Envelope
All responses use a consistent JSON envelope:

**Success (2xx):**
```json
{
  "success": true,
  "data": { /* resource-specific payload */ },
  "meta": {
    "requestId": "550e8400-e29b-41d4-a716-446655440000",
    "timestamp": "2026-03-20T14:23:01.234Z",
    "durationMs": 12
  }
}
```

**Error (4xx / 5xx):**
```json
{
  "success": false,
  "error": {
    "code": "PERMISSION_DENIED",
    "message": "Agent lacks permission: mcp.command.execute.weather",
    "details": { "requiredPermission": "mcp.command.execute.weather" }
  },
  "meta": {
    "requestId": "550e8400-e29b-41d4-a716-446655440000",
    "timestamp": "2026-03-20T14:23:01.234Z"
  }
}
```

### 11.2 REST Endpoint Catalog

| HTTP Method | Path | Description | Auth | Read-Only |
|-------------|------|-------------|------|-----------|
| **Catalog** | | | | |
| `GET` | `/api/v1/catalog` | List capabilities (paginated, filterable via query params) | Yes | Yes |
| `GET` | `/api/v1/catalog/:id` | Get detailed info for one capability | Yes | Yes |
| `GET` | `/api/v1/catalog/search?q=...` | Full-text search capabilities | Yes | Yes |
| **Server** | | | | |
| `GET` | `/api/v1/server/status` | Server TPS, player count, uptime, plugin version | Yes | Yes |
| `GET` | `/api/v1/server/players` | List online players | Yes | Yes |
| `GET` | `/api/v1/server/plugins` | List installed plugins | Yes | Yes |
| **Commands** | | | | |
| `POST` | `/api/v1/commands/execute` | Execute a server command | Yes | No |
| **World — Queries** | | | | |
| `GET` | `/api/v1/worlds` | List all worlds | Yes | Yes |
| `GET` | `/api/v1/worlds/:name` | Get world info | Yes | Yes |
| `POST` | `/api/v1/worlds/:name/blocks/query` | Query blocks in a region (POST for complex body) | Yes | Yes |
| `POST` | `/api/v1/worlds/:name/entities/query` | Query entities in a region | Yes | Yes |
| `GET` | `/api/v1/players/:name` | Get detailed player info | Yes | Yes |
| **World — Mutations** | | | | |
| `POST` | `/api/v1/worlds/:name/blocks/mutate` | Place/remove blocks | Yes | No |
| `POST` | `/api/v1/worlds/:name/entities/spawn` | Spawn entities | Yes | No |
| `PUT` | `/api/v1/worlds/:name/entities/:uuid` | Modify an entity | Yes | No |
| `DELETE` | `/api/v1/worlds/:name/entities/:uuid` | Remove an entity | Yes | No |
| `PUT` | `/api/v1/players/:name` | Modify player state (health, gamemode, etc.) | Yes | No |
| **Events (SSE)** | | | | |
| `GET` | `/api/v1/events/stream` | SSE stream — real-time server events (filterable via query params) | Yes | Yes |
| `POST` | `/api/v1/events/subscribe` | Register event filter for SSE stream | Yes | Yes |
| `DELETE` | `/api/v1/events/subscriptions/:id` | Remove an event subscription | Yes | Yes |
| `GET` | `/api/v1/events/subscriptions` | List active subscriptions | Yes | Yes |
| **Tasks** | | | | |
| `POST` | `/api/v1/tasks` | Schedule a deferred/repeating task | Yes | No |
| `GET` | `/api/v1/tasks` | List scheduled tasks | Yes | Yes |
| `GET` | `/api/v1/tasks/:id` | Get task status | Yes | Yes |
| `DELETE` | `/api/v1/tasks/:id` | Cancel a scheduled task | Yes | No |
| **Adapters** | | | | |
| `GET` | `/api/v1/adapters` | List available third-party adapters | Yes | Yes |
| `GET` | `/api/v1/adapters/:name` | Get adapter info and capabilities | Yes | Yes |
| `POST` | `/api/v1/adapters/:name/invoke` | Invoke a third-party adapter action | Yes | Depends |
| **Rollback** | | | | |
| `POST` | `/api/v1/rollback/snapshots` | Create a manual snapshot | Yes | No |
| `GET` | `/api/v1/rollback/snapshots` | List available snapshots | Yes | Yes |
| `POST` | `/api/v1/rollback/snapshots/:id/restore` | Restore from a snapshot | Yes | No |
| **Audit** | | | | |
| `GET` | `/api/v1/audit` | Query audit log (paginated, filterable) | Yes | Yes |
| **Health** | | | | |
| `GET` | `/api/v1/ping` | Keepalive / latency check | Yes | Yes |
| `GET` | `/api/v1/health` | Health check (can be unauthenticated for load balancers) | No | Yes |

#### Query Parameter Conventions

| Pattern | Example | Purpose |
|---------|---------|---------|
| `?page=0&pageSize=50` | `GET /api/v1/catalog?page=0&pageSize=50` | Pagination |
| `?type=COMMAND` | `GET /api/v1/catalog?type=COMMAND` | Filter by field |
| `?sourcePlugin=WorldGuard` | `GET /api/v1/catalog?sourcePlugin=WorldGuard` | Filter by source |
| `?q=weather` | `GET /api/v1/catalog/search?q=weather` | Full-text search |
| `?since=2026-03-20T00:00:00Z` | `GET /api/v1/audit?since=...` | Time-range filter |
| `?agentId=agent-1` | `GET /api/v1/audit?agentId=agent-1` | Filter by agent |

### 11.3 HTTP Status Code Mapping

| Status | Meaning | When Used |
|--------|---------|-----------|
| `200 OK` | Request succeeded | Successful GET, POST (query), PUT |
| `201 Created` | Resource created | Successful entity spawn, snapshot creation, task scheduled |
| `204 No Content` | Deleted successfully | Successful DELETE |
| `400 Bad Request` | Invalid parameters | Malformed JSON, missing required fields, validation errors |
| `401 Unauthorized` | Authentication failed | Missing or invalid bearer token |
| `403 Forbidden` | Authorization failed | Valid token but insufficient permissions |
| `404 Not Found` | Resource not found | Unknown capability ID, player offline, entity not found |
| `409 Conflict` | State conflict | Command blacklisted, safe mode active |
| `429 Too Many Requests` | Rate limited | Token bucket exhausted (includes `Retry-After` header) |
| `500 Internal Server Error` | Unexpected error | Unhandled exception in executor |
| `502 Bad Gateway` | Adapter error | Third-party plugin threw an exception |
| `503 Service Unavailable` | Server not ready | Plugin still loading, or safe mode for mutations |

### 11.4 Server-Sent Events (SSE) for Real-Time Push

For the one use case where the agent needs server-to-client push (event subscriptions), we use **Server-Sent Events (SSE)** — a simple, standard HTTP-based streaming protocol supported by every HTTP client.

#### SSE Connection
```
GET /api/v1/events/stream?types=PlayerJoinEvent,BlockBreakEvent
Authorization: Bearer <token>
Accept: text/event-stream

HTTP/1.1 200 OK
Content-Type: text/event-stream
Cache-Control: no-cache
Connection: keep-alive

:heartbeat

event: PlayerJoinEvent
id: evt-001
data: {"eventType":"PlayerJoinEvent","timestamp":"2026-03-20T14:23:01.234Z","data":{"player":{"uuid":"...","name":"Steve","location":{"world":"world","x":0,"y":64,"z":0}}}}

event: BlockBreakEvent
id: evt-002
data: {"eventType":"BlockBreakEvent","timestamp":"2026-03-20T14:23:05.789Z","data":{"player":"Steve","block":{"material":"STONE","location":{"world":"world","x":10,"y":65,"z":-5}}}}

event: catalog.updated
id: evt-003
data: {"catalogVersion":43,"addedCapabilities":1,"removedCapabilities":0}

:heartbeat
```

**SSE advantages over WebSocket for this use case:**
- Standard HTTP — works through every proxy, CDN, and firewall.
- Automatic reconnection built into the browser/client `EventSource` spec.
- One-directional (server → client) which is exactly what event push needs; the agent uses normal REST calls for commands.
- No special client libraries needed — a simple HTTP GET with streaming response.

### 11.5 In-Game Admin Commands

```
/mcptool status          — Show plugin status, connected agents, capability count
/mcptool reload          — Reload config, re-scan capabilities
/mcptool safemode <on|off> — Toggle safe mode
/mcptool catalog [filter] — Print capability count / dump to file
/mcptool tokens list     — List configured agent tokens
/mcptool tokens revoke <id> — Revoke an agent token (disconnects agent)
/mcptool audit [agent] [limit] — Show recent audit entries
/mcptool rollback list   — List snapshots
/mcptool rollback restore <id> — Restore a snapshot
```

---

## 12. API Discovery Approach

### 12.1 Discovery Strategy Priority

| Priority | Scanner | What It Finds | Reliability |
|----------|---------|---------------|-------------|
| 1 (highest) | `CommandMapScanner` | All registered server commands (vanilla + plugins) | ★★★★★ |
| 2 | `AnnotationScanner` | Methods annotated with `@McpExposed`, `@McpCommand`, `@McpAction`, `@McpQuery` | ★★★★★ |
| 3 | `ServiceScanner` | Services registered in `ServicesManager` | ★★★★☆ |
| 4 | `EventListenerScanner` | All registered `Listener` classes and their `@EventHandler` methods | ★★★★☆ |
| 5 | `AdapterManager` | Known third-party hooks via typed adapters | ★★★★☆ |
| 6 (lowest) | `ReflectionFallbackScanner` | Public methods on plugin main classes and known packages | ★★★☆☆ |

### 12.2 CommandMap Scanner

```java
public class CommandMapScanner implements DiscoveryScanner {

    @Override
    public CompletableFuture<List<Capability>> scan(ScanContext ctx) {
        return CompletableFuture.supplyAsync(() -> {
            List<Capability> result = new ArrayList<>();

            // 1. Get the server's CommandMap via reflection (Bukkit doesn't expose it directly)
            CommandMap commandMap = ReflectionUtil.getCommandMap(Bukkit.getServer());
            // Fallback: Bukkit.getServer().getCommandMap() on Paper

            // 2. Iterate all known commands
            for (Command cmd : commandMap.getKnownCommands().values()) {
                // Skip aliases (same command object, different key)
                if (!cmd.getName().equalsIgnoreCase(cmd.getLabel())) continue;

                String source = "minecraft";
                if (cmd instanceof PluginCommand pc) {
                    source = pc.getPlugin().getName();
                }

                // 3. Build capability
                Capability cap = new Capability(
                    source.toLowerCase() + ":command:" + cmd.getName(),
                    cmd.getName(),
                    cmd.getDescription(),
                    CapabilityType.COMMAND,
                    source,
                    parseUsageToParams(cmd.getUsage()),
                    CapabilityResult.TEXT,
                    cmd.getPermission(),
                    Set.of("command"),
                    false,
                    true // commands must run on main thread
                );
                result.add(cap);
            }
            return result;
        });
    }
}
```

### 12.3 Annotation Scanner

Scans for `mcp-ai-tooling` annotations in loaded plugin JARs.

```java
// Annotations provided by the plugin's API artifact:
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface McpExposed {
    String value() default "";           // Optional category
    String description() default "";
}

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface McpCommand {
    String name() default "";            // Override method name
    String description() default "";
    String permission() default "";
    boolean readOnly() default false;
}

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface McpAction {
    String name() default "";
    String description() default "";
    String permission() default "";
}

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface McpQuery {
    String name() default "";
    String description() default "";
    String permission() default "";
}
```

**Scanner implementation** uses ClassGraph or manual JAR scanning:
1. For each loaded plugin, get its `File` (JAR) via `Plugin.getClass().getProtectionDomain()`.
2. Scan for classes with `@McpExposed` annotation.
3. Within those classes, find methods with `@McpCommand`, `@McpAction`, `@McpQuery`.
4. Use reflection to build `CapabilityParam` descriptors from method parameter names and types.
5. Java 17 `java.lang.reflect.Parameter.getName()` works if compiled with `-parameters` flag; otherwise fall back to `arg0`, `arg1` with type info.

### 12.4 Service Scanner

```java
// Iterate all registered services
for (Class<?> serviceClass : Bukkit.getServicesManager().getKnownServices()) {
    RegisteredServiceProvider<?> provider =
        Bukkit.getServicesManager().getRegistration(serviceClass);
    if (provider == null) continue;

    // Expose public methods of the service interface
    for (Method m : serviceClass.getMethods()) {
        if (m.getDeclaringClass() == Object.class) continue;
        // Build capability from method signature
    }
}
```

### 12.5 Event Listener Scanner

```java
// For each plugin, get registered listeners
for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) {
    List<RegisteredListener> listeners =
        HandlerList.getRegisteredListeners(plugin);

    Set<Class<? extends Event>> eventTypes = new HashSet<>();
    for (RegisteredListener rl : listeners) {
        // Use reflection to find @EventHandler methods and their event parameter types
        for (Method m : rl.getListener().getClass().getMethods()) {
            if (m.isAnnotationPresent(EventHandler.class) && m.getParameterCount() == 1) {
                Class<?> eventType = m.getParameterTypes()[0];
                if (Event.class.isAssignableFrom(eventType)) {
                    eventTypes.add((Class<? extends Event>) eventType);
                }
            }
        }
    }

    // Each unique event type becomes a subscribable EVENT capability
    for (Class<? extends Event> et : eventTypes) {
        // Build EVENT capability with event class fields as the schema
    }
}
```

### 12.6 Third-Party Hook Adapters

Each adapter follows the **Adapter Pattern**:

```java
public class VaultAdapter implements PluginAdapter {
    private Object economy;  // net.milkbowl.vault.economy.Economy (loaded via reflection)

    @Override
    public boolean isAvailable() {
        return Bukkit.getPluginManager().isPluginEnabled("Vault")
            && resolveEconomy();
    }

    private boolean resolveEconomy() {
        try {
            // Use ServicesManager to get the Economy provider
            RegisteredServiceProvider<?> rsp = Bukkit.getServicesManager()
                .getRegistration(Class.forName("net.milkbowl.vault.economy.Economy"));
            if (rsp != null) {
                this.economy = rsp.getProvider();
                return true;
            }
        } catch (ClassNotFoundException e) {
            // Vault not on classpath — OK, soft-depend
        }
        return false;
    }

    @Override
    public List<Capability> discoverCapabilities() {
        return List.of(
            // vault:economy:balance, vault:economy:deposit, vault:economy:withdraw, etc.
        );
    }

    @Override
    public CompletableFuture<ExecutionResult> execute(String actionName, Map<String, Object> params, ExecutionContext ctx) {
        // Reflective invocation of Economy methods
    }
}
```

### 12.7 Reflection Fallback Scanner

For plugins that don't use annotations and aren't covered by a typed adapter:

1. Load the plugin's main class.
2. Enumerate all `public` methods that aren't from `JavaPlugin` or `Object`.
3. Generate descriptive capabilities with parameter type info.
4. Mark as `confidence: LOW` in the catalog so agents know these are best-effort.

**Disabled by default** (`config.yml`: `reflection-fallback.enabled: false`) because it can produce noisy, low-quality capabilities.

---

## 13. Security & Sandbox

### 13.1 Security Architecture

```
┌──────────────────────────────────────────────────────┐
│                   Request Pipeline                    │
│                                                      │
│  ┌──────────┐  ┌──────────┐  ┌──────────┐  ┌─────┐ │
│  │  AuthN   │─▶│  AuthZ   │─▶│  Rate    │─▶│Safe │ │
│  │  Token   │  │  Perms   │  │  Limit   │  │Mode │ │
│  │  Check   │  │  + ACL   │  │  Check   │  │Guard│ │
│  └──────────┘  └──────────┘  └──────────┘  └─────┘ │
│       │              │             │           │     │
│       ▼              ▼             ▼           ▼     │
│   401 Unauth    403 Forbidden  429 Limited  503 Safe │
│                                                      │
│   ALL PASS ──▶ ExecutionGateway                      │
└──────────────────────────────────────────────────────┘
```

### 13.2 Authentication (AuthN)

- **Token-based**: Each agent has a pre-shared bearer token defined in `config.yml`.
- Tokens are stored as SHA-256 hashes in the config file; raw tokens are never persisted.
- On connection, the token is validated. Invalid tokens immediately close the connection.
- Future: support for JWT with expiry, or integration with an external OAuth2 provider.

### 13.3 Authorization (AuthZ)

#### Permission Nodes

```
mcp.admin               — Full admin access (in-game commands)
mcp.catalog.list        — View capability catalog
mcp.catalog.describe    — View capability details
mcp.command.execute     — Execute server commands
mcp.command.execute.<command>  — Execute a specific command
mcp.query.*             — All read-only queries
mcp.query.world         — Query world state
mcp.query.players       — Query player data
mcp.query.entities      — Query entity data
mcp.mutate.*            — All mutations
mcp.mutate.blocks       — Place/remove blocks
mcp.mutate.entities     — Spawn/modify/remove entities
mcp.mutate.players      — Modify player state
mcp.event.subscribe     — Subscribe to events
mcp.task.schedule       — Schedule tasks
mcp.adapter.*           — All adapter actions
mcp.adapter.vault       — Vault adapter actions
mcp.adapter.worldguard  — WorldGuard adapter actions
mcp.rollback.*          — Rollback operations
mcp.audit.query         — Query audit log
```

#### Per-Agent ACL

Each token in `config.yml` has a `permissions` list (supports wildcards). The `PermissionEngine` checks:

1. Is the agent's token valid? (AuthN)
2. Does the agent's permission set include the required permission for this capability? (AuthZ)
3. Is the specific command/action on the blacklist? (Command Filter)

#### Command Filter

- **Blacklist mode** (default): Commands in `security.command-filter.blacklist` are always denied (e.g., `stop`, `op`, `ban`).
- **Whitelist mode** (optional): If `security.command-filter.whitelist` is non-empty, ONLY those commands are allowed.

### 13.4 Rate Limiting

- **Token-bucket algorithm** per agent.
- Configurable requests-per-second per token (`config.yml`: `rate-limit: 100`).
- Burst allowance = 2x rate limit.
- Returns HTTP `429 Too Many Requests` with a `Retry-After` header when exceeded.

### 13.5 Safe Mode

- Global toggle: `security.safe-mode.enabled: true/false`.
- Also togglable at runtime: `/mcptool safemode on`.
- When enabled:
  - All `COMMAND`, `ACTION`, and mutation endpoints return HTTP `409 Conflict` with error code `SAFE_MODE`.
  - Only `QUERY` and `EVENT` types are allowed.
  - Protects the world from unintended AI-driven changes.
- **Admin override**: Agents with `mcp.admin` permission can bypass safe mode (configurable).

### 13.6 Additional Safety Checks

| Check | Description |
|-------|-------------|
| **Region protection** | If WorldGuard adapter is active, block mutations in protected regions (unless agent has bypass permission). |
| **Player consent** | Mutations affecting online players can optionally require player consent (configurable). |
| **Block count limits** | Single mutation request capped at `max-blocks-per-request` (default: 1000). |
| **Entity count limits** | Single spawn request capped at `max-entities-per-request` (default: 50). |
| **Coordinate bounds** | Mutations outside configured world borders are rejected. |
| **Dangerous item filter** | Spawning TNT, withers, etc. requires explicit `mcp.mutate.dangerous` permission. |

---

## 14. Persistence

### 14.1 Configuration (YAML)

- Loaded via Bukkit's `FileConfiguration`.
- Supports hot reload via `/mcptool reload`.
- Schema documented in [Section 9.4](#94-configuration-format-configyml).

### 14.2 Database (SQLite / MySQL)

- **Default**: SQLite file at `plugins/mcp-ai-tooling/data/mcp-ai-tooling.db`.
- **Optional**: MySQL for multi-server deployments.
- Connection pooling via HikariCP (shaded into plugin JAR).
- Schema managed by `MigrationRunner` (sequential `.sql` migration files in `resources/migrations/`).

#### Tables

```sql
-- Audit log
CREATE TABLE mcp_audit (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    timestamp   TEXT NOT NULL,              -- ISO-8601
    agent_id    TEXT NOT NULL,
    request_id  TEXT NOT NULL,              -- UUID
    capability  TEXT NOT NULL,
    action_type TEXT NOT NULL,              -- COMMAND, QUERY, MUTATION, EVENT_SUB
    parameters  TEXT,                       -- JSON
    result      TEXT NOT NULL,              -- SUCCESS, FAILURE, DENIED, RATE_LIMITED
    duration_ms INTEGER,
    side_effects TEXT,                      -- JSON
    error_msg   TEXT
);

CREATE INDEX idx_audit_agent ON mcp_audit(agent_id);
CREATE INDEX idx_audit_timestamp ON mcp_audit(timestamp);

-- Rollback snapshots
CREATE TABLE mcp_snapshots (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    timestamp   TEXT NOT NULL,
    agent_id    TEXT NOT NULL,
    request_id  TEXT NOT NULL,
    world       TEXT NOT NULL,
    region      TEXT NOT NULL,              -- JSON: {min: {x,y,z}, max: {x,y,z}}
    block_data  BLOB NOT NULL,             -- Compressed snapshot data
    entity_data TEXT,                      -- JSON array of entity states
    restored    INTEGER DEFAULT 0           -- 1 if already restored
);

CREATE INDEX idx_snapshot_timestamp ON mcp_snapshots(timestamp);

-- Agent sessions (for tracking connected agents)
CREATE TABLE mcp_sessions (
    id          TEXT PRIMARY KEY,           -- Session UUID
    agent_id    TEXT NOT NULL,
    connected   TEXT NOT NULL,              -- ISO-8601
    disconnected TEXT,                      -- NULL if still connected
    transport   TEXT NOT NULL,              -- REST, SSE, INPROCESS
    requests    INTEGER DEFAULT 0
);
```

### 14.3 Async I/O

All database operations are performed asynchronously:
- `AuditLogger` batches writes (flush every 1 second or every 100 entries).
- `SnapshotManager` compresses block data off-main-thread before writing.
- Never block the Bukkit main thread for any persistence operation.

---

## 15. Error Handling & Recovery

### 15.1 Error Code Catalog

| Code | Name | HTTP Status | Description |
|------|------|-------------|-------------|
| `PARSE_ERROR` | Parse error | 400 | Invalid JSON body |
| `INVALID_REQUEST` | Invalid request | 400 | Missing required fields |
| `NOT_FOUND` | Not found | 404 | Unknown endpoint or resource |
| `INVALID_PARAMS` | Invalid params | 400 | Parameter validation failure |
| `INTERNAL_ERROR` | Internal error | 500 | Unexpected server error |
| `PERMISSION_DENIED` | Permission denied | 403 | AuthZ failure |
| `AUTH_FAILED` | Authentication failed | 401 | Invalid or missing token |
| `CAPABILITY_NOT_FOUND` | Capability not found | 404 | Referenced capability ID not in catalog |
| `EXECUTION_FAILED` | Execution failed | 500 | Action threw an exception |
| `TIMEOUT` | Timeout | 504 | Action did not complete within timeout |
| `WORLD_ERROR` | World error | 422 | World not loaded, chunk not loaded, etc. |
| `RATE_LIMITED` | Rate limited | 429 | Token bucket exhausted |
| `SAFE_MODE` | Safe mode active | 409 | Mutation blocked by safe mode |
| `COMMAND_BLACKLISTED` | Command blacklisted | 409 | Command is on the blacklist |
| `ADAPTER_UNAVAILABLE` | Adapter unavailable | 502 | Third-party plugin not loaded |
| `ROLLBACK_FAILED` | Rollback failed | 500 | Snapshot not found or restore error |

### 15.2 Transaction-Like Rollback

For `world.mutate.blocks` and `world.mutate.entities`:

1. **Before mutation**: `SnapshotManager.capture(region)` — captures all block states and entity states in the target region.
2. **Apply mutation**: Execute the block/entity changes on the main thread.
3. **On success**: Snapshot is stored in DB for later rollback.
4. **On failure**: Automatic rollback — restore the snapshot immediately.

```java
public CompletableFuture<ExecutionResult> executeMutation(MutationRequest req, ExecutionContext ctx) {
    return mainThread.runOnMain(() -> {
        // 1. Capture snapshot
        WorldSnapshot snapshot = snapshotManager.capture(req.world(), req.region());

        try {
            // 2. Apply changes
            applyBlockChanges(req.changes());

            // 3. Persist snapshot (async)
            snapshotManager.saveAsync(snapshot, ctx);

            return ExecutionResult.success(/*...*/);
        } catch (Exception e) {
            // 4. Auto-rollback on failure
            snapshotManager.restore(snapshot);
            return ExecutionResult.failure("Mutation failed, rolled back: " + e.getMessage());
        }
    });
}
```

### 15.3 Fail-Safe Side Effect Cancellation

- Each `ExecutionResult` includes a `List<SideEffect>` describing what changed.
- Side effects are tracked in memory for the duration of the request.
- If the request is interrupted (connection drop, timeout), the gateway attempts to cancel pending side effects.
- For scheduled tasks, cancellation is straightforward via `BukkitTask.cancel()`.
- For already-applied world changes, the snapshot-based rollback is the recovery mechanism.

### 15.4 Fault Isolation

```
Third-party adapter call
     │
     ├──▶ try { adapter.execute(...) }
     │    catch (Throwable t) {
     │        // 1. Log full stack trace at WARN level
     │        // 2. Return ExecutionResult.failure(...)
     │        // 3. Increment adapter error counter
     │        // 4. If error rate > threshold, disable adapter temporarily
     │        //    (circuit breaker pattern, 30s cooldown)
     │    }
```

---

## 16. Test Plan

### 16.1 Unit Tests

| Component | Test Focus | Framework |
|-----------|-----------|-----------|
| `Capability`, `CapabilityParam`, `CapabilityResult` | Data model serialization/deserialization | JUnit 5 + AssertJ |
| `PermissionEngine` | Wildcard matching, blacklist/whitelist logic | JUnit 5 |
| `RateLimiter` | Token bucket behavior, burst, refill | JUnit 5 |
| `RequestHandler` | REST request routing, response envelope, error mapping | JUnit 5 |
| `ConfigManager` | YAML loading, defaults, validation | JUnit 5 |
| `ReflectionUtil` | Safe reflection, CommandMap access | JUnit 5 + Mockito |
| `CommandMapScanner` | Command parsing, usage-to-params conversion | JUnit 5 + MockBukkit |
| `AnnotationScanner` | Annotation discovery, method-to-capability mapping | JUnit 5 |
| `MainThreadDispatcher` | Future completion, thread detection | JUnit 5 + MockBukkit |

### 16.2 Integration Tests

| Test | Description | Environment |
|------|-------------|-------------|
| **Full Discovery** | Start a MockBukkit server with test plugins, verify catalog completeness | MockBukkit |
| **Command Execution** | Execute vanilla commands via the gateway, verify results | MockBukkit |
| **REST Flow** | HTTP client tests for all REST endpoints (CRUD, pagination, error codes) | MockBukkit + HTTP client |
| **SSE Flow** | Connect SSE client, subscribe to events, verify push delivery, reconnection | MockBukkit + HTTP client |
| **Adapter Integration** | Test each adapter with a mock of the target plugin API | MockBukkit + reflection mocks |
| **Safe Mode** | Enable safe mode, verify mutations blocked, queries allowed | MockBukkit |
| **Rate Limiting** | Exceed rate limit, verify 429 responses | JUnit 5 |
| **Rollback** | Mutate blocks, rollback, verify restored state | MockBukkit |
| **Hot Reload** | Reload config mid-session, verify no SSE disconnections | MockBukkit |
| **Dynamic Discovery** | Load a plugin after startup, verify catalog updates | MockBukkit |

### 16.3 Compatibility Matrix

| Server | Java | Status |
|--------|------|--------|
| Spigot 1.20.4 | 17 | Must pass |
| Paper 1.20.4 | 17 | Must pass |
| Paper 1.20.6 | 21 | Must pass |
| Paper 1.21 | 21 | Must pass |
| Paper 1.21.x (latest) | 21 | Must pass |
| Folia 1.20.4+ | 21 | Must pass (scheduler compat) |
| Spigot 1.19.4 | 17 | Best effort |

### 16.4 Load Tests

| Test | Target | Tool |
|------|--------|------|
| Catalog generation with 50 plugins | < 50 ms | JMH microbenchmark |
| 1000 concurrent `GET /api/v1/catalog` requests | < 200 ms p99 | Gatling / k6 |
| 100 concurrent `POST /api/v1/commands/execute` requests | < 500 ms p99 | Gatling / k6 |
| 10 concurrent SSE streams, 100 events/sec | < 50 ms push latency | k6 / custom SSE load test |
| Memory: 50 plugins, 10 agents, 30 min | < 20 MB overhead | VisualVM profiling |

### 16.5 Security Tests

| Test | Description |
|------|-------------|
| Invalid token | Verify 401 on bad token |
| Expired/revoked token | Verify 401 after revocation |
| Permission escalation | Agent tries action beyond its permissions → 403 |
| Command blacklist bypass | Agent tries blacklisted command → denied |
| Rate limit enforcement | Agent exceeds rate → 429 |
| Safe mode enforcement | Mutation during safe mode → 503 |
| SQL injection in audit params | Verify parameterized queries |
| Malformed JSON body | Verify graceful 400 error response |

---

## 17. Upgrade Strategy & Version Support

### 17.1 Server Version Compatibility

```java
public class VersionUtil {
    public static ServerVersion detect() {
        String version = Bukkit.getBukkitVersion();  // e.g., "1.21-R0.1-SNAPSHOT"
        // Parse major.minor.patch
        // Detect Paper vs Spigot vs Folia via class existence checks
    }

    public static boolean isPaper() {
        try { Class.forName("io.papermc.paper.event.player.AsyncChatEvent"); return true; }
        catch (ClassNotFoundException e) { return false; }
    }

    public static boolean isFolia() {
        try { Class.forName("io.papermc.paper.threadedregions.RegionizedServer"); return true; }
        catch (ClassNotFoundException e) { return false; }
    }
}
```

### 17.2 API Versioning

- REST API paths include version: `/api/v1/...`.
- Capability catalog includes `catalogVersion: int` (incremented on every rebuild).
- Breaking changes → increment API version (`/api/v2/...`), support both for 2 major releases.
- JSON schema for capabilities is versioned via `$schema` URI.
- OpenAPI 3.1 specification published at `/api/v1/openapi.json` for automatic client generation.

### 17.3 Plugin Version Migration

- Database schema migrations are sequential and forward-only.
- Config file migration: on load, detect missing keys and add defaults; log warnings for deprecated keys.
- Never delete user config entries; mark deprecated with comments.

### 17.4 Backward Compatibility with Mod APIs

- Adapters check for specific class/method existence via reflection before loading.
- If a mod API changes between versions, the adapter catches `NoSuchMethodError` and degrades gracefully.
- Adapters declare a `minVersion` / `maxVersion` range for the target plugin.

---

## 18. Daily Operational Concerns

### 18.1 Hot Reload

- `/mcptool reload` reloads config and re-scans capabilities without server restart.
- Active SSE streams are preserved (catalog update events are pushed automatically).
- Active in-flight REST requests complete before the new config takes effect.
- Transport binding changes (port numbers) require a server restart — logged as a warning.

### 18.2 Command Conflicts

- `mcp-ai-tooling` registers only one command: `/mcptool`.
- The `CommandMapScanner` reads the command map but never modifies it.
- If another plugin registers `/mcptool`, Bukkit's normal conflict resolution applies (namespace prefix: `/mcp-ai-tooling:mcptool`).

### 18.3 Thread Contexts

| Operation | Thread |
|-----------|--------|
| Network I/O (accept, read, write) | Javalin I/O threads |
| JSON parsing/serialization | Javalin I/O threads or shared executor pool |
| SSE event push | Javalin async handler thread pool |
| Security checks (token, perms, rate limit) | Javalin I/O threads (stateless, fast) |
| Bukkit API calls (command dispatch, world read/write, entity operations) | **Main thread only** (via `BukkitScheduler.runTask()`) |
| Discovery scanning (reflection, classpath scan) | Async executor pool |
| Database writes (audit, snapshots) | HikariCP async pool |
| Config file I/O | Async (except initial load on main thread during `onEnable`) |

**Critical rule**: Never call `Bukkit.getServer()`, `World.*`, `Entity.*`, `Player.*` from an async thread. Always dispatch to main thread first.

**Folia exception**: On Folia, use `RegionScheduler` for location-bound operations, `GlobalRegionScheduler` for non-location-bound operations. `FoliaCompat` detects and abstracts this.

### 18.4 Logging

- Uses Bukkit's built-in `java.util.logging.Logger` (via `getLogger()`).
- Log levels:
  - `INFO`: Startup/shutdown, capability count, agent connect/disconnect.
  - `WARNING`: Adapter errors, config issues, rate limit hits.
  - `SEVERE`: Unrecoverable errors (DB connection failure, transport bind failure).
  - `FINE`/`FINER`: Debug-level discovery details, request/response payloads (enabled via `config.yml: general.debug: true`).

### 18.5 Monitoring & Health

- `server.status` endpoint returns TPS, player count, capability count, connected agents, uptime.
- Adapter health: each adapter exposes `isAvailable()` and error count.
- Consider exposing Prometheus metrics endpoint (optional, future).

---

## 19. Documentation & Usage Examples

### 19.1 Agent Integration Example

#### Discover capabilities:
```bash
# Request
curl -H "Authorization: Bearer <token>" \
  "http://localhost:8190/api/v1/catalog?type=COMMAND&page=0&pageSize=50"
```
```json
// Response  200 OK
{
  "success": true,
  "data": {
    "capabilities": [
      {
        "id": "minecraft:command:weather",
        "name": "weather",
        "description": "Sets the weather",
        "type": "COMMAND",
        "sourcePlugin": "minecraft",
        "parameters": [
          {"name": "type", "type": "string", "required": true, "description": "clear, rain, or thunder"},
          {"name": "duration", "type": "integer", "required": false, "description": "Duration in ticks"}
        ],
        "requiredPermission": "minecraft.command.weather",
        "readOnly": false,
        "requiresMainThread": true
      }
    ],
    "total": 87, "page": 0, "pageSize": 50
  },
  "meta": { "requestId": "...", "timestamp": "2026-03-20T14:23:01.234Z", "durationMs": 8 }
}
```

#### Execute a command:
```bash
# Request
curl -X POST -H "Authorization: Bearer <token>" \
  -H "Content-Type: application/json" \
  -d '{"command": "weather clear"}' \
  "http://localhost:8190/api/v1/commands/execute"
```
```json
// Response  200 OK
{
  "success": true,
  "data": {
    "message": "Set the weather to clear",
    "sideEffects": [{"type": "WEATHER_CHANGE", "world": "world", "from": "RAIN", "to": "CLEAR"}]
  },
  "meta": { "requestId": "...", "timestamp": "2026-03-20T14:23:02.100Z", "durationMs": 3 }
}
```

#### Query world state:
```bash
# Request
curl -X POST -H "Authorization: Bearer <token>" \
  -H "Content-Type: application/json" \
  -d '{
    "region": {"min": {"x": -100, "y": -64, "z": -100}, "max": {"x": 100, "y": 320, "z": 100}},
    "entityTypes": ["ZOMBIE", "SKELETON"],
    "limit": 50
  }' \
  "http://localhost:8190/api/v1/worlds/world/entities/query"
```
```json
// Response  200 OK
{
  "success": true,
  "data": {
    "entities": [
      {"uuid": "...", "type": "ZOMBIE", "location": {"world": "world", "x": 42.5, "y": 64.0, "z": -17.3}, "health": 20.0, "customName": null},
      {"uuid": "...", "type": "SKELETON", "location": {"world": "world", "x": -5.0, "y": 72.0, "z": 33.1}, "health": 20.0, "customName": null}
    ],
    "total": 2
  },
  "meta": { "requestId": "...", "timestamp": "2026-03-20T14:23:03.500Z", "durationMs": 15 }
}
```

#### Subscribe to events (SSE):
```bash
# Step 1: Subscribe to event types
curl -X POST -H "Authorization: Bearer <token>" \
  -H "Content-Type: application/json" \
  -d '{"eventTypes": ["PlayerJoinEvent", "BlockBreakEvent"]}' \
  "http://localhost:8190/api/v1/events/subscribe"
```
```json
// Response  201 Created
{
  "success": true,
  "data": { "subscriptionId": "sub-001", "eventTypes": ["PlayerJoinEvent", "BlockBreakEvent"] },
  "meta": { "requestId": "...", "timestamp": "2026-03-20T14:23:04.000Z", "durationMs": 1 }
}
```
```bash
# Step 2: Open SSE stream to receive events
curl -N -H "Authorization: Bearer <token>" \
  -H "Accept: text/event-stream" \
  "http://localhost:8190/api/v1/events/stream"
```
```
# SSE stream output:
event: PlayerJoinEvent
id: evt-001
data: {"eventType":"PlayerJoinEvent","timestamp":"2026-03-20T14:23:05.234Z","data":{"player":{"uuid":"...","name":"Steve","location":{"world":"world","x":0,"y":64,"z":0}}}}

event: catalog.updated
id: evt-002
data: {"catalogVersion":43,"addedCapabilities":1,"removedCapabilities":0}
```

#### Use a third-party adapter (Vault):
```bash
# Request
curl -X POST -H "Authorization: Bearer <token>" \
  -H "Content-Type: application/json" \
  -d '{"action": "economy:balance", "params": {"player": "Steve"}}' \
  "http://localhost:8190/api/v1/adapters/vault/invoke"
```
```json
// Response  200 OK
{
  "success": true,
  "data": {"player": "Steve", "balance": 1500.00, "currency": "dollars"},
  "meta": { "requestId": "...", "timestamp": "2026-03-20T14:23:06.000Z", "durationMs": 5 }
}
```

### 19.2 Java API Example (Plugin Developer)

```java
// In your plugin's onEnable():
RegisteredServiceProvider<McpToolingAPI> rsp =
    getServer().getServicesManager().getRegistration(McpToolingAPI.class);

if (rsp != null) {
    McpToolingAPI api = rsp.getProvider();

    // Register a custom capability
    Capability myCap = Capability.builder()
        .id("myplugin:custom:hello")
        .name("hello")
        .description("Says hello to a player")
        .type(CapabilityType.ACTION)
        .sourcePlugin("MyPlugin")
        .parameter("player", "string", true, "Player name")
        .permission("myplugin.hello")
        .build();

    api.registerCapability(myCap, (ctx, cap, params) -> {
        String playerName = (String) params.get("player");
        Player p = Bukkit.getPlayer(playerName);
        if (p != null) {
            p.sendMessage("Hello from the AI agent!");
            return CompletableFuture.completedFuture(ExecutionResult.success("Greeted " + playerName));
        }
        return CompletableFuture.completedFuture(ExecutionResult.failure("Player not found"));
    });
}
```

---

## 20. Risks & Mitigation

| # | Risk | Impact | Likelihood | Mitigation |
|---|------|--------|------------|------------|
| R1 | **Main thread blocking** — Accidental Bukkit API call from async thread causes `IllegalStateException` or data corruption. | High | Medium | `MainThreadDispatcher` enforces all Bukkit calls on main thread; static analysis rule in CI. |
| R2 | **Reflection breakage** — Server version update changes internal class names/fields (especially NMS/OBC). | Medium | High | Never use NMS/OBC directly; only use Bukkit API. `CommandMap` access via Paper's public API when available, with reflection fallback. |
| R3 | **Security breach** — AI agent executes destructive commands (e.g., `/stop`, `/op`). | Critical | Medium | Command blacklist (default includes `stop`, `op`, `ban`), safe mode, per-agent ACLs, audit log. |
| R4 | **Third-party plugin incompatibility** — Adapter calls fail due to API changes in target plugin. | Medium | Medium | Circuit breaker pattern; adapters degrade gracefully; version range checks. |
| R5 | **Performance degradation** — Discovery scan or heavy world queries slow down the server. | Medium | Low | All heavy work async; catalog cached (not rebuilt per-request); world queries paginated and bounded. |
| R6 | **Memory leak** — Event subscriptions or snapshots accumulate without cleanup. | Medium | Low | Max subscription limit per agent; snapshot retention policy; session cleanup on disconnect. |
| R7 | **Folia incompatibility** — Plugin assumes single main thread but Folia uses regionized threads. | Medium | Medium | `FoliaCompat` detects Folia and uses region-aware scheduling. Tested in compatibility matrix. |
| R8 | **Network exposure** — REST API accessible externally if misconfigured. | High | Medium | Default config binds to `127.0.0.1`; documentation warns about firewall rules; CORS configured per-origin. |
| R9 | **Agent misuse / infinite loop** — Agent issues rapid mutations causing server lag. | High | Medium | Rate limiting, per-agent request limits, `max-blocks-per-request`, server TPS monitoring with auto-throttle. |
| R10 | **Data loss on crash** — Audit log batch not flushed before server crash. | Low | Low | Flush audit batch every 1 second; DB WAL mode for SQLite; accept minor data loss window. |

---

## 21. Acceptance Criteria ("Done")

The HLD is considered **complete** when all of the following are met:

- [ ] **AC-01**: All 15 functional requirements (FR-01 through FR-15) are addressed with a clear design for each.
- [ ] **AC-02**: All 9 non-functional requirements (NFR-01 through NFR-09) have measurable targets and a design approach to meet them.
- [ ] **AC-03**: Architecture diagram shows all layers and their interactions.
- [ ] **AC-04**: Package structure covers every component mentioned in the architecture.
- [ ] **AC-05**: Core interfaces (`DiscoveryScanner`, `ActionExecutor`, `PluginAdapter`, `McpToolingAPI`) are fully specified with method signatures.
- [ ] **AC-06**: Data model covers capability catalog, world objects, command metadata, config format, audit entries, and DB schema.
- [ ] **AC-07**: Plugin lifecycle (`onEnable`, `onDisable`, reload) is fully specified with ordering guarantees.
- [ ] **AC-08**: API design includes REST endpoint catalog (≥ 30 endpoints), HTTP status code mapping, SSE event streaming, response envelope, and admin commands.
- [ ] **AC-09**: All 6 discovery strategies are detailed with code-level pseudocode.
- [ ] **AC-10**: Security model covers AuthN, AuthZ, rate limiting, safe mode, command filters, and safety checks.
- [ ] **AC-11**: Persistence design covers config, DB schema, async I/O, and migration strategy.
- [ ] **AC-12**: Error handling includes error code catalog, transaction rollback, fail-safe cancellation, and fault isolation.
- [ ] **AC-13**: Test plan covers unit, integration, compatibility matrix, load tests, and security tests.
- [ ] **AC-14**: Upgrade strategy covers server version compat, API versioning, DB migrations, and mod API backward compatibility.
- [ ] **AC-15**: Operational concerns cover hot reload, command conflicts, thread contexts, logging, and monitoring.
- [ ] **AC-16**: ≥ 4 usage examples (REST catalog query, REST command execution, SSE event subscription, Java API).
- [ ] **AC-17**: Risk register has ≥ 10 entries with mitigation strategies.
- [ ] **AC-18**: Document reviewed by stakeholder and iterated to 97 % confidence.

**Confidence assessment**: This draft addresses all 18 acceptance criteria. Iterative refinement with the user is expected to reach the 97 % confidence target. Areas most likely to need refinement: adapter priority for specific mod ecosystems, safe-mode override model details, and SSE event filtering granularity.

---

## 22. Open Questions / Follow-Ups

These questions should be resolved during iterative refinement:

### Discovery Strategy Prioritization
1. **Which discovery strategies should be prioritized for your server?** The default priority is CommandMap > Annotations > Services > Events > Adapters > Reflection. Should reflection fallback be enabled by default for maximum coverage, at the cost of noisier capabilities?
2. **Are there specific mods/plugins on your server** that need dedicated adapters beyond the 8 listed (Vault, LuckPerms, WorldGuard, WorldEdit, PlaceholderAPI, Essentials, Citizens, MythicMobs)?

### Safe Mode & Admin Override
3. **What safe-mode override model do you need?** Options:
   - (a) Safe mode blocks ALL agents, no exceptions.
   - (b) Agents with `mcp.admin` can bypass safe mode.
   - (c) Per-agent safe-mode exemption in config.
   - (d) Safe mode allows mutations but requires double-confirmation (agent must send `confirm: true`).
4. **Should safe mode be the default** for new installations?

### External Agent Connection
5. ~~**What is your primary agent connection type?**~~ **RESOLVED: REST HTTP is the primary transport.** SSE provides real-time push for event subscriptions. In-process Java API available for local plugins.
6. **Do you need TLS/SSL termination** built into the plugin, or will you use a reverse proxy (nginx, Caddy)?
7. **Do you need MCP (Model Context Protocol) standard compliance?** If so, the REST API should align with the MCP tool-call schema, and SSE with MCP's streaming format.

### Operational Model
8. **Multi-server support**: Do you need the capability catalog to be shared across multiple servers (e.g., via MySQL + Redis pub/sub)?
9. **Agent identity model**: Are bearer tokens sufficient, or do you need OAuth2 / API key rotation / JWT with expiry?
10. **Audit retention**: How long should audit logs be retained? Default is 30 days.

### Scope Clarification
11. **NMS access**: Should the plugin ever use NMS (net.minecraft.server) internals for deeper inspection, or strictly Bukkit API only?
12. **Scripting engine**: Should the plugin support an in-process scripting engine (e.g., GraalJS) for agents to upload and execute scripts?

---

## 23. Glossary

| Term | Definition |
|------|------------|
| **MCP** | Model Context Protocol — a standard for AI model ↔ tool interaction. |
| **Capability** | A single discoverable, invocable action or query exposed by the server. |
| **Capability Catalog** | The complete set of capabilities available on the server at a point in time. |
| **Agent** | An external AI system (LLM, orchestrator, bot) that connects to the plugin. |
| **Adapter** | A wrapper around a third-party plugin's API that normalizes it into the capability model. |
| **Discovery** | The process of scanning the server at runtime to find all available capabilities. |
| **Gateway** | The central dispatcher that routes action requests to the correct executor. |
| **Safe Mode** | A global toggle that blocks all mutating actions from agents. |
| **Snapshot** | A captured state of blocks/entities in a region, used for rollback. |
| **Main Thread** | The single Bukkit server thread where all Bukkit API calls must be made. |
| **Folia** | Paper fork that uses regionized multithreading instead of a single main thread. |
| **JSON-RPC** | A stateless, lightweight remote procedure call protocol using JSON. Used internally for MCP protocol compatibility if needed; REST is the primary transport. |
| **REST** | Representational State Transfer — the primary API style used by `mcp-ai-tooling`. Resources as URLs, HTTP verbs as actions, JSON payloads. |
| **SSE** | Server-Sent Events — a standard HTTP-based protocol for server-to-client push, used for real-time event streaming. |
| **Soft-depend** | A Bukkit plugin dependency that is optional — the plugin works without it. |
| **BukkitScheduler** | Bukkit's task scheduling API for running code on the main thread or asynchronously. |
| **CommandMap** | Bukkit's internal registry of all server commands. |
| **ServicesManager** | Bukkit's service locator for inter-plugin API discovery. |
| **HikariCP** | A high-performance JDBC connection pool library. |
| **Circuit Breaker** | A fault tolerance pattern that temporarily disables a failing component. |
| **Token Bucket** | A rate limiting algorithm that allows bursts up to a limit. |
| **ACL** | Access Control List — per-agent permission mapping. |
| **NMS** | `net.minecraft.server` — Minecraft's internal server code, not part of the public API. |
| **OBC** | `org.bukkit.craftbukkit` — CraftBukkit's internal implementation, not public API. |

---

*End of High-Level Design Document — `mcp-ai-tooling` v1.0.0-DRAFT*
