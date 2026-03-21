package com.mcpapi.tooling.adapter;

import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.execution.ExecutionContext;
import com.mcpapi.tooling.execution.ExecutionResult;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Interface for plugin-specific adapters. Each adapter wraps
 * optional plugin integrations (Vault, LuckPerms, etc.).
 */
public interface PluginAdapter {

    /** Plugin name this adapter targets, e.g. "Vault" */
    String targetPlugin();

    /** Returns true if the target plugin is loaded and operational */
    boolean isAvailable();

    /** Discover capabilities exposed by the target plugin */
    List<Capability> discoverCapabilities();

    /** Execute a named action through this adapter */
    CompletableFuture<ExecutionResult> execute(String actionName,
                                                Map<String, Object> params,
                                                ExecutionContext ctx);
}
