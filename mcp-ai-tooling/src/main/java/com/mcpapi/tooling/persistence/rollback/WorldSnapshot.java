package com.mcpapi.tooling.persistence.rollback;

import java.util.List;
import java.util.Map;

/**
 * Represents a captured snapshot of world state for rollback purposes.
 */
public class WorldSnapshot {

    private final String id;
    private final String timestamp;
    private final String agentId;
    private final String requestId;
    private final String world;
    private final Region region;
    private final List<BlockState> blocks;
    private final List<EntityState> entities;
    private final String label;

    public WorldSnapshot(String id, String timestamp, String agentId, String requestId,
                          String world, Region region, List<BlockState> blocks,
                          List<EntityState> entities, String label) {
        this.id = id;
        this.timestamp = timestamp;
        this.agentId = agentId;
        this.requestId = requestId;
        this.world = world;
        this.region = region;
        this.blocks = List.copyOf(blocks);
        this.entities = entities != null ? List.copyOf(entities) : List.of();
        this.label = label;
    }

    public String getId() { return id; }
    public String getTimestamp() { return timestamp; }
    public String getAgentId() { return agentId; }
    public String getRequestId() { return requestId; }
    public String getWorld() { return world; }
    public Region getRegion() { return region; }
    public List<BlockState> getBlocks() { return blocks; }
    public List<EntityState> getEntities() { return entities; }
    public String getLabel() { return label; }

    /** Defines a 3D bounding region. */
    public record Region(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        public int volume() {
            return (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
        }
    }

    /** Captured block state. */
    public record BlockState(int x, int y, int z, String material, String blockData) {}

    /** Captured entity state (serialized to JSON). */
    public record EntityState(String uuid, String type, double x, double y, double z,
                               Map<String, Object> nbtData) {}
}
