<p align="center">
  <h1 align="center">AI Server Admin</h1>
  <p align="center">
    An autonomous AI agent that administers Minecraft servers through the Model Context Protocol.
  </p>
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue.svg" alt="MIT License"></a>
  <img src="https://img.shields.io/badge/java-17%2B-orange" alt="Java 17+">
  <img src="https://img.shields.io/badge/python-3.12%2B-blue" alt="Python 3.12+">
  <img src="https://img.shields.io/badge/minecraft-1.20.4--1.21.x-green" alt="Minecraft 1.20.4-1.21.x">
</p>

---

## Overview

**AI Server Admin** is a two-component system that brings autonomous, AI-powered administration to Minecraft servers:

| Component | Language | Description |
|-----------|----------|-------------|
| **[mcp-ai-tooling](mcp-ai-tooling/)** | Java 17+ | Paper/Spigot plugin — exposes server capabilities via a REST + SSE API |
| **[agent](agent/)** | Python 3.12+ | Autonomous AI agent — observes, reasons, and acts on the server in real time |

The plugin discovers every command, event, adapter, and service on the server and publishes them as a capability catalog. The agent connects to the plugin's API, subscribes to real-time events (player joins, chat, block breaks, TPS drops), and uses an LLM to decide when and how to intervene — from enforcing rules and moderating chat to recovering from lag spikes and rolling back grief.

## Architecture

```
┌──────────────────────────────────────────────────┐
│              Minecraft Server (Paper)             │
│  ┌────────────────────────────────────────────┐   │
│  │         mcp-ai-tooling (plugin)            │   │
│  │  Discovery · Execution · Audit · Rollback  │   │
│  │  REST :8190  ·  SSE /api/v1/events         │   │
│  └──────────────────┬─────────────────────────┘   │
└─────────────────────┼─────────────────────────────┘
                      │  HTTP + Bearer Token
┌─────────────────────┼─────────────────────────────┐
│     AI Agent        │                             │
│  ┌──────────────────▼─────────────────────────┐   │
│  │  Observe → Detect → Reason → Act → Verify  │   │
│  │  LLM Engine · Policy Engine · Trust Scores  │   │
│  │  Hot Memory · State Store · Skill Registry  │   │
│  └────────────────────────────────────────────┘   │
└───────────────────────────────────────────────────┘
```

## Features

- **Auto-discovery** — commands, services, annotations, events, and third-party plugin adapters
- **REST + SSE API** — full server control with real-time event streaming
- **Observe-Orient-Decide-Act loop** — continuous autonomous monitoring
- **Grief detection** — pattern-based and LLM-assisted grief identification
- **TPS analysis** — automatic lag detection and recovery actions
- **Policy engine** — configurable rules with escalation paths
- **Trust scoring** — per-player reputation tracking across sessions
- **Rollback** — block-level world snapshot and restore
- **Audit log** — every agent action is persisted and reviewable
- **Safe mode** — single toggle to make all mutations read-only
- **Adapter support** — Vault, LuckPerms, WorldGuard, WorldEdit, PlaceholderAPI, Essentials, Citizens, MythicMobs

## Quick Start

### Prerequisites

| Requirement | Version |
|-------------|---------|
| Java | 17+ |
| Python | 3.12+ |
| Minecraft Server | Paper or Spigot 1.20.4 – 1.21.x |
| Maven | 3.8+ (or use the included `mvnw` wrapper) |

### 1. Build and install the plugin

```bash
cd mcp-ai-tooling
./mvnw clean package -DskipTests
cp target/mcp-ai-tooling-*.jar /path/to/server/plugins/
```

Start your Minecraft server. The plugin creates `plugins/mcp-ai-tooling/config.yml` automatically.

Add an API token to the config:

```yaml
security:
  tokens:
    - id: "my-agent"
      token-hash: "<sha256 hash of your token>"
      permissions:
        - "mcp.*"
      rate-limit: 100
```

### 2. Install and configure the agent

```bash
cd agent
python -m venv .venv
source .venv/bin/activate   # Windows: .venv\Scripts\activate
pip install -e ".[dev]"
```

Copy and edit the agent config:

```bash
cp config/agent_config.yml config/agent_config.local.yml
# Edit agent_config.local.yml with your MCP base URL, token, and LLM API key
```

### 3. Start the agent

```bash
agent  # or: python -m src.main
```

The agent connects to the plugin, discovers all capabilities, opens an SSE stream, and begins its observe-reason-act loop.

## Project Structure

```
ai-server-admin/
├── mcp-ai-tooling/          # Java Paper/Spigot plugin
│   ├── src/main/java/       # Plugin source
│   ├── src/test/java/       # JUnit 5 tests
│   └── pom.xml
├── agent/                   # Python AI agent
│   ├── src/                 # Agent source
│   │   ├── act/             # Action execution & governance
│   │   ├── client/          # MCP HTTP client
│   │   ├── detect/          # Grief & anomaly detection
│   │   ├── events/          # Event bus
│   │   ├── loops/           # Observe, recovery, moderation loops
│   │   ├── memory/          # Hot memory, state store, trust scores
│   │   ├── observe/         # Metrics collection
│   │   ├── policy/          # Rules engine & escalation
│   │   ├── reason/          # LLM engine & context builder
│   │   └── verify/          # Action verification
│   ├── tests/               # pytest suite (85% coverage gate)
│   └── pyproject.toml
└── docs/                    # Design documents
    ├── AI-SERVER-ADMIN.md   # Full design specification
    ├── HLD.md               # High-level design
    ├── AGENT-PROMPT.md      # Agent system prompt
    ├── TASKS.md             # Implementation roadmap
    └── TEST-PLAN.md         # Test strategy
```

## Documentation

| Document | Description |
|----------|-------------|
| [Plugin README](mcp-ai-tooling/README.md) | REST API reference, configuration, installation |
| [Design Spec](docs/AI-SERVER-ADMIN.md) | Full architecture and design specification |
| [High-Level Design](docs/HLD.md) | System overview and component interactions |
| [Agent Prompt](docs/AGENT-PROMPT.md) | LLM system prompt and role definition |
| [Task Roadmap](docs/TASKS.md) | Implementation phases and dependencies |
| [Test Plan](docs/TEST-PLAN.md) | Testing strategy and coverage targets |

## Contributing

We welcome contributions! Please read our [Contributing Guide](CONTRIBUTING.md) before submitting a pull request.

## Security

If you discover a security vulnerability, please **do not** open a public issue. See our [Security Policy](SECURITY.md) for responsible disclosure instructions.

## License

This project is licensed under the [MIT License](LICENSE).
