# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added

#### Plugin (`mcp-ai-tooling`)
- Auto-discovery engine with 5 scanner types (commands, annotations, services, events, reflection).
- REST API with 50+ endpoints for server queries, command execution, world mutations, and adapter access.
- SSE real-time event streaming for AI agent subscriptions.
- Token-based authentication with per-agent rate limiting and permission ACLs.
- Block-level world snapshot and rollback system.
- Audit logging with configurable retention.
- Safe-mode guard for read-only operation.
- Adapter support for Vault, LuckPerms, WorldGuard, WorldEdit, PlaceholderAPI, Essentials, Citizens, and MythicMobs.
- In-process Java API (`McpToolingAPI`) for plugin-to-plugin integration.
- Agent service auto-launcher with configurable startup delay.

#### Agent (`agent`)
- Observe-Orient-Decide-Act loop with continuous server monitoring.
- MCP HTTP client with exponential backoff and connection health checks.
- Grief detection with pattern-based and LLM-assisted analysis.
- TPS anomaly detection with rolling window analysis.
- Policy engine with configurable rules and escalation paths.
- Trust scoring system with per-player reputation tracking.
- Hot memory and persistent state store for cross-session continuity.
- LLM engine integration for natural language reasoning.
- Feedback loop detection to prevent repetitive agent actions.
- Watchdog supervisor for loop health monitoring.
- Skill registry for extensible agent capabilities.
