package com.mcpapi.tooling.execution;

import com.mcpapi.tooling.security.auth.AgentIdentity;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Context passed to every execution — carries agent identity, request metadata.
 */
public record ExecutionContext(
        String requestId,
        AgentIdentity agent,
        Instant timestamp,
        Map<String, String> metadata
) {
    public static ExecutionContext of(AgentIdentity agent) {
        return new ExecutionContext(
                UUID.randomUUID().toString(),
                agent,
                Instant.now(),
                Map.of()
        );
    }

    public static ExecutionContext of(AgentIdentity agent, Map<String, String> metadata) {
        return new ExecutionContext(
                UUID.randomUUID().toString(),
                agent,
                Instant.now(),
                metadata
        );
    }
}
