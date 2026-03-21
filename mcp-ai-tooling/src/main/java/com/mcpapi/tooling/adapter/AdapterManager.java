package com.mcpapi.tooling.adapter;

import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.execution.ExecutionContext;
import com.mcpapi.tooling.execution.ExecutionResult;
import com.mcpapi.tooling.adapter.impl.*;
import com.mcpapi.tooling.adapter.generic.GenericReflectionAdapter;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * Manages all plugin adapters. Registers built-in adapters,
 * discovers capabilities from available ones, and routes execution.
 */
public class AdapterManager {

    private final List<PluginAdapter> adapters = new ArrayList<>();
    private final Logger logger;
    private final Plugin plugin;

    public AdapterManager(Plugin plugin, Logger logger) {
        this.plugin = plugin;
        this.logger = logger;
        registerBuiltins();
    }

    private void registerBuiltins() {
        adapters.add(new VaultAdapter());
        adapters.add(new LuckPermsAdapter());
        adapters.add(new WorldGuardAdapter());
        adapters.add(new WorldEditAdapter());
        adapters.add(new PlaceholderAPIAdapter());
        adapters.add(new EssentialsAdapter());
        adapters.add(new CitizensAdapter());
        adapters.add(new MythicMobsAdapter());
    }

    public void register(PluginAdapter adapter) {
        adapters.add(adapter);
    }

    /**
     * Discover all capabilities from all available adapters.
     */
    public List<Capability> discoverAll() {
        List<Capability> all = new ArrayList<>();
        for (PluginAdapter adapter : adapters) {
            if (!adapter.isAvailable()) continue;
            try {
                List<Capability> caps = adapter.discoverCapabilities();
                all.addAll(caps);
                logger.info("[mcp-ai-tooling] Adapter " + adapter.targetPlugin()
                        + " provided " + caps.size() + " capability(ies)");
            } catch (Exception e) {
                logger.warning("[mcp-ai-tooling] Adapter " + adapter.targetPlugin()
                        + " discovery failed: " + e.getMessage());
            }
        }
        return all;
    }

    /**
     * Route execution to the correct adapter for a given capability.
     * The capability id is expected to be "adapter.<plugin>.<action>".
     */
    public CompletableFuture<ExecutionResult> execute(String capabilityId,
                                                       Map<String, Object> params,
                                                       ExecutionContext ctx) {
        // Capability id format: "adapter.<pluginName>.<actionName>"
        String[] parts = capabilityId.split("\\.", 3);
        if (parts.length < 3) {
            return CompletableFuture.completedFuture(
                    ExecutionResult.failure("Invalid adapter capability id: " + capabilityId));
        }
        String pluginName = parts[1];
        String actionName = parts[2];

        for (PluginAdapter adapter : adapters) {
            if (adapter.targetPlugin().equalsIgnoreCase(pluginName) && adapter.isAvailable()) {
                return adapter.execute(actionName, params, ctx)
                        .exceptionally(t -> ExecutionResult.failure(
                                "Adapter " + pluginName + " error: " + t.getMessage()));
            }
        }
        return CompletableFuture.completedFuture(
                ExecutionResult.failure("No available adapter for plugin: " + pluginName));
    }

    public List<PluginAdapter> getAdapters() {
        return Collections.unmodifiableList(adapters);
    }

    public Optional<PluginAdapter> findByPlugin(String pluginName) {
        return adapters.stream()
                .filter(a -> a.targetPlugin().equalsIgnoreCase(pluginName))
                .findFirst();
    }

    public void shutdown() {
        adapters.clear();
    }
}
