package com.mcpapi.tooling;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.logging.Logger;

import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import com.mcpapi.tooling.adapter.AdapterManager;
import com.mcpapi.tooling.agent.AgentServiceLauncher;
import com.mcpapi.tooling.api.McpToolingAPI;
import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.api.capability.CapabilityCatalog;
import com.mcpapi.tooling.command.McpToolCommand;
import com.mcpapi.tooling.discovery.DiscoveryEngine;
import com.mcpapi.tooling.discovery.registry.CapabilityRegistry;
import com.mcpapi.tooling.discovery.scanner.AnnotationScanner;
import com.mcpapi.tooling.discovery.scanner.CommandMapScanner;
import com.mcpapi.tooling.discovery.scanner.EventListenerScanner;
import com.mcpapi.tooling.discovery.scanner.ReflectionFallbackScanner;
import com.mcpapi.tooling.discovery.scanner.ServiceScanner;
import com.mcpapi.tooling.execution.ExecutionGateway;
import com.mcpapi.tooling.execution.ExecutionResult;
import com.mcpapi.tooling.execution.executor.AdapterExecutor;
import com.mcpapi.tooling.execution.executor.BukkitEventRelay;
import com.mcpapi.tooling.execution.executor.CommandExecutor;
import com.mcpapi.tooling.execution.executor.EventSubscriptionExecutor;
import com.mcpapi.tooling.execution.executor.TaskSchedulerExecutor;
import com.mcpapi.tooling.execution.executor.WorldMutationExecutor;
import com.mcpapi.tooling.execution.executor.WorldQueryExecutor;
import com.mcpapi.tooling.persistence.ConfigManager;
import com.mcpapi.tooling.persistence.audit.AuditLogger;
import com.mcpapi.tooling.persistence.rollback.SnapshotManager;
import com.mcpapi.tooling.security.SecurityManager;
import com.mcpapi.tooling.security.auth.AgentIdentity;
import com.mcpapi.tooling.security.authz.AclManager;
import com.mcpapi.tooling.security.authz.SafeModeGuard;
import com.mcpapi.tooling.transport.TransportManager;
import com.mcpapi.tooling.transport.inprocess.InProcessTransport;
import com.mcpapi.tooling.transport.sse.SseSessionManager;
import com.mcpapi.tooling.util.MainThreadDispatcher;

/**
 * Main entry point for mcp-ai-tooling.
 * Bootstraps all subsystems in dependency order and wires them together.
 */
public class McpAiToolingPlugin extends JavaPlugin {

    // Infrastructure
    private ConfigManager configManager;
    private AuditLogger auditLogger;
    private SnapshotManager snapshotManager;
    private SecurityManager securityManager;
    private MainThreadDispatcher mainThreadDispatcher;

    // Discovery
    private CapabilityRegistry capabilityRegistry;
    private AdapterManager adapterManager;
    private DiscoveryEngine discoveryEngine;

    // Execution
    private TaskSchedulerExecutor taskSchedulerExecutor;
    private ExecutionGateway executionGateway;

    // Transport
    private SseSessionManager sseSessionManager;
    private TransportManager transportManager;
    private InProcessTransport inProcessTransport;

    // Agent service
    private AgentServiceLauncher agentServiceLauncher;

    @Override
    public void onEnable() {
        Logger log = getLogger();
        log.info("=== mcp-ai-tooling enabling ===");

        try {
            // 1. Save default config and load ConfigManager
            configManager = new ConfigManager(this);
            configManager.load();

            // 2. Journal directory – written inside the default world folder
            //    so it travels with the world save and survives map resets.
            java.io.File journalDir = resolveJournalDir(configManager);

            // 3. Audit logger (in-memory; flushed to disk on shutdown)
            auditLogger = new AuditLogger(journalDir, log, configManager.isAuditEnabled());

            // 4. Snapshot manager (in-memory; flushed to disk on shutdown)
            snapshotManager = new SnapshotManager(
                    journalDir, log,
                    configManager.getMaxSnapshots(),
                    configManager.getMaxBlocksPerSnapshot()
            );

            // 5. Security
            securityManager = new SecurityManager(configManager, log);
            AclManager aclManager = securityManager.getAclManager();
            SafeModeGuard safeModeGuard = securityManager.getSafeModeGuard();

            // 6. Main thread dispatcher
            mainThreadDispatcher = new MainThreadDispatcher(this);

            // 7. Capability registry
            capabilityRegistry = new CapabilityRegistry(
                    log,
                    getServer().getVersion(),
                    getPluginMeta().getVersion()
            );

            // 8. Adapter manager
            adapterManager = new AdapterManager(this, log);

            // 9. Discovery engine
            discoveryEngine = new DiscoveryEngine(adapterManager, capabilityRegistry, log);

            // 10. Register discovery scanners
            discoveryEngine.registerScanner(new CommandMapScanner(
                    configManager.isScannerEnabled("commands"), log));
            discoveryEngine.registerScanner(new AnnotationScanner(
                    configManager.isScannerEnabled("annotations"), log));
            discoveryEngine.registerScanner(new ServiceScanner(
                    configManager.isScannerEnabled("services"), log));
            discoveryEngine.registerScanner(new EventListenerScanner(
                    configManager.isScannerEnabled("events"), log));
            discoveryEngine.registerScanner(new ReflectionFallbackScanner(
                    configManager.isScannerEnabled("reflection-fallback"), log));

            // 11. SSE session manager (created before event subscription executor)
            sseSessionManager = new SseSessionManager(log, configManager.getSseMaxConnections());

            // 12. Executors
            CommandExecutor commandExecutor = new CommandExecutor(mainThreadDispatcher, aclManager, log);
            WorldQueryExecutor worldQueryExecutor = new WorldQueryExecutor(mainThreadDispatcher, log);
            WorldMutationExecutor worldMutationExecutor = new WorldMutationExecutor(
                    mainThreadDispatcher, snapshotManager, log, configManager.getMaxBlocksPerRequest()
            );
            EventSubscriptionExecutor eventSubExecutor = new EventSubscriptionExecutor(
                    this, sseSessionManager, log
            );
            taskSchedulerExecutor = new TaskSchedulerExecutor(this, log);
            AdapterExecutor adapterExecutor = new AdapterExecutor(adapterManager);

            // 13. Bukkit event relay
            BukkitEventRelay eventRelay = new BukkitEventRelay(eventSubExecutor);
            getServer().getPluginManager().registerEvents(eventRelay, this);

            // 14. Execution gateway
            executionGateway = new ExecutionGateway(securityManager, auditLogger, log);
            executionGateway.registerExecutor(commandExecutor);
            executionGateway.registerExecutor(worldQueryExecutor);
            executionGateway.registerExecutor(worldMutationExecutor);
            executionGateway.registerExecutor(eventSubExecutor);
            executionGateway.registerExecutor(taskSchedulerExecutor);
            executionGateway.registerExecutor(adapterExecutor);

            // 15. In-process transport (API for other plugins)
            inProcessTransport = new InProcessTransport(executionGateway, capabilityRegistry);

            // 16. REST+SSE transport
            transportManager = new TransportManager(
                    configManager, securityManager, capabilityRegistry, executionGateway,
                    adapterManager, taskSchedulerExecutor, auditLogger, snapshotManager,
                    sseSessionManager, log
            );
            transportManager.start();

            // 17. Register /mcptool command
            McpToolingAPI apiImpl = buildApiImpl();
            McpToolCommand toolCommand = new McpToolCommand(
                    this, apiImpl, safeModeGuard, configManager, discoveryEngine
            );
            var cmd = getCommand("mcptool");
            if (cmd != null) {
                cmd.setExecutor(toolCommand);
                cmd.setTabCompleter(toolCommand);
            }

            // 18. Plugin lifecycle listener
            getServer().getPluginManager().registerEvents(
                    new PluginLifecycleListener(discoveryEngine, log), this
            );

            // 19. Register as API service
            getServer().getServicesManager().register(
                    McpToolingAPI.class, apiImpl, this, ServicePriority.Normal
            );

            // 20. Agent service launcher (created now, started after scan)
            agentServiceLauncher = new AgentServiceLauncher(
                    configManager, log,
                    getServer().getWorldContainer()
            );

            // 21. Trigger initial full scan after a short delay so the server
            //     has finished registering all Bukkit/Paper/vanilla commands.
            //     Once the scan completes, start the agent service so it can
            //     discover the full capability catalog on its first connect.
            getServer().getScheduler().runTaskLater(this, () ->
                discoveryEngine.fullScan().thenAccept(count -> {
                    log.info("[mcp-ai-tooling] Initial scan complete: " + count + " capabilities");

                    // 22. Start the agent service after endpoints + catalog are ready.
                    long extraDelay = configManager.getAgentServiceStartupDelayTicks();
                    if (extraDelay > 0) {
                        getServer().getScheduler().runTaskLater(this,
                                () -> agentServiceLauncher.start(), extraDelay);
                    } else {
                        agentServiceLauncher.start();
                    }
                }), 20L);  // 20 ticks = 1 second

            log.info("=== mcp-ai-tooling enabled on port " + configManager.getRestPort() + " ===");

        } catch (Exception e) {
            getLogger().severe("[mcp-ai-tooling] Fatal error during onEnable: " + e.getMessage());
            e.printStackTrace();
            getServer().getPluginManager().disablePlugin(this);
        }
    }

    @Override
    public void onDisable() {
        Logger log = getLogger();
        log.info("=== mcp-ai-tooling disabling ===");

        // 0. Stop agent service first so it sees the transport going away
        if (agentServiceLauncher != null) {
            try { agentServiceLauncher.stop(); } catch (Exception e) {
                log.warning("[mcp-ai-tooling] Agent service stop error: " + e.getMessage()); }
        }

        // 1. Stop HTTP transport first to reject new requests
        if (transportManager != null) {
            try { transportManager.stop(); } catch (Exception e) {
                log.warning("[mcp-ai-tooling] Transport stop error: " + e.getMessage()); }
        }

        // 2. Drain in-flight executions
        if (executionGateway != null) {
            try {
                executionGateway.drainAndShutdown(Duration.ofSeconds(5));
            } catch (Exception e) {
                log.warning("[mcp-ai-tooling] Gateway shutdown error: " + e.getMessage());
            }
        }

        // 3. Cancel all scheduled tasks
        if (taskSchedulerExecutor != null) taskSchedulerExecutor.cancelAll();

        // 4. Flush journal (audit + snapshots) to disk
        if (auditLogger != null) auditLogger.shutdown();
        if (snapshotManager != null) snapshotManager.shutdown();

        log.info("=== mcp-ai-tooling disabled ===");
    }

    /**
     * Build a {@link McpToolingAPI} implementation backed by internal components.
     * Must be called after all components are initialised.
     */
    private McpToolingAPI buildApiImpl() {
        McpAiToolingPlugin self = this;
        return new McpToolingAPI() {
            @Override
            public CapabilityCatalog getCatalog() {
                return capabilityRegistry.snapshot();
            }

            @Override
            public boolean registerCapability(Capability capability) {
                return capabilityRegistry.register(capability);
            }

            @Override
            public boolean unregisterCapability(String capabilityId) {
                return capabilityRegistry.unregister(capabilityId);
            }

            @Override
            public CompletableFuture<ExecutionResult> execute(AgentIdentity agent,
                                                               String capabilityId,
                                                               Map<String, Object> params) {
                return inProcessTransport.execute(agent, capabilityId, params);
            }

            @Override
            public void onCatalogChanged(Consumer<CapabilityCatalog> listener) {
                // Register as a Bukkit event handler for CapabilitiesChangedEvent
                getServer().getPluginManager().registerEvents(
                        new org.bukkit.event.Listener() {
                            @org.bukkit.event.EventHandler
                            public void on(com.mcpapi.tooling.api.event.CapabilitiesChangedEvent e) {
                                listener.accept(e.getCatalog());
                            }
                        }, self
                );
            }

            @Override
            public CompletableFuture<Integer> rescan() {
                return discoveryEngine.fullScan();
            }

            @Override
            public String getVersion() {
                return self.getPluginMeta().getVersion();
            }
        };
    }

    /**
     * Resolves the journal directory.  Journal files are written into
     * {@code <worldContainer>/<journalWorldName>/mcp-journal/} so they live
     * alongside the world save data and are preserved across plugin updates.
     * Falls back to the plugin data folder if no world is found.
     */
    private java.io.File resolveJournalDir(ConfigManager cfg) {
        String worldName = cfg.getJournalWorldName();
        org.bukkit.World w = getServer().getWorld(worldName);
        if (w != null) {
            return new java.io.File(w.getWorldFolder(), "mcp-journal");
        }
        // Fallback: use a sub-folder of the plugin data folder
        getLogger().warning("[mcp-ai-tooling] Journal world '" + worldName
                + "' not found – writing journal to plugin data folder.");
        return new java.io.File(getDataFolder(), "journal");
    }
}
