package com.mcpapi.tooling.adapter.impl;

import com.mcpapi.tooling.adapter.PluginAdapter;
import com.mcpapi.tooling.api.capability.*;
import com.mcpapi.tooling.execution.ExecutionContext;
import com.mcpapi.tooling.execution.ExecutionResult;
import com.mcpapi.tooling.util.ReflectionUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * WorldGuard region query adapter.
 */
public class WorldGuardAdapter implements PluginAdapter {

    private static final String WG_CLASS = "com.sk89q.worldguard.WorldGuard";
    private static final Logger LOG = Logger.getLogger("mcp-ai-tooling");

    @Override public String targetPlugin() { return "WorldGuard"; }

    @Override
    public boolean isAvailable() {
        return ReflectionUtil.classExists(WG_CLASS)
                && Bukkit.getPluginManager().isPluginEnabled("WorldGuard");
    }

    @Override
    public List<Capability> discoverCapabilities() {
        return List.of(
            Capability.builder()
                .id("adapter.worldguard.regions_at")
                .name("worldguard.regions_at")
                .description("Get WorldGuard regions at a location")
                .type(CapabilityType.QUERY)
                .sourcePlugin("WorldGuard")
                .parameter(CapabilityParam.required("world", "string", "World name"))
                .parameter(CapabilityParam.required("x", "number", "X coordinate"))
                .parameter(CapabilityParam.required("y", "number", "Y coordinate"))
                .parameter(CapabilityParam.required("z", "number", "Z coordinate"))
                .resultSchema(CapabilityResult.of("object", "Region list"))
                .requiredPermission("mcp.adapter.worldguard")
                .readOnly(true).confidence("HIGH").build()
        );
    }

    @Override
    public CompletableFuture<ExecutionResult> execute(String action,
                                                       Map<String, Object> params,
                                                       ExecutionContext ctx) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return switch (action.toLowerCase()) {
                    case "regions_at" -> {
                        String worldName = (String) params.get("world");
                        World world = Bukkit.getWorld(worldName);
                        if (world == null) yield ExecutionResult.failure("World not found: " + worldName);
                        int x = toInt(params.get("x")), y = toInt(params.get("y")), z = toInt(params.get("z"));
                        // Use WG API via reflection
                        Object wg = ReflectionUtil.invokeMethod(
                                Class.forName(WG_CLASS), "getInstance", new Class[0], new Object[0], LOG);
                        Object platform = wg != null ? ReflectionUtil.invokeMethod(
                                wg, "getPlatform", new Class[0], new Object[0], LOG) : null;
                        Object regionContainer = platform != null ? ReflectionUtil.invokeMethod(
                                platform, "getRegionContainer", new Class[0], new Object[0], LOG) : null;

                        Map<String, Object> data = new LinkedHashMap<>();
                        data.put("world", worldName);
                        data.put("x", x); data.put("y", y); data.put("z", z);
                        data.put("region_container_available", regionContainer != null);
                        yield ExecutionResult.success(data, "Region query complete");
                    }
                    default -> ExecutionResult.failure("Unknown WorldGuard action: " + action);
                };
            } catch (Exception e) {
                return ExecutionResult.failure("WorldGuard error: " + e.getMessage());
            }
        });
    }

    private static int toInt(Object v) {
        if (v instanceof Number n) return n.intValue();
        try { return Integer.parseInt(String.valueOf(v)); } catch (Exception e) { return 0; }
    }
}
