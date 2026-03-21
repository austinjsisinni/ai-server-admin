package com.mcpapi.tooling.transport.sse;

import com.mcpapi.tooling.security.SecurityManager;
import com.mcpapi.tooling.security.auth.AgentIdentity;
import io.javalin.Javalin;
import io.javalin.http.sse.SseClient;

import java.util.Optional;
import java.util.concurrent.*;
import java.util.logging.Logger;

/**
 * Registers the SSE endpoint /api/v1/events on the Javalin server.
 * Streams server-sent events to connected agents.
 */
public class SseTransport {

    private final SseSessionManager sessionManager;
    private final SecurityManager securityManager;
    private final Logger logger;
    private ScheduledExecutorService heartbeatExecutor;
    private final long heartbeatIntervalMs;

    public SseTransport(SseSessionManager sessionManager,
                         SecurityManager securityManager,
                         Logger logger,
                         long heartbeatIntervalMs) {
        this.sessionManager = sessionManager;
        this.securityManager = securityManager;
        this.logger = logger;
        this.heartbeatIntervalMs = heartbeatIntervalMs;
    }

    public void registerRoutes(Javalin app) {
        app.sse("/api/v1/events", client -> {
            // Auth check
            String auth = client.ctx().header("Authorization");
            if (auth == null || !auth.startsWith("Bearer ")) {
                client.ctx().status(401);
                client.close();
                return;
            }
            Optional<AgentIdentity> identity = securityManager.authenticate(auth.substring(7));
            if (identity.isEmpty()) {
                client.ctx().status(401);
                client.close();
                return;
            }
            // Check SSE permission
            if (!securityManager.hasPermission(identity.get(), "mcp.event.subscribe")) {
                client.ctx().status(403);
                client.close();
                return;
            }

            sessionManager.addClient(client, identity.get().getAgentId());
            logger.info("[mcp-ai-tooling] SSE client connected: " + identity.get().getAgentId());

            client.onClose(() -> {
                sessionManager.removeClient(client);
                logger.info("[mcp-ai-tooling] SSE client disconnected: " + identity.get().getAgentId());
            });
        });
    }

    public void startHeartbeat() {
        heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "mcp-sse-heartbeat");
            t.setDaemon(true);
            return t;
        });
        heartbeatExecutor.scheduleAtFixedRate(() -> {
            try {
                sessionManager.sendHeartbeat();
            } catch (Exception e) {
                logger.fine("[mcp-ai-tooling] Heartbeat error: " + e.getMessage());
            }
        }, heartbeatIntervalMs, heartbeatIntervalMs, TimeUnit.MILLISECONDS);
    }

    public void shutdown() {
        if (heartbeatExecutor != null) {
            heartbeatExecutor.shutdown();
        }
        sessionManager.disconnectAll();
    }
}
