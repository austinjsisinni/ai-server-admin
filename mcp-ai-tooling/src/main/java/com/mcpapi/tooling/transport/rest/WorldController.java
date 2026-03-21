package com.mcpapi.tooling.transport.rest;

import com.mcpapi.tooling.execution.ExecutionContext;
import com.mcpapi.tooling.execution.ExecutionGateway;
import com.mcpapi.tooling.discovery.registry.CapabilityRegistry;
import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.api.capability.CapabilityType;
import com.mcpapi.tooling.security.auth.AgentIdentity;
import com.mcpapi.tooling.util.JsonUtil;
import io.javalin.Javalin;
import io.javalin.http.Context;

import java.util.Map;
import java.util.UUID;

/**
 * World query/mutation endpoints.
 * GET  /api/v1/world
 * GET  /api/v1/world/block?world=...&x=...&y=...&z=...
 * GET  /api/v1/world/entities?world=...&...
 * POST /api/v1/world/blocks/set
 */
public class WorldController {

    private final ExecutionGateway gateway;
    private final CapabilityRegistry registry;

    public WorldController(ExecutionGateway gateway, CapabilityRegistry registry) {
        this.gateway = gateway;
        this.registry = registry;
    }

    public void registerRoutes(Javalin app) {
        app.get("/api/v1/world", this::listWorlds);
        app.get("/api/v1/world/block", this::getBlock);
        app.get("/api/v1/world/entities", this::getEntities);
        app.post("/api/v1/world/blocks/set", this::setBlocks);
    }

    private void listWorlds(Context ctx) {
        AgentIdentity agent = ctx.attribute("agent");
        if (agent == null) { ctx.status(401); return; }
        executeQuery(ctx, agent, "query.worlds", Map.of());
    }

    private void getBlock(Context ctx) {
        AgentIdentity agent = ctx.attribute("agent");
        if (agent == null) { ctx.status(401); return; }
        Map<String, Object> params = Map.of(
                "world", ctx.queryParam("world") != null ? ctx.queryParam("world") : "",
                "x", parseDouble(ctx.queryParam("x")),
                "y", parseDouble(ctx.queryParam("y")),
                "z", parseDouble(ctx.queryParam("z"))
        );
        executeQuery(ctx, agent, "query.block", params);
    }

    private void getEntities(Context ctx) {
        AgentIdentity agent = ctx.attribute("agent");
        if (agent == null) { ctx.status(401); return; }
        Map<String, Object> params = Map.of(
                "world", ctx.queryParam("world") != null ? ctx.queryParam("world") : "",
                "type", ctx.queryParam("type") != null ? ctx.queryParam("type") : ""
        );
        executeQuery(ctx, agent, "query.entities", params);
    }

    @SuppressWarnings("unchecked")
    private void setBlocks(Context ctx) {
        AgentIdentity agent = ctx.attribute("agent");
        if (agent == null) { ctx.status(401); return; }
        Map<String, Object> body = ctx.bodyAsClass(Map.class);
        var capOpt = registry.findById("action.set_blocks");
        if (capOpt.isEmpty()) {
            ctx.status(404).json(JsonUtil.errorResponse("NOT_FOUND",
                    "Block mutation capability not available", null, UUID.randomUUID().toString()));
            return;
        }
        ExecutionContext execCtx = ExecutionContext.of(agent);
        gateway.execute(execCtx, capOpt.get(), body).thenAccept(result -> {
            if (result.isSuccess()) {
                ctx.json(JsonUtil.successResponse(result.getData(), execCtx.requestId(), result.getDurationMs()));
            } else {
                ctx.status(400).json(JsonUtil.errorResponse(
                        result.getErrorCode() != null ? result.getErrorCode() : "EXEC_FAILED",
                        result.getMessage(), null, execCtx.requestId()));
            }
        });
    }

    private void executeQuery(Context ctx, AgentIdentity agent, String capId, Map<String, Object> params) {
        var capOpt = registry.findById(capId);
        if (capOpt.isEmpty()) {
            ctx.status(404).json(JsonUtil.errorResponse("NOT_FOUND",
                    "Capability not found: " + capId, null, UUID.randomUUID().toString()));
            return;
        }
        ExecutionContext execCtx = ExecutionContext.of(agent);
        gateway.execute(execCtx, capOpt.get(), params).thenAccept(result -> {
            if (result.isSuccess()) {
                ctx.json(JsonUtil.successResponse(result.getData(), execCtx.requestId(), result.getDurationMs()));
            } else {
                ctx.status(400).json(JsonUtil.errorResponse(
                        result.getErrorCode() != null ? result.getErrorCode() : "EXEC_FAILED",
                        result.getMessage(), null, execCtx.requestId()));
            }
        });
    }

    private double parseDouble(String s) {
        if (s == null) return 0d;
        try { return Double.parseDouble(s); } catch (NumberFormatException e) { return 0d; }
    }
}
