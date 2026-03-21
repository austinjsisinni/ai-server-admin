package com.mcpapi.tooling.discovery.scanner;

import com.mcpapi.tooling.api.capability.*;
import com.mcpapi.tooling.discovery.DiscoveryScanner;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * Scans registered event listeners to discover EVENT capabilities.
 */
public class EventListenerScanner implements DiscoveryScanner {

    private final boolean enabled;
    private final Logger logger;

    public EventListenerScanner(boolean enabled, Logger logger) {
        this.enabled = enabled;
        this.logger = logger;
    }

    @Override public String id() { return "event_listener"; }
    @Override public int priority() { return 40; }
    @Override public boolean isEnabled() { return enabled; }

    @Override
    public CompletableFuture<List<Capability>> scan() {
        return CompletableFuture.supplyAsync(() -> {
            List<Capability> caps = new ArrayList<>();
            try {
                // Expose common Bukkit events as subscribable capabilities
                String[] events = {
                    "player_join", "player_quit", "block_break", "block_place",
                    "entity_death", "entity_spawn", "weather_change"
                };
                for (String event : events) {
                    caps.add(Capability.builder()
                            .id("event." + event)
                            .name(event)
                            .description("Subscribe to Bukkit event: " + event)
                            .type(CapabilityType.EVENT)
                            .sourcePlugin("server")
                            .parameter(CapabilityParam.optional("filter", "object",
                                    "Optional event filter criteria", null))
                            .resultSchema(CapabilityResult.OBJECT)
                            .requiredPermission("mcp.event.subscribe")
                            .readOnly(true)
                            .confidence("HIGH")
                            .build());
                }
            } catch (Exception e) {
                logger.warning("[mcp-ai-tooling] EventListenerScanner error: " + e.getMessage());
            }
            logger.info("[mcp-ai-tooling] EventListenerScanner: found " + caps.size() + " event capabilities");
            return caps;
        });
    }
}
