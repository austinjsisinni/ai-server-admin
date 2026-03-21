package com.mcpapi.tooling.security.authz;

import com.mcpapi.tooling.security.auth.AgentIdentity;

import java.util.List;

/**
 * Evaluates whether an agent has a required permission.
 * Supports wildcard nodes (e.g., mcp.* grants mcp.command.execute).
 */
public class PermissionEngine {

    /**
     * Check if the agent's permissions include the required permission.
     *
     * @param agent      the authenticated agent
     * @param permission the required permission node (e.g., "mcp.command.execute.weather")
     * @return true if granted
     */
    public boolean hasPermission(AgentIdentity agent, String permission) {
        if (permission == null || permission.isBlank()) return true;
        List<String> grants = agent.getPermissions();

        for (String grant : grants) {
            if (matches(grant, permission)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Check if a granted node (possibly with wildcards) covers the required node.
     */
    private boolean matches(String grant, String required) {
        if (grant.equals(required)) return true;
        if (grant.equals("*")) return true;

        // Handle wildcard ending: mcp.* covers mcp.command.execute
        if (grant.endsWith(".*")) {
            String prefix = grant.substring(0, grant.length() - 2);
            return required.equals(prefix) || required.startsWith(prefix + ".");
        }

        return false;
    }
}
