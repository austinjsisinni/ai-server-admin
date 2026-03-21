package com.mcpapi.tooling.execution.executor;

import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.api.capability.CapabilityType;
import com.mcpapi.tooling.execution.ExecutionContext;
import com.mcpapi.tooling.execution.ExecutionResult;
import com.mcpapi.tooling.util.MainThreadDispatcher;
import org.bukkit.*;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * Executes read-only world queries.
 */
public class WorldQueryExecutor implements ActionExecutor {

    private final MainThreadDispatcher dispatcher;
    private final Logger logger;

    public WorldQueryExecutor(MainThreadDispatcher dispatcher, Logger logger) {
        this.dispatcher = dispatcher;
        this.logger = logger;
    }

    @Override
    public Set<CapabilityType> supportedTypes() {
        return Set.of(CapabilityType.QUERY);
    }

    @Override
    public CompletableFuture<ExecutionResult> execute(ExecutionContext ctx, Capability capability,
                                                       Map<String, Object> params) {
        String queryType = (String) params.getOrDefault("queryType", capability.getId());

        return dispatcher.runOnMain(() -> {
            try {
                Object data = switch (queryType) {
                    case "server.status" -> buildServerStatus();
                    case "server.players" -> buildPlayerList();
                    case "server.plugins" -> buildPluginList();
                    case "world.list" -> buildWorldList();
                    default -> {
                        // Try world-specific queries
                        String worldName = (String) params.get("world");
                        if (worldName != null) {
                            yield buildWorldInfo(worldName, params);
                        }
                        yield Map.of("message", "Unknown query type: " + queryType);
                    }
                };
                return ExecutionResult.success(data, "Query successful");
            } catch (Exception e) {
                logger.warning("[mcp-ai-tooling] World query error: " + e.getMessage());
                return ExecutionResult.failure("Query failed: " + e.getMessage());
            }
        });
    }

    private Map<String, Object> buildServerStatus() {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("version", Bukkit.getVersion());
        status.put("bukkitVersion", Bukkit.getBukkitVersion());
        status.put("onlinePlayers", Bukkit.getOnlinePlayers().size());
        status.put("maxPlayers", Bukkit.getMaxPlayers());

        // TPS (Paper-specific)
        try {
            double[] tps = (double[]) Bukkit.getServer().getClass()
                    .getMethod("getTPS").invoke(Bukkit.getServer());
            status.put("tps1m", tps[0]);
            status.put("tps5m", tps[1]);
            status.put("tps15m", tps[2]);
        } catch (Exception ignored) {
            status.put("tps", "N/A");
        }

        status.put("worlds", Bukkit.getWorlds().size());
        return status;
    }

    private List<Map<String, Object>> buildPlayerList() {
        List<Map<String, Object>> players = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("uuid", p.getUniqueId().toString());
            info.put("name", p.getName());
            info.put("gameMode", p.getGameMode().name());
            info.put("health", p.getHealth());
            info.put("foodLevel", p.getFoodLevel());
            info.put("location", serializeLocation(p.getLocation()));
            info.put("world", p.getWorld().getName());
            players.add(info);
        }
        return players;
    }

    private List<Map<String, Object>> buildPluginList() {
        List<Map<String, Object>> plugins = new ArrayList<>();
        for (org.bukkit.plugin.Plugin p : Bukkit.getPluginManager().getPlugins()) {
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("name", p.getName());
            info.put("version", p.getPluginMeta().getVersion());
            info.put("enabled", p.isEnabled());
            info.put("description", p.getPluginMeta().getDescription());
            plugins.add(info);
        }
        return plugins;
    }

    private List<Map<String, Object>> buildWorldList() {
        List<Map<String, Object>> worlds = new ArrayList<>();
        for (World w : Bukkit.getWorlds()) {
            worlds.add(buildWorldSummary(w));
        }
        return worlds;
    }

    private Map<String, Object> buildWorldInfo(String worldName, Map<String, Object> params) {
        World world = Bukkit.getWorld(worldName);
        if (world == null) return Map.of("error", "World not found: " + worldName);

        String subQuery = (String) params.getOrDefault("subQuery", "info");
        return switch (subQuery) {
            case "entities" -> buildEntityQuery(world, params);
            case "blocks" -> buildBlockQuery(world, params);
            default -> buildWorldSummary(world);
        };
    }

    private Map<String, Object> buildWorldSummary(World world) {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("name", world.getName());
        info.put("uuid", world.getUID().toString());
        info.put("environment", world.getEnvironment().name());
        info.put("difficulty", world.getDifficulty().name());
        info.put("time", world.getTime());
        info.put("hasStorm", world.hasStorm());
        info.put("isThundering", world.isThundering());
        info.put("loadedChunks", world.getLoadedChunks().length);
        info.put("entityCount", world.getEntities().size());
        info.put("playerCount", world.getPlayers().size());
        Location spawn = world.getSpawnLocation();
        info.put("spawnLocation", serializeLocation(spawn));
        return info;
    }

    private Map<String, Object> buildEntityQuery(World world, Map<String, Object> params) {
        @SuppressWarnings("unchecked")
        Map<String, Object> regionMap = (Map<String, Object>) params.get("region");
        int limit = ((Number) params.getOrDefault("limit", 50)).intValue();

        List<Map<String, Object>> entities = new ArrayList<>();
        List<Entity> worldEntities = world.getEntities();

        for (Entity e : worldEntities) {
            if (entities.size() >= limit) break;

            if (regionMap != null) {
                @SuppressWarnings("unchecked")
                Map<String, Object> min = (Map<String, Object>) regionMap.get("min");
                @SuppressWarnings("unchecked")
                Map<String, Object> max = (Map<String, Object>) regionMap.get("max");
                if (min != null && max != null && !isInRegion(e.getLocation(), min, max)) continue;
            }

            // Filter by type if specified
            @SuppressWarnings("unchecked")
            List<String> typeFilter = (List<String>) params.get("entityTypes");
            if (typeFilter != null && !typeFilter.isEmpty()) {
                if (!typeFilter.contains(e.getType().name())) continue;
            }

            Map<String, Object> eInfo = new LinkedHashMap<>();
            eInfo.put("uuid", e.getUniqueId().toString());
            eInfo.put("type", e.getType().name());
            eInfo.put("location", serializeLocation(e.getLocation()));
            eInfo.put("customName", e.customName() != null
                    ? net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                            .serialize(e.customName())
                    : null);
            entities.add(eInfo);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("entities", entities);
        result.put("total", entities.size());
        result.put("world", world.getName());
        return result;
    }

    private Map<String, Object> buildBlockQuery(World world, Map<String, Object> params) {
        @SuppressWarnings("unchecked")
        Map<String, Object> regionMap = (Map<String, Object>) params.get("region");
        int limit = ((Number) params.getOrDefault("limit", 1000)).intValue();

        if (regionMap == null) return Map.of("error", "region required for block query");

        @SuppressWarnings("unchecked")
        Map<String, Object> min = (Map<String, Object>) regionMap.get("min");
        @SuppressWarnings("unchecked")
        Map<String, Object> max = (Map<String, Object>) regionMap.get("max");

        int minX = ((Number) min.get("x")).intValue();
        int minY = ((Number) min.get("y")).intValue();
        int minZ = ((Number) min.get("z")).intValue();
        int maxX = ((Number) max.get("x")).intValue();
        int maxY = ((Number) max.get("y")).intValue();
        int maxZ = ((Number) max.get("z")).intValue();

        List<Map<String, Object>> blocks = new ArrayList<>();
        outer:
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (blocks.size() >= limit) break outer;
                    org.bukkit.block.Block block = world.getBlockAt(x, y, z);
                    if (block.getType() == Material.AIR) continue;
                    Map<String, Object> bInfo = new LinkedHashMap<>();
                    bInfo.put("x", x); bInfo.put("y", y); bInfo.put("z", z);
                    bInfo.put("material", block.getType().name());
                    bInfo.put("blockData", block.getBlockData().getAsString());
                    blocks.add(bInfo);
                }
            }
        }

        return Map.of("blocks", blocks, "total", blocks.size(), "world", world.getName());
    }

    private Map<String, Object> serializeLocation(Location loc) {
        if (loc == null) return Map.of();
        return Map.of(
                "world", loc.getWorld() != null ? loc.getWorld().getName() : "unknown",
                "x", loc.getX(), "y", loc.getY(), "z", loc.getZ(),
                "yaw", loc.getYaw(), "pitch", loc.getPitch()
        );
    }

    private boolean isInRegion(Location loc, Map<String, Object> min, Map<String, Object> max) {
        double x = loc.getX(), y = loc.getY(), z = loc.getZ();
        return x >= ((Number) min.get("x")).doubleValue() && x <= ((Number) max.get("x")).doubleValue()
                && y >= ((Number) min.get("y")).doubleValue() && y <= ((Number) max.get("y")).doubleValue()
                && z >= ((Number) min.get("z")).doubleValue() && z <= ((Number) max.get("z")).doubleValue();
    }
}
