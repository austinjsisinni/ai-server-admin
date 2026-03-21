package com.mcpapi.tooling.execution.executor;

import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.api.capability.CapabilityType;
import com.mcpapi.tooling.execution.ExecutionContext;
import com.mcpapi.tooling.execution.ExecutionResult;
import com.mcpapi.tooling.transport.sse.SseSessionManager;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Manages event subscriptions and relays Bukkit events to SSE clients.
 */
public class EventSubscriptionExecutor implements ActionExecutor {

    private final Plugin plugin;
    private final SseSessionManager sseSessionManager;
    private final Logger logger;
    // subscriptionId -> set of event type names
    private final Map<String, Set<String>> subscriptions = new ConcurrentHashMap<>();
    // agentId -> subscriptionIds
    private final Map<String, Set<String>> agentSubscriptions = new ConcurrentHashMap<>();

    private volatile BukkitEventRelay relay;

    public EventSubscriptionExecutor(Plugin plugin, SseSessionManager sseSessionManager, Logger logger) {
        this.plugin = plugin;
        this.sseSessionManager = sseSessionManager;
        this.logger = logger;
        initRelay();
    }

    @Override
    public Set<CapabilityType> supportedTypes() {
        return Set.of(CapabilityType.EVENT);
    }

    @Override
    public CompletableFuture<ExecutionResult> execute(ExecutionContext ctx, Capability capability,
                                                       Map<String, Object> params) {
        String action = (String) params.getOrDefault("action", "subscribe");

        return switch (action) {
            case "subscribe" -> subscribe(ctx, params);
            case "unsubscribe" -> unsubscribe(ctx, params);
            case "list" -> listSubscriptions(ctx);
            default -> CompletableFuture.completedFuture(
                    ExecutionResult.failure("Unknown event action: " + action));
        };
    }

    private CompletableFuture<ExecutionResult> subscribe(ExecutionContext ctx, Map<String, Object> params) {
        @SuppressWarnings("unchecked")
        List<String> eventTypes = (List<String>) params.get("eventTypes");
        if (eventTypes == null || eventTypes.isEmpty()) {
            return CompletableFuture.completedFuture(
                    ExecutionResult.failure("Missing required: eventTypes"));
        }

        String subId = "sub-" + UUID.randomUUID().toString().substring(0, 8);
        subscriptions.put(subId, new HashSet<>(eventTypes));
        agentSubscriptions.computeIfAbsent(ctx.agent().getAgentId(), k -> new HashSet<>()).add(subId);

        Map<String, Object> data = Map.of(
                "subscriptionId", subId,
                "eventTypes", eventTypes
        );
        return CompletableFuture.completedFuture(ExecutionResult.success(data, "Subscribed to events"));
    }

    private CompletableFuture<ExecutionResult> unsubscribe(ExecutionContext ctx, Map<String, Object> params) {
        String subId = (String) params.get("subscriptionId");
        if (subId == null) {
            return CompletableFuture.completedFuture(
                    ExecutionResult.failure("Missing required: subscriptionId"));
        }

        subscriptions.remove(subId);
        Set<String> agentSubs = agentSubscriptions.get(ctx.agent().getAgentId());
        if (agentSubs != null) agentSubs.remove(subId);

        return CompletableFuture.completedFuture(ExecutionResult.success("Unsubscribed: " + subId));
    }

    private CompletableFuture<ExecutionResult> listSubscriptions(ExecutionContext ctx) {
        Set<String> agentSubs = agentSubscriptions.getOrDefault(ctx.agent().getAgentId(), Set.of());
        List<Map<String, Object>> result = new ArrayList<>();
        for (String subId : agentSubs) {
            Set<String> types = subscriptions.get(subId);
            if (types != null) {
                result.add(Map.of("subscriptionId", subId, "eventTypes", types));
            }
        }
        return CompletableFuture.completedFuture(ExecutionResult.success(result, "Subscriptions listed"));
    }

    /**
     * Check if the event type is subscribed by any agent.
     */
    public boolean isSubscribed(String eventTypeName) {
        return subscriptions.values().stream()
                .anyMatch(types -> types.contains(eventTypeName));
    }

    /**
     * Called by the BukkitEventRelay when an event fires.
     */
    public void onEvent(String eventTypeName, Map<String, Object> eventData) {
        if (!isSubscribed(eventTypeName)) return;
        sseSessionManager.broadcast(eventTypeName, eventData);
    }

    private void initRelay() {
        this.relay = new BukkitEventRelay(this);
        Bukkit.getPluginManager().registerEvents(relay, plugin);
    }

    public void shutdown() {
        subscriptions.clear();
        agentSubscriptions.clear();
    }

    public Map<String, Set<String>> getSubscriptions() {
        return Collections.unmodifiableMap(subscriptions);
    }
}
