# mcp-ai-tooling

A Paper/Spigot plugin that exposes your Minecraft server's capabilities to AI agents via the **Model Context Protocol (MCP)**.

---

## Features

- 🔍 **Auto-discovery** — commands, services, annotations, Bukkit events, and third-party plugin adapters
- 🌐 **REST API** — JSON over HTTP with Bearer-token authentication
- 📡 **SSE Events** — real-time event stream for AI agent subscriptions
- 🔒 **Security** — token-based auth, per-agent rate limiting, permission ACLs, safe-mode guard
- 🔄 **Rollback** — block-level world snapshot/restore
- 📋 **Audit log** — all agent actions persisted to SQLite/MySQL
- 🔌 **Adapters** — Vault, LuckPerms, WorldGuard, WorldEdit, PlaceholderAPI, Essentials, Citizens, MythicMobs
- ☕ **Java API** — other plugins can use `McpToolingAPI` in-process

---

## Requirements

| Requirement | Version |
|---|---|
| Java | 17+ |
| Paper / Spigot | 1.20.4 – 1.21.x |
| Build tool | Maven 3.8+ |

---

## Installation

1. Build the shaded jar:
   ```bash
   mvn clean package -DskipTests
   ```

2. Copy `target/mcp-ai-tooling-*.jar` to your server's `plugins/` folder.

3. Start the server. The plugin creates `plugins/mcp-ai-tooling/config.yml` automatically.

4. Add at least one API token to `config.yml`:
   ```yaml
   security:
     tokens:
       - token: "my-secret-token"
         agentId: "my-agent"
         permissions:
           - "mcp.*"
         rateLimit: 60
   ```

5. Reload the plugin with `/mcptool reload` or restart.

---

## Configuration

`plugins/mcp-ai-tooling/config.yml`

```yaml
# ── Transport ─────────────────────────────────────────────────
transport:
  rest:
    enabled: true
    host: "127.0.0.1"     # bind address (use 0.0.0.0 for external access)
    port: 8190

  sse:
    enabled: true
    max-connections: 20
    heartbeat-interval-seconds: 30

# ── Security ──────────────────────────────────────────────────
security:
  safe-mode:
    enabled: false          # when true, all world mutations are blocked

  tokens: []                # add token entries here

  command-blacklist:        # commands AI agents can never run
    - "op"
    - "deop"
    - "stop"

  max-blocks-per-request: 1000
  max-entities-per-request: 50

# ── Persistence ───────────────────────────────────────────────
persistence:
  type: "sqlite"            # or "mysql"
  sqlite:
    file: "data/mcp-ai-tooling.db"

  audit:
    enabled: true
    retention-days: 30

  rollback:
    enabled: true
    max-snapshots: 1000
    max-blocks-per-snapshot: 10000

# ── Discovery ─────────────────────────────────────────────────
discovery:
  scanners:
    commands:
      enabled: true
    annotations:
      enabled: true
    services:
      enabled: true
    events:
      enabled: true
    reflection-fallback:
      enabled: false        # disabled by default (noisy)
```

---

## REST API

All endpoints require `Authorization: Bearer <token>` unless noted.

### Health

```
GET /api/v1/ping           # no auth required
GET /api/v1/health
GET /api/v1/server/status
GET /api/v1/server/players
GET /api/v1/server/plugins
```

### Capability Catalog

```
GET  /api/v1/catalog
GET  /api/v1/catalog/search?q=weather&type=COMMAND&plugin=Essentials&page=0&size=20
GET  /api/v1/catalog/{id}
```

### Execute a Command

```bash
curl -s -X POST http://localhost:8190/api/v1/commands/execute \
  -H "Authorization: Bearer my-secret-token" \
  -H "Content-Type: application/json" \
  -d '{"capabilityId":"command.weather","params":{"command":"weather clear"}}'
```

### World Queries

```bash
# List worlds
curl -s http://localhost:8190/api/v1/world \
  -H "Authorization: Bearer my-secret-token"

# Get block at location
curl -s "http://localhost:8190/api/v1/world/block?world=world&x=0&y=64&z=0" \
  -H "Authorization: Bearer my-secret-token"
```

### World Mutations

```bash
# Set blocks
curl -s -X POST http://localhost:8190/api/v1/world/blocks/set \
  -H "Authorization: Bearer my-secret-token" \
  -H "Content-Type: application/json" \
  -d '{
    "world": "world",
    "agentId": "my-agent",
    "blocks": [{"x":0,"y":64,"z":0,"material":"STONE"}]
  }'
```

### Rollback / Snapshots

```bash
# List snapshots
curl -s http://localhost:8190/api/v1/rollback/snapshots?limit=10 \
  -H "Authorization: Bearer my-secret-token"

# Restore snapshot
curl -s -X POST http://localhost:8190/api/v1/rollback/snapshots/42/restore \
  -H "Authorization: Bearer my-secret-token"
```

### Adapters

```bash
# List all adapters
curl -s http://localhost:8190/api/v1/adapters \
  -H "Authorization: Bearer my-secret-token"

# Execute adapter action
curl -s -X POST http://localhost:8190/api/v1/adapters/vault/balance \
  -H "Authorization: Bearer my-secret-token" \
  -H "Content-Type: application/json" \
  -d '{"player":"Steve"}'
```

### SSE Event Stream

```bash
curl -s -N http://localhost:8190/api/v1/events \
  -H "Authorization: Bearer my-secret-token" \
  -H "Accept: text/event-stream"
```

### Audit Log

```bash
curl -s "http://localhost:8190/api/v1/audit?agent=my-agent&limit=50" \
  -H "Authorization: Bearer my-secret-token"
```

### Task Scheduler

```bash
# Schedule a repeating task
curl -s -X POST http://localhost:8190/api/v1/tasks/schedule \
  -H "Authorization: Bearer my-secret-token" \
  -H "Content-Type: application/json" \
  -d '{"command":"say Hello","delay_ticks":20,"period_ticks":200}'

# List active tasks
curl -s http://localhost:8190/api/v1/tasks \
  -H "Authorization: Bearer my-secret-token"

# Cancel a task
curl -s -X DELETE http://localhost:8190/api/v1/tasks/1 \
  -H "Authorization: Bearer my-secret-token"
```

---

## Java API for Other Plugins

```java
import com.mcpapi.tooling.api.McpToolingAPI;
import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;

RegisteredServiceProvider<McpToolingAPI> rsp =
    Bukkit.getServicesManager().getRegistration(McpToolingAPI.class);

if (rsp != null) {
    McpToolingAPI mcp = rsp.getProvider();

    // Get capability catalog
    var catalog = mcp.getCatalog();
    catalog.getCapabilities().forEach(c -> Bukkit.getLogger().info(c.getId()));

    // Execute a capability
    AgentIdentity agent = new AgentIdentity("my-plugin", List.of("mcp.*"), 60);
    mcp.execute(agent, "command.weather", Map.of("command", "weather clear"))
       .thenAccept(result -> {
           if (result.isSuccess()) { /* ... */ }
       });

    // Listen for catalog changes
    mcp.onCatalogChanged(newCatalog ->
        Bukkit.getLogger().info("Catalog updated: " + newCatalog.getCapabilities().size() + " caps")
    );
}
```

---

## Admin Commands

| Command | Description |
|---|---|
| `/mcptool status` | Show plugin status and capability count |
| `/mcptool reload` | Reload config.yml |
| `/mcptool safemode on\|off` | Toggle safe mode (blocks mutations) |
| `/mcptool catalog [list]` | Show catalog info; `list` prints first 20 |
| `/mcptool rescan` | Trigger full capability re-scan |
| `/mcptool version` | Show plugin version |

Permission node: `mcp.admin`

---

## Capability Annotations

Expose your own plugin's methods to AI agents:

```java
import com.mcpapi.tooling.api.annotation.McpExposed;
import com.mcpapi.tooling.api.annotation.McpAction;
import com.mcpapi.tooling.api.annotation.McpQuery;

@McpExposed
public class MyPlugin extends JavaPlugin {

    @McpQuery(name = "get_player_count", description = "Returns online player count")
    public int getPlayerCount() {
        return Bukkit.getOnlinePlayers().size();
    }

    @McpAction(name = "announce", description = "Broadcast a message")
    public void announce(String message) {
        Bukkit.broadcastMessage(message);
    }
}
```

---

## Building & Testing

```bash
# Full build
mvn clean package

# Run unit tests only
mvn test

# Build skipping tests
mvn clean package -DskipTests
```

---

## Architecture

```
McpAiToolingPlugin (onEnable)
├── ConfigManager + DatabaseManager + MigrationRunner
├── AuditLogger + SnapshotManager
├── SecurityManager (TokenAuthenticator, PermissionEngine, AclManager, SafeModeGuard, RateLimiter)
├── CapabilityRegistry
├── AdapterManager (8 built-in adapters)
├── DiscoveryEngine (5 scanners + adapters)
├── ExecutionGateway
│   ├── CommandExecutor
│   ├── WorldQueryExecutor + WorldMutationExecutor
│   ├── EventSubscriptionExecutor + BukkitEventRelay
│   ├── TaskSchedulerExecutor
│   └── AdapterExecutor
├── TransportManager
│   ├── RestTransport (Javalin, 8 controllers)
│   └── SseTransport (SSE session manager)
└── InProcessTransport (McpToolingAPI service)
```

---

## License

MIT
