package com.mcpapi.tooling.persistence.audit;

import com.google.gson.Gson;
import com.mcpapi.tooling.util.JsonUtil;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

/**
 * In-memory audit log.  All entries are kept in a thread-safe deque during
 * the server session.  On {@link #shutdown()} the full deque is serialised as
 * newline-delimited JSON (NDJSON) and appended to a rolling daily journal file
 * inside {@code <worldFolder>/mcp-journal/audit-YYYY-MM-DD.ndjson}.
 */
public class AuditLogger {

    private final Logger logger;
    private final File journalDir;
    private final boolean enabled;
    private final Gson gson = JsonUtil.createGson();

    private final ConcurrentLinkedDeque<AuditEntry> memory = new ConcurrentLinkedDeque<>();
    private final AtomicLong idCounter = new AtomicLong(0);

    /**
     * @param journalDir directory where journal files are written (created if absent)
     * @param logger     plugin logger
     * @param enabled    when {@code false} all log calls are no-ops
     */
    public AuditLogger(File journalDir, Logger logger, boolean enabled) {
        this.journalDir = journalDir;
        this.logger = logger;
        this.enabled = enabled;
    }

    /**
     * Store an audit entry in memory.
     */
    public void log(AuditEntry entry) {
        if (!enabled) return;
        // Stamp a sequential id so callers can order the in-memory list
        AuditEntry stamped = new AuditEntry(
                idCounter.incrementAndGet(),
                entry.timestamp(), entry.agentId(), entry.requestId(),
                entry.capability(), entry.actionType(), entry.parameters(),
                entry.result(), entry.durationMs(), entry.sideEffects(), entry.errorMessage()
        );
        memory.addLast(stamped);
    }

    /**
     * No-op kept for API compatibility – there is no async flush cycle with
     * memory-only storage; everything is written at shutdown.
     */
    public void flush() {
        // intentional no-op for in-memory model
    }

    /**
     * Drain the in-memory log to disk and stop.  Must be called from
     * {@code onDisable()} before the server shuts down.
     */
    public void shutdown() {
        if (!enabled || memory.isEmpty()) return;

        List<AuditEntry> snapshot = new ArrayList<>(memory);
        memory.clear();

        journalDir.mkdirs();
        String date = LocalDate.now().toString();          // YYYY-MM-DD
        File out = new File(journalDir, "audit-" + date + ".ndjson");

        try (BufferedWriter bw = new BufferedWriter(new FileWriter(out, true))) {
            for (AuditEntry e : snapshot) {
                bw.write(gson.toJson(e));
                bw.newLine();
            }
            logger.info("[mcp-ai-tooling] Audit journal written: " + out.getName()
                    + " (" + snapshot.size() + " entries)");
        } catch (IOException ex) {
            logger.severe("[mcp-ai-tooling] Failed to write audit journal: " + ex.getMessage());
        }
    }

    /**
     * Query the in-memory audit log.  Filters are applied in-process.
     *
     * @param agentId optional agent-id filter (exact match)
     * @param since   optional ISO-8601 timestamp lower-bound (lexicographic compare)
     * @param limit   maximum number of results, most-recent first
     */
    public List<AuditEntry> query(String agentId, String since, int limit) {
        return memory.descendingIterator() != null
                ? streamDescending(agentId, since, limit)
                : List.of();
    }

    private List<AuditEntry> streamDescending(String agentId, String since, int limit) {
        List<AuditEntry> results = new ArrayList<>();
        // Iterate newest-first (deque tail → head)
        var it = memory.descendingIterator();
        while (it.hasNext() && results.size() < limit) {
            AuditEntry e = it.next();
            if (agentId != null && !agentId.equals(e.agentId())) continue;
            if (since != null && e.timestamp().compareTo(since) < 0) continue;
            results.add(e);
        }
        return results;
    }

}
