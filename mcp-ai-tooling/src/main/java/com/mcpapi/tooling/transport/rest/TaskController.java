package com.mcpapi.tooling.transport.rest;

import com.mcpapi.tooling.execution.executor.TaskSchedulerExecutor;
import com.mcpapi.tooling.security.auth.AgentIdentity;
import com.mcpapi.tooling.util.JsonUtil;
import io.javalin.Javalin;
import io.javalin.http.Context;

import java.util.Map;
import java.util.UUID;

/**
 * POST /api/v1/tasks/schedule
 * POST /api/v1/tasks/{id}/cancel
 * GET  /api/v1/tasks
 */
public class TaskController {

    private final TaskSchedulerExecutor taskSchedulerExecutor;

    public TaskController(TaskSchedulerExecutor taskSchedulerExecutor) {
        this.taskSchedulerExecutor = taskSchedulerExecutor;
    }

    public void registerRoutes(Javalin app) {
        app.get("/api/v1/tasks", this::listTasks);
        app.post("/api/v1/tasks/schedule", this::scheduleTask);
        app.delete("/api/v1/tasks/{id}", this::cancelTask);
    }

    @SuppressWarnings("unchecked")
    private void scheduleTask(Context ctx) {
        AgentIdentity agent = ctx.attribute("agent");
        if (agent == null) { ctx.status(401); return; }
        Map<String, Object> body = ctx.bodyAsClass(Map.class);
        body.put("action", "schedule");
        String reqId = UUID.randomUUID().toString();
        taskSchedulerExecutor.execute(null, null, body).thenAccept(result -> {
            if (result.isSuccess()) {
                ctx.json(JsonUtil.successResponse(result.getData(), reqId, result.getDurationMs()));
            } else {
                ctx.status(400).json(JsonUtil.errorResponse(
                        result.getErrorCode() != null ? result.getErrorCode() : "FAILED",
                        result.getMessage(), null, reqId));
            }
        });
    }

    private void cancelTask(Context ctx) {
        AgentIdentity agent = ctx.attribute("agent");
        if (agent == null) { ctx.status(401); return; }
        String id = ctx.pathParam("id");
        String reqId = UUID.randomUUID().toString();
        taskSchedulerExecutor.execute(null, null, Map.of("action", "cancel", "task_id", parseInt(id)))
                .thenAccept(result -> {
                    if (result.isSuccess()) {
                        ctx.json(JsonUtil.successResponse(result.getData(), reqId, 0L));
                    } else {
                        ctx.status(400).json(JsonUtil.errorResponse("FAILED",
                                result.getMessage(), null, reqId));
                    }
                });
    }

    private void listTasks(Context ctx) {
        AgentIdentity agent = ctx.attribute("agent");
        if (agent == null) { ctx.status(401); return; }
        taskSchedulerExecutor.execute(null, null, Map.of("action", "list"))
                .thenAccept(result -> ctx.json(JsonUtil.successResponse(
                        result.getData(), UUID.randomUUID().toString(), 0L)));
    }

    private int parseInt(String s) {
        try { return Integer.parseInt(s); } catch (NumberFormatException e) { return -1; }
    }
}
