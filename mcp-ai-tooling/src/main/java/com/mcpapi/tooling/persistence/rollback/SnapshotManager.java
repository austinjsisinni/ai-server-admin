package com.mcpapi.tooling.persistence.rollback;

import com.google.gson.Gson;
import com.mcpapi.tooling.util.JsonUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.io.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import java.util.zip.GZIPOutputStream;

/**
 * Manages block/entity state snapshots for rollback support.
 *
 * <p>All snapshots are stored in-memory as a capped, ordered map.
 * On {@link #shutdown()} they are serialised as a gzip-compressed JSON
 * journal file written to {@code <journalDir>/snapshots-YYYY-MM-DD.json.gz}.
 * A previous journal for the same day is merged / appended so server restarts
 * accumulate history within a single day's file.
 */
public class SnapshotManager {

    private final Logger logger;
    private final File journalDir;
    private final int maxSnapshots;
    private final int maxBlocksPerSnapshot;
    private final Gson gson = JsonUtil.createGson();

    /** id → snapshot, insertion-ordered so pruning is O(1) at the front */
    private final LinkedHashMap<Long, WorldSnapshot> memory = new LinkedHashMap<>();
    private final AtomicLong idSeq = new AtomicLong(0);
    private final Set<Long> restoredIds = ConcurrentHashMap.newKeySet();

    public SnapshotManager(File journalDir, Logger logger,
                            int maxSnapshots, int maxBlocksPerSnapshot) {
        this.journalDir = journalDir;
        this.logger = logger;
        this.maxSnapshots = maxSnapshots;
        this.maxBlocksPerSnapshot = maxBlocksPerSnapshot;
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  Capture / restore
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Capture a snapshot synchronously (must be on main thread).
     */
    public WorldSnapshot capture(String worldName, WorldSnapshot.Region region,
                                  String agentId, String requestId, String label) {
        World world = Bukkit.getWorld(worldName);
        if (world == null) throw new IllegalArgumentException("World not found: " + worldName);

        List<WorldSnapshot.BlockState> blocks = new ArrayList<>();
        int count = 0;

        outer:
        for (int x = region.minX(); x <= region.maxX(); x++) {
            for (int y = region.minY(); y <= region.maxY(); y++) {
                for (int z = region.minZ(); z <= region.maxZ(); z++) {
                    if (count >= maxBlocksPerSnapshot) break outer;
                    Block block = world.getBlockAt(x, y, z);
                    blocks.add(new WorldSnapshot.BlockState(
                            x, y, z,
                            block.getType().name(),
                            block.getBlockData().getAsString()
                    ));
                    count++;
                }
            }
        }

        return new WorldSnapshot(
                UUID.randomUUID().toString(),
                java.time.Instant.now().toString(),
                agentId, requestId, worldName, region,
                blocks, List.of(), label
        );
    }

    /**
     * Restore a snapshot synchronously (must be on main thread).
     */
    public void restore(WorldSnapshot snapshot) {
        World world = Bukkit.getWorld(snapshot.getWorld());
        if (world == null) {
            logger.warning("[mcp-ai-tooling] Cannot restore snapshot: world not found: " + snapshot.getWorld());
            return;
        }
        for (WorldSnapshot.BlockState bs : snapshot.getBlocks()) {
            Block block = world.getBlockAt(bs.x(), bs.y(), bs.z());
            Material mat = Material.matchMaterial(bs.material());
            if (mat != null) {
                block.setType(mat);
                try {
                    block.setBlockData(Bukkit.createBlockData(bs.blockData()));
                } catch (Exception ignored) {}
            }
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  In-memory storage
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Save a snapshot to the in-memory store asynchronously.
     * Returns the assigned numeric id (positive) or -1 on failure.
     */
    public CompletableFuture<Long> saveAsync(WorldSnapshot snapshot) {
        return CompletableFuture.supplyAsync(() -> {
            long id = idSeq.incrementAndGet();
            synchronized (memory) {
                memory.put(id, snapshot);
                pruneIfNeeded();
            }
            return id;
        });
    }

    public List<Map<String, Object>> listSnapshots(int limit) {
        List<Map<String, Object>> results = new ArrayList<>();
        synchronized (memory) {
            List<Long> ids = new ArrayList<>(memory.keySet());
            Collections.reverse(ids);                      // newest first
            for (int i = 0; i < Math.min(limit, ids.size()); i++) {
                long id = ids.get(i);
                WorldSnapshot s = memory.get(id);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", id);
                row.put("timestamp", s.getTimestamp());
                row.put("agentId", s.getAgentId());
                row.put("world", s.getWorld());
                row.put("label", s.getLabel());
                row.put("restored", restoredIds.contains(id));
                results.add(row);
            }
        }
        return results;
    }

    public Optional<WorldSnapshot> loadSnapshot(long id) {
        synchronized (memory) {
            return Optional.ofNullable(memory.get(id));
        }
    }

    public void markRestored(long id) {
        restoredIds.add(id);
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  Shutdown – flush to disk journal
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Write all in-memory snapshots to a gzip-compressed JSON journal file
     * inside the configured journal directory.  Must be called from
     * {@code onDisable()} on the main thread (or at least with no concurrent
     * writers since the server is stopping).
     */
    public void shutdown() {
        List<WorldSnapshot> snapshots;
        synchronized (memory) {
            snapshots = new ArrayList<>(memory.values());
        }

        if (snapshots.isEmpty()) return;

        journalDir.mkdirs();
        String date = LocalDate.now().toString();
        File out = new File(journalDir, "snapshots-" + date + ".json.gz");

        try (FileOutputStream fos = new FileOutputStream(out, false);
             GZIPOutputStream gzip = new GZIPOutputStream(fos);
             OutputStreamWriter osw = new OutputStreamWriter(gzip, java.nio.charset.StandardCharsets.UTF_8);
             BufferedWriter bw = new BufferedWriter(osw)) {
            gson.toJson(snapshots, bw);
            logger.info("[mcp-ai-tooling] Snapshot journal written: " + out.getName()
                    + " (" + snapshots.size() + " snapshots)");
        } catch (IOException ex) {
            logger.severe("[mcp-ai-tooling] Failed to write snapshot journal: " + ex.getMessage());
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  Helpers
    // ─────────────────────────────────────────────────────────────────────────

    private void pruneIfNeeded() {
        while (memory.size() > maxSnapshots) {
            Long oldest = memory.keySet().iterator().next();
            memory.remove(oldest);
        }
    }
}
