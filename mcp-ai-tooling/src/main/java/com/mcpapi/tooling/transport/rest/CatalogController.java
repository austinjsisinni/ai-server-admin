package com.mcpapi.tooling.transport.rest;

import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.api.capability.CapabilityCatalog;
import com.mcpapi.tooling.discovery.registry.CapabilityRegistry;
import com.mcpapi.tooling.security.auth.AgentIdentity;
import com.mcpapi.tooling.util.JsonUtil;
import io.javalin.Javalin;
import io.javalin.http.Context;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * GET  /api/v1/catalog           — list all capabilities
 * GET  /api/v1/catalog/{id}      — get single capability by id
 * GET  /api/v1/catalog/search    — search capabilities by query string
 */
public class CatalogController {

    private final CapabilityRegistry registry;

    public CatalogController(CapabilityRegistry registry) {
        this.registry = registry;
    }

    public void registerRoutes(Javalin app) {
        app.get("/api/v1/catalog", this::listCapabilities);
        app.get("/api/v1/catalog/search", this::searchCapabilities);
        app.get("/api/v1/catalog/{id}", this::getCapability);
    }

    private void listCapabilities(Context ctx) {
        AgentIdentity agent = ctx.attribute("agent");
        if (agent == null) { ctx.status(401); return; }
        CapabilityCatalog catalog = registry.snapshot();
        ctx.json(JsonUtil.successResponse(
                Map.of(
                    "capabilities", catalog.getCapabilities(),
                    "count", catalog.getCapabilities().size(),
                    "catalogVersion", catalog.getCatalogVersion(),
                    "generatedAt", catalog.getGeneratedAt().toString()
                ),
                UUID.randomUUID().toString(), 0L));
    }

    private void getCapability(Context ctx) {
        AgentIdentity agent = ctx.attribute("agent");
        if (agent == null) { ctx.status(401); return; }
        String id = ctx.pathParam("id");
        registry.findById(id).ifPresentOrElse(
                cap -> ctx.json(JsonUtil.successResponse(cap, UUID.randomUUID().toString(), 0L)),
                () -> ctx.status(404).json(JsonUtil.errorResponse(
                        "NOT_FOUND", "Capability not found: " + id, null, UUID.randomUUID().toString()))
        );
    }

    private void searchCapabilities(Context ctx) {
        AgentIdentity agent = ctx.attribute("agent");
        if (agent == null) { ctx.status(401); return; }
        String query = ctx.queryParam("q");
        if (query == null || query.isBlank()) {
            ctx.status(400).json(JsonUtil.errorResponse(
                    "BAD_REQUEST", "Query parameter 'q' is required", null, UUID.randomUUID().toString()));
            return;
        }
        CapabilityCatalog catalog = registry.snapshot();
        List<Capability> results = catalog.search(query);
        ctx.json(JsonUtil.successResponse(
                Map.of("results", results, "count", results.size(), "query", query),
                UUID.randomUUID().toString(), 0L));
    }
}
