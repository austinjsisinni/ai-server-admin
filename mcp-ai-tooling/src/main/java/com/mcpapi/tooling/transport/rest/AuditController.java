package com.mcpapi.tooling.transport.rest;

import com.mcpapi.tooling.persistence.audit.AuditEntry;
import com.mcpapi.tooling.persistence.audit.AuditLogger;
import com.mcpapi.tooling.util.JsonUtil;
import io.javalin.Javalin;
import io.javalin.http.Context;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * GET /api/v1/audit?agent=...&since=...&limit=...
 */
public class AuditController {

    private final AuditLogger auditLogger;

    public AuditController(AuditLogger auditLogger) {
        this.auditLogger = auditLogger;
    }

    public void registerRoutes(Javalin app) {
        app.get("/api/v1/audit", this::queryAudit);
    }

    private void queryAudit(Context ctx) {
        String agentId = ctx.queryParam("agent");
        String sinceStr = ctx.queryParam("since");
        int limit = intOrDefault(ctx.queryParam("limit"), 100);

        Instant since = null;
        if (sinceStr != null) {
            try { since = Instant.parse(sinceStr); } catch (Exception ignored) {}
        }

        List<AuditEntry> entries = auditLogger.query(agentId,
                since != null ? since.toString() : null, limit);
        ctx.json(JsonUtil.successResponse(
                Map.of("entries", entries, "count", entries.size()),
                UUID.randomUUID().toString(), 0L));
    }

    private int intOrDefault(String val, int def) {
        if (val == null) return def;
        try { return Integer.parseInt(val); } catch (NumberFormatException e) { return def; }
    }
}
