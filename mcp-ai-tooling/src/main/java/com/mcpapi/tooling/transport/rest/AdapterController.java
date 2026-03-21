package com.mcpapi.tooling.transport.rest;

import com.mcpapi.tooling.adapter.AdapterManager;
import com.mcpapi.tooling.security.auth.AgentIdentity;
import com.mcpapi.tooling.util.JsonUtil;
import io.javalin.Javalin;
import io.javalin.http.Context;

import java.util.Map;
import java.util.UUID;

/**
 * GET /api/v1/adapters — list all adapters
 * GET /api/v1/adapters/{plugin} — info about one adapter
 * POST /api/v1/adapters/{plugin}/{action} — execute adapter action
 */
public class AdapterController {

    private final AdapterManager adapterManager;

    public AdapterController(AdapterManager adapterManager) {
        this.adapterManager = adapterManager;
    }

    public void registerRoutes(Javalin app) {
        app.get("/api/v1/adapters", this::listAdapters);
        app.get("/api/v1/adapters/{plugin}", this::getAdapter);
        app.post("/api/v1/adapters/{plugin}/{action}", this::executeAdapterAction);
    }

    private void listAdapters(Context ctx) {
        var adapters = adapterManager.getAdapters().stream().map(a -> Map.of(
                "plugin", a.targetPlugin(),
                "available", a.isAvailable(),
                "capabilities", a.isAvailable() ? a.discoverCapabilities().size() : 0
        )).toList();
        ctx.json(JsonUtil.successResponse(
                Map.of("adapters", adapters, "count", adapters.size()),
                UUID.randomUUID().toString(), 0L));
    }

    private void getAdapter(Context ctx) {
        String plugin = ctx.pathParam("plugin");
        adapterManager.findByPlugin(plugin).ifPresentOrElse(adapter -> {
            ctx.json(JsonUtil.successResponse(Map.of(
                    "plugin", adapter.targetPlugin(),
                    "available", adapter.isAvailable(),
                    "capabilities", adapter.isAvailable() ? adapter.discoverCapabilities() : java.util.List.of()
            ), UUID.randomUUID().toString(), 0L));
        }, () -> ctx.status(404).json(JsonUtil.errorResponse(
                "NOT_FOUND", "Adapter not found: " + plugin, null, UUID.randomUUID().toString())));
    }

    @SuppressWarnings("unchecked")
    private void executeAdapterAction(Context ctx) {
        AgentIdentity agent = ctx.attribute("agent");
        if (agent == null) { ctx.status(401); return; }
        String plugin = ctx.pathParam("plugin");
        String action = ctx.pathParam("action");
        Map<String, Object> params = ctx.bodyAsClass(Map.class);

        var optAdapter = adapterManager.findByPlugin(plugin);
        if (optAdapter.isEmpty() || !optAdapter.get().isAvailable()) {
            ctx.status(404).json(JsonUtil.errorResponse("NOT_FOUND",
                    "Adapter not available: " + plugin, null, UUID.randomUUID().toString()));
            return;
        }

        optAdapter.get().execute(action, params, null).thenAccept(result -> {
            if (result.isSuccess()) {
                ctx.json(JsonUtil.successResponse(result.getData(),
                        UUID.randomUUID().toString(), result.getDurationMs()));
            } else {
                ctx.status(400).json(JsonUtil.errorResponse(
                        result.getErrorCode() != null ? result.getErrorCode() : "EXEC_FAILED",
                        result.getMessage(), null, UUID.randomUUID().toString()));
            }
        });
    }
}
