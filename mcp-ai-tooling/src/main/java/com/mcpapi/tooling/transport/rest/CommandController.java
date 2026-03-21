package com.mcpapi.tooling.transport.rest;

import com.mcpapi.tooling.execution.ExecutionContext;
import com.mcpapi.tooling.execution.ExecutionGateway;
import com.mcpapi.tooling.execution.ExecutionResult;
import com.mcpapi.tooling.discovery.registry.CapabilityRegistry;
import com.mcpapi.tooling.security.auth.AgentIdentity;
import com.mcpapi.tooling.util.JsonUtil;
import io.javalin.Javalin;
import io.javalin.http.Context;

import java.util.Map;
import java.util.UUID;

/**
 * POST /api/v1/commands/execute — execute a Bukkit command.
 */
public class CommandController {

    private final ExecutionGateway gateway;
    private final CapabilityRegistry registry;

    public CommandController(ExecutionGateway gateway, CapabilityRegistry registry) {
        this.gateway = gateway;
        this.registry = registry;
    }

    public void registerRoutes(Javalin app) {
        app.post("/api/v1/commands/execute", this::executeCommand);
    }

    @SuppressWarnings("unchecked")
    private void executeCommand(Context ctx) {
        AgentIdentity agent = ctx.attribute("agent");
        if (agent == null) { ctx.status(401); return; }

        Map<String, Object> body = ctx.bodyAsClass(Map.class);
        String command = (String) body.getOrDefault("command", "");
        if (command.isBlank()) {
            ctx.status(400).json(JsonUtil.errorResponse("BAD_REQUEST",
                    "'command' is required", null, UUID.randomUUID().toString()));
            return;
        }

        // Resolve capability id for command
        String capId = "command." + command.split(" ")[0].replace("/", "");
        var capOpt = registry.findById(capId);
        if (capOpt.isEmpty()) {
            // Fallback: use generic command capability if exists
            capOpt = registry.findById("command.*");
        }

        var cap = capOpt.orElse(null);
        if (cap == null) {
            ctx.status(404).json(JsonUtil.errorResponse("NOT_FOUND",
                    "No capability for command: " + command, null, UUID.randomUUID().toString()));
            return;
        }

        ExecutionContext execCtx = ExecutionContext.of(agent);
        ctx.future(() -> gateway.execute(execCtx, cap, body).thenApply(result -> {
            if (result.isSuccess()) {
                ctx.json(JsonUtil.successResponse(result.getData(),
                        execCtx.requestId(), result.getDurationMs()));
            } else {
                ctx.status(400).json(JsonUtil.errorResponse(
                        result.getErrorCode() != null ? result.getErrorCode() : "EXEC_FAILED",
                        result.getMessage(), null, execCtx.requestId()));
            }
            return null;
        }).exceptionally(t -> {
            ctx.status(500).json(JsonUtil.errorResponse("INTERNAL_ERROR",
                    t.getMessage(), null, UUID.randomUUID().toString()));
            return null;
        }));
    }
}
