package com.mcpapi.tooling.execution.executor;

import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.api.capability.CapabilityType;
import com.mcpapi.tooling.execution.ExecutionContext;
import com.mcpapi.tooling.execution.ExecutionResult;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Interface for all action executors.
 */
public interface ActionExecutor {

    /**
     * Which capability types this executor handles.
     */
    Set<CapabilityType> supportedTypes();

    /**
     * Execute the capability.
     * MUST NOT block the calling thread for Bukkit API calls —
     * use MainThreadDispatcher internally.
     */
    CompletableFuture<ExecutionResult> execute(ExecutionContext ctx, Capability capability,
                                                Map<String, Object> params);
}
