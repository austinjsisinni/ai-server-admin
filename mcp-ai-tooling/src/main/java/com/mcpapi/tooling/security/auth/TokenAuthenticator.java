package com.mcpapi.tooling.security.auth;

import com.mcpapi.tooling.persistence.ConfigManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.logging.Logger;

/**
 * Validates Bearer token authentication.
 * Tokens are stored as SHA-256 hashes in config.yml.
 */
public class TokenAuthenticator {

    private final Logger logger;
    // Map: tokenHash -> AgentIdentity
    private final Map<String, AgentIdentity> tokenMap = new HashMap<>();

    public TokenAuthenticator(ConfigManager configManager, Logger logger) {
        this.logger = logger;
        reload(configManager);
    }

    public void reload(ConfigManager configManager) {
        tokenMap.clear();
        List<Map<?, ?>> tokens = configManager.getConfig().getMapList("security.tokens");
        for (Map<?, ?> entry : tokens) {
            String id = String.valueOf(entry.get("id"));
            String tokenHash = String.valueOf(entry.get("token-hash"));
            int rateLimit = entry.containsKey("rate-limit")
                    ? Integer.parseInt(String.valueOf(entry.get("rate-limit"))) : 60;

            @SuppressWarnings("unchecked")
            List<String> permissions = entry.containsKey("permissions")
                    ? (List<String>) entry.get("permissions") : List.of("mcp.query.*");

            tokenMap.put(tokenHash.toLowerCase(), new AgentIdentity(id, permissions, rateLimit));
        }
        logger.info("[mcp-ai-tooling] Loaded " + tokenMap.size() + " agent token(s).");
    }

    /**
     * Authenticate a bearer token. Returns empty if invalid.
     */
    public Optional<AgentIdentity> authenticate(String bearerToken) {
        if (bearerToken == null || bearerToken.isBlank()) return Optional.empty();
        String hash = sha256(bearerToken);
        return Optional.ofNullable(tokenMap.get(hash));
    }

    /**
     * Revoke a token by agent ID. Returns true if found and removed.
     */
    public boolean revokeByAgentId(String agentId) {
        return tokenMap.entrySet().removeIf(e -> e.getValue().getAgentId().equals(agentId));
    }

    /**
     * List all agent identities.
     */
    public Collection<AgentIdentity> listAgents() {
        return Collections.unmodifiableCollection(tokenMap.values());
    }

    private String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 not available", e);
        }
    }

    /**
     * Utility: hash a raw token string (for admin use/documentation).
     */
    public static String hashToken(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 not available", e);
        }
    }
}
