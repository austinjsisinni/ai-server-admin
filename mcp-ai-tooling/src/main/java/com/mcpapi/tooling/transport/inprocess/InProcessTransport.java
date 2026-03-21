package com.mcpapi.tooling.transport.inprocess;

import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.discovery.registry.CapabilityRegistry;
import com.mcpapi.tooling.execution.ExecutionContext;
import com.mcpapi.tooling.execution.ExecutionGateway;
import com.mcpapi.tooling.execution.ExecutionResult;
import com.mcpapi.tooling.security.auth.AgentIdentity;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Direct Java API transport — bypasses HTTP, used by other plugins via McpToolingAPI.
 */
public class InProcessTransport {

    private final ExecutionGateway gateway;
    private final CapabilityRegistry registry;

    public InProcessTransport(ExecutionGateway gateway, CapabilityRegistry registry) {
        this.gateway = gateway;
        this.registry = registry;
    }

    /**
     * Execute a capability directly without going through HTTP.
     *
     * @param agent       the calling agent identity
     * @param capabilityId the capability to execute
     * @param params      execution parameters
     * @return future resolving to execution result
     */
    public CompletableFuture<ExecutionResult> execute(AgentIdentity agent,
                                                       String capabilityId,
                                                       Map<String, Object> params) {
        Optional<Capability> capOpt = registry.findById(capabilityId);
        if (capOpt.isEmpty()) {
            return CompletableFuture.completedFuture(
                    ExecutionResult.failure("Capability not found: " + capabilityId));
        }
        ExecutionContext ctx = ExecutionContext.of(agent);
        return gateway.execute(ctx, capOpt.get(), params);
    }
}
