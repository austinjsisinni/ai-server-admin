package com.mcpapi.tooling.execution.executor;

import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.api.capability.CapabilityType;
import com.mcpapi.tooling.execution.ExecutionContext;
import com.mcpapi.tooling.execution.ExecutionResult;
import com.mcpapi.tooling.persistence.rollback.SnapshotManager;
import com.mcpapi.tooling.persistence.rollback.WorldSnapshot;
import com.mcpapi.tooling.util.MainThreadDispatcher;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.EntityType;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * Executes world mutation actions with snapshot-based rollback support.
 */
public class WorldMutationExecutor implements ActionExecutor {

    private final MainThreadDispatcher dispatcher;
    private final SnapshotManager snapshotManager;
    private final Logger logger;
    private final int maxBlocksPerRequest;

    public WorldMutationExecutor(MainThreadDispatcher dispatcher, SnapshotManager snapshotManager,
                                  Logger logger, int maxBlocksPerRequest) {
        this.dispatcher = dispatcher;
        this.snapshotManager = snapshotManager;
        this.logger = logger;
        this.maxBlocksPerRequest = maxBlocksPerRequest;
    }

    @Override
    public Set<CapabilityType> supportedTypes() {
        return Set.of(CapabilityType.ACTION);
    }

    @Override
    public CompletableFuture<ExecutionResult> execute(ExecutionContext ctx, Capability capability,
                                                       Map<String, Object> params) {
        String mutationType = (String) params.getOrDefault("mutationType", capability.getId());

        return switch (mutationType) {
            case "world.blocks.mutate" -> mutateBlocks(ctx, params);
            case "world.entities.spawn" -> spawnEntity(ctx, params);
            case "world.entities.remove" -> removeEntity(ctx, params);
            default -> CompletableFuture.completedFuture(
                    ExecutionResult.failure("Unknown mutation type: " + mutationType));
        };
    }

    private CompletableFuture<ExecutionResult> mutateBlocks(ExecutionContext ctx,
                                                              Map<String, Object> params) {
        String worldName = (String) params.get("world");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> changes = (List<Map<String, Object>>) params.get("changes");

        if (worldName == null || changes == null || changes.isEmpty()) {
            return CompletableFuture.completedFuture(
                    ExecutionResult.failure("Missing required: world, changes"));
        }

        if (changes.size() > maxBlocksPerRequest) {
            return CompletableFuture.completedFuture(
                    ExecutionResult.failure("Too many blocks: max " + maxBlocksPerRequest));
        }

        return dispatcher.runOnMain(() -> {
            World world = Bukkit.getWorld(worldName);
            if (world == null) return ExecutionResult.failure("World not found: " + worldName);

            // Calculate region bounds for snapshot
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            for (Map<String, Object> c : changes) {
                int x = ((Number) c.get("x")).intValue();
                int y = ((Number) c.get("y")).intValue();
                int z = ((Number) c.get("z")).intValue();
                minX = Math.min(minX, x); minY = Math.min(minY, y); minZ = Math.min(minZ, z);
                maxX = Math.max(maxX, x); maxY = Math.max(maxY, y); maxZ = Math.max(maxZ, z);
            }

            WorldSnapshot.Region region = new WorldSnapshot.Region(minX, minY, minZ, maxX, maxY, maxZ);

            // Capture snapshot before changes
            WorldSnapshot snapshot = snapshotManager.capture(
                    worldName, region, ctx.agent().getAgentId(), ctx.requestId(), "block-mutate");

            try {
                // Apply changes
                int appliedCount = 0;
                for (Map<String, Object> change : changes) {
                    int x = ((Number) change.get("x")).intValue();
                    int y = ((Number) change.get("y")).intValue();
                    int z = ((Number) change.get("z")).intValue();
                    String materialName = (String) change.get("material");

                    Material mat = Material.matchMaterial(materialName);
                    if (mat == null) continue;

                    org.bukkit.block.Block block = world.getBlockAt(x, y, z);
                    block.setType(mat);

                    if (change.containsKey("blockData")) {
                        try {
                            block.setBlockData(Bukkit.createBlockData((String) change.get("blockData")));
                        } catch (Exception ignored) {}
                    }
                    appliedCount++;
                }

                // Save snapshot async
                snapshotManager.saveAsync(snapshot);

                Map<String, Object> data = Map.of(
                        "applied", appliedCount,
                        "snapshotId", snapshot.getId(),
                        "world", worldName
                );
                return ExecutionResult.success(data, "Block mutation applied: " + appliedCount + " blocks");

            } catch (Exception e) {
                // Auto-rollback on failure
                logger.warning("[mcp-ai-tooling] Block mutation failed, rolling back: " + e.getMessage());
                snapshotManager.restore(snapshot);
                return ExecutionResult.failure("Mutation failed and rolled back: " + e.getMessage());
            }
        });
    }

    private CompletableFuture<ExecutionResult> spawnEntity(ExecutionContext ctx,
                                                             Map<String, Object> params) {
        String worldName = (String) params.get("world");
        String entityTypeName = (String) params.get("entityType");
        Number x = (Number) params.get("x");
        Number y = (Number) params.get("y");
        Number z = (Number) params.get("z");

        if (worldName == null || entityTypeName == null || x == null || y == null || z == null) {
            return CompletableFuture.completedFuture(
                    ExecutionResult.failure("Missing required: world, entityType, x, y, z"));
        }

        return dispatcher.runOnMain(() -> {
            World world = Bukkit.getWorld(worldName);
            if (world == null) return ExecutionResult.failure("World not found: " + worldName);

            try {
                EntityType type = EntityType.valueOf(entityTypeName.toUpperCase());
                Location loc = new Location(world, x.doubleValue(), y.doubleValue(), z.doubleValue());
                org.bukkit.entity.Entity entity = world.spawnEntity(loc, type);

                if (params.containsKey("customName")) {
                    entity.customName(net.kyori.adventure.text.Component.text(
                            (String) params.get("customName")));
                }

                Map<String, Object> data = Map.of(
                        "uuid", entity.getUniqueId().toString(),
                        "type", entity.getType().name(),
                        "world", worldName
                );
                return ExecutionResult.success(data, "Entity spawned: " + entityTypeName);
            } catch (IllegalArgumentException e) {
                return ExecutionResult.failure("Unknown entity type: " + entityTypeName);
            } catch (Exception e) {
                return ExecutionResult.failure("Entity spawn failed: " + e.getMessage());
            }
        });
    }

    private CompletableFuture<ExecutionResult> removeEntity(ExecutionContext ctx,
                                                              Map<String, Object> params) {
        String worldName = (String) params.get("world");
        String uuidStr = (String) params.get("uuid");

        if (worldName == null || uuidStr == null) {
            return CompletableFuture.completedFuture(
                    ExecutionResult.failure("Missing required: world, uuid"));
        }

        return dispatcher.runOnMain(() -> {
            World world = Bukkit.getWorld(worldName);
            if (world == null) return ExecutionResult.failure("World not found: " + worldName);

            UUID uuid = UUID.fromString(uuidStr);
            for (org.bukkit.entity.Entity e : world.getEntities()) {
                if (e.getUniqueId().equals(uuid)) {
                    e.remove();
                    return ExecutionResult.success("Entity removed: " + uuidStr);
                }
            }
            return ExecutionResult.failure("Entity not found: " + uuidStr);
        });
    }
}
