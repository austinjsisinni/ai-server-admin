package com.mcpapi.tooling.security;

import com.mcpapi.tooling.persistence.ConfigManager;
import com.mcpapi.tooling.security.auth.AgentIdentity;
import com.mcpapi.tooling.security.auth.TokenAuthenticator;
import com.mcpapi.tooling.security.authz.AclManager;
import com.mcpapi.tooling.security.authz.PermissionEngine;
import com.mcpapi.tooling.security.authz.SafeModeGuard;
import com.mcpapi.tooling.security.ratelimit.RateLimiter;

import java.util.Optional;
import java.util.logging.Logger;

/**
 * Orchestrates all security checks: AuthN, AuthZ, rate limiting, safe mode.
 */
public class SecurityManager {

    private final TokenAuthenticator tokenAuthenticator;
    private final PermissionEngine permissionEngine;
    private final AclManager aclManager;
    private final SafeModeGuard safeModeGuard;
    private final RateLimiter rateLimiter;
    private final Logger logger;

    public SecurityManager(ConfigManager configManager, Logger logger) {
        this.logger = logger;
        this.tokenAuthenticator = new TokenAuthenticator(configManager, logger);
        this.permissionEngine = new PermissionEngine();
        this.aclManager = new AclManager(configManager);
        this.safeModeGuard = new SafeModeGuard(configManager, logger);
        this.rateLimiter = new RateLimiter();
    }

    public void reload(ConfigManager configManager) {
        tokenAuthenticator.reload(configManager);
        aclManager.reload(configManager);
        safeModeGuard.reload(configManager);
    }

    /** Result of a security check. */
    public enum SecurityResult {
        OK, AUTH_FAILED, PERMISSION_DENIED, RATE_LIMITED, SAFE_MODE, COMMAND_BLACKLISTED
    }

    /**
     * Authenticate a bearer token.
     */
    public Optional<AgentIdentity> authenticate(String bearerToken) {
        return tokenAuthenticator.authenticate(bearerToken);
    }

    /**
     * Check if the agent has the required permission.
     */
    public boolean hasPermission(AgentIdentity agent, String permission) {
        return permissionEngine.hasPermission(agent, permission);
    }

    /**
     * Check rate limit for agent.
     */
    public boolean checkRateLimit(AgentIdentity agent) {
        return rateLimiter.tryAcquire(agent);
    }

    /**
     * Check if a command is allowed by the command filter.
     */
    public boolean isCommandAllowed(String command) {
        return aclManager.isCommandAllowed(command);
    }

    /**
     * Check if safe mode would block this action.
     */
    public boolean isSafeModeBlocking(boolean isReadOnly) {
        return safeModeGuard.shouldBlock(isReadOnly);
    }

    /**
     * Full security pipeline check for a request.
     *
     * @param agent          the authenticated agent
     * @param permission     required permission
     * @param isReadOnly     whether the action is read-only
     * @param commandName    optional command name (null for non-commands)
     * @return security result
     */
    public SecurityResult check(AgentIdentity agent, String permission, boolean isReadOnly, String commandName) {
        if (!hasPermission(agent, permission)) return SecurityResult.PERMISSION_DENIED;
        if (!checkRateLimit(agent)) return SecurityResult.RATE_LIMITED;
        if (isSafeModeBlocking(isReadOnly)) return SecurityResult.SAFE_MODE;
        if (commandName != null && !isCommandAllowed(commandName)) return SecurityResult.COMMAND_BLACKLISTED;
        return SecurityResult.OK;
    }

    public SafeModeGuard getSafeModeGuard() { return safeModeGuard; }
    public TokenAuthenticator getTokenAuthenticator() { return tokenAuthenticator; }
    public AclManager getAclManager() { return aclManager; }
    public RateLimiter getRateLimiter() { return rateLimiter; }
}
