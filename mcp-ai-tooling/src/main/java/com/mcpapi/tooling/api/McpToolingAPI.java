package com.mcpapi.tooling.api;

import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.api.capability.CapabilityCatalog;
import com.mcpapi.tooling.execution.ExecutionResult;
import com.mcpapi.tooling.security.auth.AgentIdentity;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Public Java API for other plugins to interact with mcp-ai-tooling.
 * Obtain via Bukkit.getServicesManager().getRegistration(McpToolingAPI.class).
 */
public interface McpToolingAPI {

    /**
     * Get the current capability catalog (immutable snapshot).
     */
    CapabilityCatalog getCatalog();

    /**
     * Register a custom capability.
     * @return true if registered (false if id already exists)
     */
    boolean registerCapability(Capability capability);

    /**
     * Unregister a capability by id.
     * @return true if it existed and was removed
     */
    boolean unregisterCapability(String capabilityId);

    /**
     * Execute a capability on behalf of an agent.
     *
     * @param agent        the executing agent identity
     * @param capabilityId capability to execute
     * @param params       parameters map
     * @return future result
     */
    CompletableFuture<ExecutionResult> execute(AgentIdentity agent,
                                                String capabilityId,
                                                Map<String, Object> params);

    /**
     * Register a listener called when the capability catalog changes.
     */
    void onCatalogChanged(Consumer<CapabilityCatalog> listener);

    /**
     * Trigger a full capability re-scan.
     */
    CompletableFuture<Integer> rescan();

    /**
     * Get the plugin version string.
     */
    String getVersion();
}
