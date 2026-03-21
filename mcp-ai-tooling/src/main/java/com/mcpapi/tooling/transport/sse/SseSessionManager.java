package com.mcpapi.tooling.transport.sse;

import com.mcpapi.tooling.util.JsonUtil;
import io.javalin.http.sse.SseClient;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Logger;

/**
 * Manages all active SSE connections and broadcasts events.
 */
public class SseSessionManager {

    private final Logger logger;
    private final int maxConnections;
    private final List<SseClient> clients = new CopyOnWriteArrayList<>();
    // clientId -> agentId
    private final Map<String, String> clientAgents = new ConcurrentHashMap<>();

    public SseSessionManager(Logger logger, int maxConnections) {
        this.logger = logger;
        this.maxConnections = maxConnections;
    }

    /**
     * Register a new SSE client connection.
     */
    public boolean addClient(SseClient client, String agentId) {
        if (clients.size() >= maxConnections) {
            logger.warning("[mcp-ai-tooling] SSE max connections reached (" + maxConnections + "), rejecting.");
            return false;
        }
        clients.add(client);
        clientAgents.put(client.ctx().attribute("clientId") != null
                ? String.valueOf(client.ctx().attribute("clientId"))
                : UUID.randomUUID().toString(), agentId);
        logger.info("[mcp-ai-tooling] SSE client connected: " + agentId + " (total: " + clients.size() + ")");
        return true;
    }

    /**
     * Remove a disconnected client.
     */
    public void removeClient(SseClient client) {
        clients.remove(client);
    }

    /**
     * Broadcast a named event to all connected SSE clients.
     */
    public void broadcast(String eventName, Object data) {
        String json = JsonUtil.toJson(Map.of(
                "eventType", eventName,
                "timestamp", java.time.Instant.now().toString(),
                "data", data
        ));

        List<SseClient> toRemove = new ArrayList<>();
        for (SseClient client : clients) {
            try {
                client.sendEvent(eventName, json);
            } catch (Exception e) {
                toRemove.add(client);
            }
        }
        clients.removeAll(toRemove);
    }

    /**
     * Broadcast a catalog.updated notification.
     */
    public void broadcastCatalogUpdated(int catalogVersion, int added, int removed) {
        broadcast("catalog.updated", Map.of(
                "catalogVersion", catalogVersion,
                "addedCapabilities", added,
                "removedCapabilities", removed
        ));
    }

    /**
     * Send a heartbeat to all clients.
     */
    public void sendHeartbeat() {
        List<SseClient> toRemove = new ArrayList<>();
        for (SseClient client : clients) {
            try {
                client.sendComment("heartbeat");
            } catch (Exception e) {
                toRemove.add(client);
            }
        }
        clients.removeAll(toRemove);
    }

    public int getConnectionCount() {
        return clients.size();
    }

    public void disconnectAll() {
        for (SseClient client : clients) {
            try {
                client.close();
            } catch (Exception ignored) {}
        }
        clients.clear();
        clientAgents.clear();
    }
}
