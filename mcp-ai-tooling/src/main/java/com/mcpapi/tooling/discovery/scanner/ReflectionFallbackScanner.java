package com.mcpapi.tooling.discovery.scanner;

import com.mcpapi.tooling.api.capability.*;
import com.mcpapi.tooling.discovery.DiscoveryScanner;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * Disabled by default. Scans plugin main class public methods as low-confidence capabilities.
 */
public class ReflectionFallbackScanner implements DiscoveryScanner {

    private final boolean enabled;
    private final Logger logger;

    public ReflectionFallbackScanner(boolean enabled, Logger logger) {
        this.enabled = enabled;
        this.logger = logger;
    }

    @Override public String id() { return "reflection_fallback"; }
    @Override public int priority() { return 100; }
    @Override public boolean isEnabled() { return enabled; }

    @Override
    public CompletableFuture<List<Capability>> scan() {
        return CompletableFuture.supplyAsync(() -> {
            List<Capability> caps = new ArrayList<>();
            if (!enabled) return caps;
            for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) {
                if (!plugin.isEnabled()) continue;
                for (Method method : plugin.getClass().getMethods()) {
                    if (method.getDeclaringClass() == Object.class) continue;
                    if (!Modifier.isPublic(method.getModifiers())) continue;
                    if (method.getParameterCount() > 0) continue;

                    String id = "reflect." + plugin.getName().toLowerCase() + "." + method.getName().toLowerCase();
                    caps.add(Capability.builder()
                            .id(id)
                            .name(plugin.getName() + "." + method.getName())
                            .description("Reflected public method: " + method.getName())
                            .type(CapabilityType.QUERY)
                            .sourcePlugin(plugin.getName())
                            .resultSchema(CapabilityResult.OBJECT)
                            .requiredPermission("mcp.service.query")
                            .readOnly(true)
                            .confidence("LOW")
                            .build());
                }
            }
            logger.info("[mcp-ai-tooling] ReflectionFallbackScanner: found " + caps.size() + " capabilities");
            return caps;
        });
    }
}
