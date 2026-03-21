package com.mcpapi.tooling.execution.executor;

import com.mcpapi.tooling.adapter.AdapterManager;
import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.api.capability.CapabilityType;
import com.mcpapi.tooling.execution.ExecutionContext;
import com.mcpapi.tooling.execution.ExecutionResult;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Delegates execution to the AdapterManager for adapter-routed capabilities.
 */
public class AdapterExecutor implements ActionExecutor {

    private final AdapterManager adapterManager;

    public AdapterExecutor(AdapterManager adapterManager) {
        this.adapterManager = adapterManager;
    }

    @Override
    public Set<CapabilityType> supportedTypes() {
        // Adapters can expose QUERY, ACTION, or SERVICE capabilities
        return Set.of(CapabilityType.QUERY, CapabilityType.ACTION, CapabilityType.SERVICE);
    }

    @Override
    public CompletableFuture<ExecutionResult> execute(ExecutionContext ctx,
                                                       Capability capability,
                                                       Map<String, Object> params) {
        // Capability id must be "adapter.<plugin>.<action>"
        String id = capability.getId();
        if (!id.startsWith("adapter.")) {
            return CompletableFuture.completedFuture(
                    ExecutionResult.failure("AdapterExecutor: capability id does not start with 'adapter.': " + id));
        }
        return adapterManager.execute(id, params, ctx);
    }
}
