package com.mcpapi.tooling.persistence.rollback;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.zip.GZIPInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link SnapshotManager} in-memory + persistence behaviour.
 *
 * <p>We do NOT test {@link SnapshotManager#capture} or {@link SnapshotManager#restore}
 * here because those call {@code Bukkit.getWorld()} and require a running server.
 * Those paths are covered by the integration / smoke tests.  Everything else
 * (saveAsync, listSnapshots, loadSnapshot, markRestored, shutdown) is pure-Java
 * and testable without MockBukkit.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SnapshotManagerTest {

    @TempDir
    File tempDir;

    private SnapshotManager manager;
    private static final Logger LOG = Logger.getLogger("test");

    @BeforeEach
    void setUp() {
        manager = new SnapshotManager(tempDir, LOG, 100, 10_000);
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  saveAsync / loadSnapshot
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @Order(1)
    @DisplayName("saveAsync() assigns a positive id and retrieves the snapshot")
    void saveAndLoad() throws Exception {
        WorldSnapshot snap = makeSnapshot("world", "agent-1", "test-label");
        long id = manager.saveAsync(snap).get(5, TimeUnit.SECONDS);

        assertThat(id).isPositive();
        Optional<WorldSnapshot> loaded = manager.loadSnapshot(id);
        assertThat(loaded).isPresent();
        assertThat(loaded.get().getLabel()).isEqualTo("test-label");
        assertThat(loaded.get().getAgentId()).isEqualTo("agent-1");
    }

    @Test
    @Order(2)
    @DisplayName("saveAsync() returns different ids for separate snapshots")
    void idsAreUnique() throws Exception {
        long id1 = manager.saveAsync(makeSnapshot("world", "agent-1", "a")).get(5, TimeUnit.SECONDS);
        long id2 = manager.saveAsync(makeSnapshot("world", "agent-1", "b")).get(5, TimeUnit.SECONDS);
        assertThat(id2).isGreaterThan(id1);
    }

    @Test
    @Order(3)
    @DisplayName("loadSnapshot() returns empty for unknown id")
    void loadUnknownReturnsEmpty() {
        assertThat(manager.loadSnapshot(99999L)).isEmpty();
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  listSnapshots
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @Order(4)
    @DisplayName("listSnapshots() returns snapshots newest-first up to limit")
    void listSnapshotsNewestFirst() throws Exception {
        manager.saveAsync(makeSnapshot("world", "agent-A", "first")).get(5, TimeUnit.SECONDS);
        manager.saveAsync(makeSnapshot("world", "agent-B", "second")).get(5, TimeUnit.SECONDS);
        manager.saveAsync(makeSnapshot("world", "agent-C", "third")).get(5, TimeUnit.SECONDS);

        List<Map<String, Object>> list = manager.listSnapshots(10);
        assertThat(list).hasSize(3);
        assertThat(list.get(0).get("label")).isEqualTo("third");
        assertThat(list.get(2).get("label")).isEqualTo("first");
    }

    @Test
    @Order(5)
    @DisplayName("listSnapshots() respects limit")
    void listSnapshotsLimit() throws Exception {
        for (int i = 0; i < 10; i++) {
            manager.saveAsync(makeSnapshot("world", "agent-1", "snap-" + i)).get(5, TimeUnit.SECONDS);
        }
        assertThat(manager.listSnapshots(3)).hasSize(3);
    }

    @Test
    @Order(6)
    @DisplayName("listSnapshots() shows restored flag after markRestored()")
    void markRestoredShowsInList() throws Exception {
        long id = manager.saveAsync(makeSnapshot("world", "agent-1", "restore-me")).get(5, TimeUnit.SECONDS);

        List<Map<String, Object>> before = manager.listSnapshots(10);
        assertThat(before.get(0).get("restored")).isEqualTo(false);

        manager.markRestored(id);

        List<Map<String, Object>> after = manager.listSnapshots(10);
        assertThat(after.get(0).get("restored")).isEqualTo(true);
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  Capacity pruning
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @Order(7)
    @DisplayName("saveAsync() prunes oldest when capacity exceeded")
    void prunesOldestWhenFull() throws Exception {
        SnapshotManager small = new SnapshotManager(tempDir, LOG, 3, 10_000);
        long id1 = small.saveAsync(makeSnapshot("world", "agent-1", "a")).get(5, TimeUnit.SECONDS);
        small.saveAsync(makeSnapshot("world", "agent-1", "b")).get(5, TimeUnit.SECONDS);
        small.saveAsync(makeSnapshot("world", "agent-1", "c")).get(5, TimeUnit.SECONDS);
        // Adding 4th should evict id1
        small.saveAsync(makeSnapshot("world", "agent-1", "d")).get(5, TimeUnit.SECONDS);

        assertThat(small.loadSnapshot(id1)).isEmpty();
        assertThat(small.listSnapshots(10)).hasSize(3);
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  Shutdown / disk journal
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @Order(8)
    @DisplayName("shutdown() writes a gzip-compressed JSON file")
    void shutdownWritesGzipFile() throws Exception {
        manager.saveAsync(makeSnapshot("world", "agent-1", "snap-a")).get(5, TimeUnit.SECONDS);
        manager.saveAsync(makeSnapshot("world", "agent-2", "snap-b")).get(5, TimeUnit.SECONDS);
        manager.shutdown();

        File[] files = tempDir.listFiles((dir, name) ->
                name.startsWith("snapshots-") && name.endsWith(".json.gz"));
        assertThat(files).isNotNull().hasSize(1);

        // Verify it is actually valid gzip + contains our data
        try (GZIPInputStream gzip = new GZIPInputStream(new FileInputStream(files[0]))) {
            String json = new String(gzip.readAllBytes(), StandardCharsets.UTF_8);
            assertThat(json).contains("snap-a").contains("snap-b");
        }
    }

    @Test
    @Order(9)
    @DisplayName("shutdown() with no snapshots writes no file")
    void shutdownEmptyWritesNothing() {
        manager.shutdown();
        File[] files = tempDir.listFiles((dir, name) -> name.endsWith(".json.gz"));
        assertThat(files).isEmpty();
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  Helpers
    // ─────────────────────────────────────────────────────────────────────────

    private WorldSnapshot makeSnapshot(String world, String agentId, String label) {
        WorldSnapshot.Region region = new WorldSnapshot.Region(0, 64, 0, 5, 70, 5);
        List<WorldSnapshot.BlockState> blocks = List.of(
                new WorldSnapshot.BlockState(0, 64, 0, "STONE", "minecraft:stone"),
                new WorldSnapshot.BlockState(1, 64, 0, "DIRT", "minecraft:dirt")
        );
        return new WorldSnapshot(
                java.util.UUID.randomUUID().toString(),
                java.time.Instant.now().toString(),
                agentId, "req-" + System.nanoTime(),
                world, region, blocks, List.of(), label
        );
    }
}
