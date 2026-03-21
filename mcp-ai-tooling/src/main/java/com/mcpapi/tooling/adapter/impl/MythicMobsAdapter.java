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

/** MythicMobs mob-spawning adapter. */
public class MythicMobsAdapter implements PluginAdapter {

    private static final String MM_CLASS = "io.lumine.mythic.bukkit.MythicBukkit";
    private static final Logger LOG = Logger.getLogger("mcp-ai-tooling");

    @Override public String targetPlugin() { return "MythicMobs"; }

    @Override
    public boolean isAvailable() {
        return ReflectionUtil.classExists(MM_CLASS)
                && Bukkit.getPluginManager().isPluginEnabled("MythicMobs");
    }

    @Override
    public List<Capability> discoverCapabilities() {
        return List.of(
            Capability.builder()
                .id("adapter.mythicmobs.spawn_mob")
                .name("mythicmobs.spawn_mob")
                .description("Spawn a MythicMobs mob at a location")
                .type(CapabilityType.ACTION)
                .sourcePlugin("MythicMobs")
                .parameter(CapabilityParam.required("mob_type", "string", "MythicMob internal name"))
                .parameter(CapabilityParam.required("world", "string", "World name"))
                .parameter(CapabilityParam.required("x", "number", "X coordinate"))
                .parameter(CapabilityParam.required("y", "number", "Y coordinate"))
                .parameter(CapabilityParam.required("z", "number", "Z coordinate"))
                .parameter(CapabilityParam.optional("level", "number", "Mob level", "1"))
                .requiredPermission("mcp.adapter.mythicmobs")
                .readOnly(false).confidence("HIGH").build(),
            Capability.builder()
                .id("adapter.mythicmobs.list_mob_types")
                .name("mythicmobs.list_mob_types")
                .description("List all registered MythicMobs types")
                .type(CapabilityType.QUERY)
                .sourcePlugin("MythicMobs")
                .requiredPermission("mcp.adapter.mythicmobs")
                .readOnly(true).confidence("HIGH").build()
        );
    }

    @Override
    public CompletableFuture<ExecutionResult> execute(String action,
                                                       Map<String, Object> params,
                                                       ExecutionContext ctx) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                Object mm = ReflectionUtil.invokeMethod(
                        Class.forName(MM_CLASS), "inst", new Class[0], new Object[0], LOG);
                if (mm == null) return ExecutionResult.failure("MythicMobs instance unavailable");

                return switch (action.toLowerCase()) {
                    case "spawn_mob" -> {
                        String worldName = (String) params.get("world");
                        World world = Bukkit.getWorld(worldName);
                        if (world == null) yield ExecutionResult.failure("World not found: " + worldName);
                        double x = toDouble(params.get("x"));
                        double y = toDouble(params.get("y"));
                        double z = toDouble(params.get("z"));
                        double level = toDouble(params.getOrDefault("level", 1));
                        String mobType = (String) params.get("mob_type");
                        Location loc = new Location(world, x, y, z);

                        Object mobManager = ReflectionUtil.invokeMethod(mm, "getMobManager",
                                new Class[0], new Object[0], LOG);
                        Object entity = mobManager != null ? ReflectionUtil.invokeMethod(
                                mobManager, "spawnMob",
                                new Class[]{String.class, Location.class, double.class},
                                new Object[]{mobType, loc, level}, LOG) : null;
                        yield entity != null
                                ? ExecutionResult.success(Map.of("spawned", mobType, "level", level), "Mob spawned")
                                : ExecutionResult.failure("Failed to spawn " + mobType);
                    }
                    case "list_mob_types" -> {
                        Object mobManager = ReflectionUtil.invokeMethod(mm, "getMobManager",
                                new Class[0], new Object[0], LOG);
                        Iterable<?> types = mobManager != null ? (Iterable<?>) ReflectionUtil.invokeMethod(
                                mobManager, "getMobTypes", new Class[0], new Object[0], LOG) : null;
                        List<String> names = new ArrayList<>();
                        if (types != null) {
                            for (Object t : types) {
                                Object name = ReflectionUtil.invokeMethod(t, "getInternalName",
                                        new Class[0], new Object[0], LOG);
                                if (name != null) names.add(name.toString());
                            }
                        }
                        yield ExecutionResult.success(Map.of("mob_types", names, "count", names.size()),
                                names.size() + " mob types");
                    }
                    default -> ExecutionResult.failure("Unknown MythicMobs action: " + action);
                };
            } catch (Exception e) {
                return ExecutionResult.failure("MythicMobs error: " + e.getMessage());
            }
        });
    }

    private static double toDouble(Object v) {
        if (v instanceof Number n) return n.doubleValue();
        try { return Double.parseDouble(String.valueOf(v)); } catch (Exception e) { return 0d; }
    }
}
