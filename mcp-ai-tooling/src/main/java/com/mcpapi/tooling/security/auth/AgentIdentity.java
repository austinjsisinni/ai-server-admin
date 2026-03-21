package com.mcpapi.tooling.security.auth;

import java.util.Collections;
import java.util.List;

/**
 * Represents an authenticated AI agent identity.
 */
public final class AgentIdentity {

    private final String agentId;
    private final List<String> permissions;
    private final int rateLimit;

    public AgentIdentity(String agentId, List<String> permissions, int rateLimit) {
        this.agentId = agentId;
        this.permissions = Collections.unmodifiableList(permissions);
        this.rateLimit = rateLimit;
    }

    public String getAgentId() { return agentId; }
    public List<String> getPermissions() { return permissions; }
    public int getRateLimit() { return rateLimit; }

    @Override
    public String toString() {
        return "AgentIdentity{id='" + agentId + "'}";
    }
}
