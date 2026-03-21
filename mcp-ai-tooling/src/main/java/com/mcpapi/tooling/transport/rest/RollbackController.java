package com.mcpapi.tooling.transport.rest;

import com.mcpapi.tooling.persistence.rollback.SnapshotManager;
import com.mcpapi.tooling.persistence.rollback.WorldSnapshot;
import com.mcpapi.tooling.security.auth.AgentIdentity;
import com.mcpapi.tooling.util.JsonUtil;
import io.javalin.Javalin;
import io.javalin.http.Context;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * GET  /api/v1/rollback/snapshots     — list snapshots
 * GET  /api/v1/rollback/snapshots/{id} — get snapshot
 * POST /api/v1/rollback/snapshots/{id}/restore — restore snapshot
 */
public class RollbackController {

    private final SnapshotManager snapshotManager;

    public RollbackController(SnapshotManager snapshotManager) {
        this.snapshotManager = snapshotManager;
    }

    public void registerRoutes(Javalin app) {
        app.get("/api/v1/rollback/snapshots", this::listSnapshots);
        app.get("/api/v1/rollback/snapshots/{id}", this::getSnapshot);
        app.post("/api/v1/rollback/snapshots/{id}/restore", this::restoreSnapshot);
    }

    private void listSnapshots(Context ctx) {
        AgentIdentity agent = ctx.attribute("agent");
        if (agent == null) { ctx.status(401); return; }
        int limit = intOrDefault(ctx.queryParam("limit"), 50);
        List<Map<String, Object>> snapshots = snapshotManager.listSnapshots(limit);
        ctx.json(JsonUtil.successResponse(
                Map.of("snapshots", snapshots, "count", snapshots.size()),
                UUID.randomUUID().toString(), 0L));
    }

    private void getSnapshot(Context ctx) {
        AgentIdentity agent = ctx.attribute("agent");
        if (agent == null) { ctx.status(401); return; }
        long id = parseLong(ctx.pathParam("id"));
        String reqId = UUID.randomUUID().toString();
        Optional<WorldSnapshot> snap = snapshotManager.loadSnapshot(id);
        if (snap.isPresent()) {
            ctx.json(JsonUtil.successResponse(snap.get(), reqId, 0L));
        } else {
            ctx.status(404).json(JsonUtil.errorResponse("NOT_FOUND",
                    "Snapshot not found: " + id, null, reqId));
        }
    }

    private void restoreSnapshot(Context ctx) {
        AgentIdentity agent = ctx.attribute("agent");
        if (agent == null) { ctx.status(401); return; }
        long id = parseLong(ctx.pathParam("id"));
        String reqId = UUID.randomUUID().toString();
        Optional<WorldSnapshot> snap = snapshotManager.loadSnapshot(id);
        if (snap.isEmpty()) {
            ctx.status(404).json(JsonUtil.errorResponse("NOT_FOUND",
                    "Snapshot not found: " + id, null, reqId));
            return;
        }
        try {
            snapshotManager.restore(snap.get());
            snapshotManager.markRestored(id);
            ctx.json(JsonUtil.successResponse(
                    Map.of("restored", true, "snapshot_id", id), reqId, 0L));
        } catch (Exception e) {
            ctx.status(500).json(JsonUtil.errorResponse("RESTORE_FAILED",
                    e.getMessage(), null, reqId));
        }
    }

    private int intOrDefault(String val, int def) {
        if (val == null) return def;
        try { return Integer.parseInt(val); } catch (NumberFormatException e) { return def; }
    }

    private long parseLong(String s) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return -1L; }
    }
}
