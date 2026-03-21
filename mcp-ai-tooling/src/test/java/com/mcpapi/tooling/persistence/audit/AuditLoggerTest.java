package com.mcpapi.tooling.persistence.audit;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link AuditLogger}.
 * No Bukkit dependency — uses a temp directory for journal writes.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AuditLoggerTest {

    @TempDir
    File tempDir;

    private AuditLogger logger;
    private static final Logger LOG = Logger.getLogger("test");

    @BeforeEach
    void setUp() {
        logger = new AuditLogger(tempDir, LOG, true);
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  In-memory behaviour
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @Order(1)
    @DisplayName("log() stores entry and assigns sequential id")
    void logStoresEntry() {
        logger.log(entry("agent-1", "cap.a", "SUCCESS"));
        logger.log(entry("agent-1", "cap.b", "FAILURE"));

        List<AuditEntry> results = logger.query(null, null, 10);
        assertThat(results).hasSize(2);
        // Ids should be positive and increasing
        long firstId = results.get(1).id();   // oldest (query is newest-first)
        long secondId = results.get(0).id();
        assertThat(firstId).isPositive();
        assertThat(secondId).isGreaterThan(firstId);
    }

    @Test
    @Order(2)
    @DisplayName("query() with agentId filter returns only matching entries")
    void queryFilterByAgent() {
        logger.log(entry("agent-A", "cap.x", "SUCCESS"));
        logger.log(entry("agent-B", "cap.y", "SUCCESS"));
        logger.log(entry("agent-A", "cap.z", "SUCCESS"));

        List<AuditEntry> forA = logger.query("agent-A", null, 10);
        assertThat(forA).hasSize(2).allMatch(e -> e.agentId().equals("agent-A"));
    }

    @Test
    @Order(3)
    @DisplayName("query() limit caps the result count")
    void queryLimitEnforced() {
        for (int i = 0; i < 20; i++) {
            logger.log(entry("agent-1", "cap." + i, "SUCCESS"));
        }
        List<AuditEntry> results = logger.query(null, null, 5);
        assertThat(results).hasSize(5);
    }

    @Test
    @Order(4)
    @DisplayName("query() returns entries newest-first")
    void queryNewestFirst() {
        logger.log(entry("agent-1", "cap.first", "SUCCESS"));
        logger.log(entry("agent-1", "cap.last", "SUCCESS"));

        List<AuditEntry> results = logger.query(null, null, 10);
        assertThat(results.get(0).capability()).isEqualTo("cap.last");
        assertThat(results.get(1).capability()).isEqualTo("cap.first");
    }

    @Test
    @Order(5)
    @DisplayName("disabled logger ignores log() and returns empty query")
    void disabledLoggerIsNoop() {
        AuditLogger disabled = new AuditLogger(tempDir, LOG, false);
        disabled.log(entry("agent-1", "cap.x", "SUCCESS"));
        assertThat(disabled.query(null, null, 10)).isEmpty();
    }

    @Test
    @Order(6)
    @DisplayName("query() with since filter excludes older entries")
    void queryFilterBySince() {
        // log an entry with a very old timestamp manually
        AuditEntry old = new AuditEntry(0L, "2020-01-01T00:00:00Z",
                "agent-1", "req-1", "cap.old", "COMMAND",
                "{}", "SUCCESS", 0, null, null);
        AuditEntry recent = new AuditEntry(0L, "2030-01-01T00:00:00Z",
                "agent-1", "req-2", "cap.recent", "COMMAND",
                "{}", "SUCCESS", 0, null, null);
        logger.log(old);
        logger.log(recent);

        List<AuditEntry> results = logger.query(null, "2025-01-01T00:00:00Z", 10);
        assertThat(results).hasSize(1);
        assertThat(results.get(0).capability()).isEqualTo("cap.recent");
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  Shutdown / disk persistence
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @Order(7)
    @DisplayName("shutdown() writes NDJSON journal to disk")
    void shutdownWritesNdjson() throws Exception {
        logger.log(entry("agent-1", "cap.a", "SUCCESS"));
        logger.log(entry("agent-2", "cap.b", "FAILURE"));
        logger.shutdown();

        File[] files = tempDir.listFiles((dir, name) -> name.startsWith("audit-") && name.endsWith(".ndjson"));
        assertThat(files).isNotNull().hasSize(1);

        List<String> lines = Files.readAllLines(files[0].toPath());
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).contains("cap.a");
        assertThat(lines.get(1)).contains("cap.b");
    }

    @Test
    @Order(8)
    @DisplayName("shutdown() clears in-memory deque after writing")
    void shutdownClearsMemory() {
        logger.log(entry("agent-1", "cap.x", "SUCCESS"));
        logger.shutdown();
        assertThat(logger.query(null, null, 10)).isEmpty();
    }

    @Test
    @Order(9)
    @DisplayName("shutdown() on disabled logger writes no file")
    void disabledShutdownWritesNoFile() {
        AuditLogger disabled = new AuditLogger(tempDir, LOG, false);
        disabled.log(entry("agent-1", "cap.x", "SUCCESS"));
        disabled.shutdown();

        File[] files = tempDir.listFiles((dir, name) -> name.endsWith(".ndjson"));
        assertThat(files).isEmpty();
    }

    @Test
    @Order(10)
    @DisplayName("shutdown() appends to existing journal file (rolling)")
    void shutdownAppendsToExistingFile() throws Exception {
        // First session
        logger.log(entry("agent-1", "cap.first", "SUCCESS"));
        logger.shutdown();

        // Second session — same journal dir
        AuditLogger logger2 = new AuditLogger(tempDir, LOG, true);
        logger2.log(entry("agent-2", "cap.second", "SUCCESS"));
        logger2.shutdown();

        File[] files = tempDir.listFiles((dir, name) -> name.startsWith("audit-") && name.endsWith(".ndjson"));
        assertThat(files).hasSize(1);
        List<String> lines = Files.readAllLines(files[0].toPath());
        assertThat(lines).hasSize(2);
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  Helpers
    // ─────────────────────────────────────────────────────────────────────────

    private AuditEntry entry(String agentId, String capability, String result) {
        return AuditEntry.builder()
                .agentId(agentId)
                .requestId("req-" + System.nanoTime())
                .capability(capability)
                .actionType("COMMAND")
                .parameters("{}")
                .result(result)
                .durationMs(10)
                .build();
    }
}
