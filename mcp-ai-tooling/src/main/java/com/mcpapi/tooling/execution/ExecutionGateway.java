package com.mcpapi.tooling.execution;

import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.api.capability.CapabilityType;
import com.mcpapi.tooling.execution.executor.*;
import com.mcpapi.tooling.persistence.audit.AuditEntry;
import com.mcpapi.tooling.persistence.audit.AuditLogger;
import com.mcpapi.tooling.security.SecurityManager;
import com.mcpapi.tooling.security.auth.AgentIdentity;
import com.mcpapi.tooling.util.JsonUtil;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;

/**
 * Routes action requests to the correct executor.
 * Enforces security checks and logs all actions to the audit log.
 */
public class ExecutionGateway {

    private final SecurityManager securityManager;
    private final AuditLogger auditLogger;
    private final Logger logger;
    private final Map<CapabilityType, ActionExecutor> executors = new EnumMap<>(CapabilityType.class);
    private final ExecutorService asyncPool = Executors.newCachedThreadPool(
            r -> { Thread t = new Thread(r, "mcp-execution"); t.setDaemon(true); return t; });

    public ExecutionGateway(SecurityManager securityManager, AuditLogger auditLogger, Logger logger) {
        this.securityManager = securityManager;
        this.auditLogger = auditLogger;
        this.logger = logger;
    }

    public void registerExecutor(ActionExecutor executor) {
        for (CapabilityType type : executor.supportedTypes()) {
            executors.put(type, executor);
        }
    }

    /**
     * Execute a capability after full security checks.
     *
     * @return CompletableFuture resolving to ExecutionResult
     */
    public CompletableFuture<ExecutionResult> execute(ExecutionContext ctx, Capability capability,
                                                       Map<String, Object> params) {
        long startMs = System.currentTimeMillis();

        // 1. Permission check
        if (!securityManager.hasPermission(ctx.agent(), capability.getRequiredPermission())) {
            return loggedResult(ctx, capability, params, startMs,
                    ExecutionResult.failure(ctx.requestId(), "PERMISSION_DENIED",
                            "Agent lacks permission: " + capability.getRequiredPermission(), 0));
        }

        // 2. Rate limit check
        if (!securityManager.checkRateLimit(ctx.agent())) {
            return loggedResult(ctx, capability, params, startMs,
                    ExecutionResult.failure(ctx.requestId(), "RATE_LIMITED",
                            "Rate limit exceeded for agent: " + ctx.agent().getAgentId(), 0));
        }

        // 3. Safe mode check
        if (securityManager.isSafeModeBlocking(capability.isReadOnly())) {
            return loggedResult(ctx, capability, params, startMs,
                    ExecutionResult.failure(ctx.requestId(), "SAFE_MODE",
                            "Safe mode is active — mutations are blocked", 0));
        }

        // 4. Command blacklist (for COMMAND type only)
        if (capability.getType() == CapabilityType.COMMAND) {
            String command = (String) params.getOrDefault("command", "");
            if (!securityManager.isCommandAllowed(command)) {
                return loggedResult(ctx, capability, params, startMs,
                        ExecutionResult.failure(ctx.requestId(), "COMMAND_BLACKLISTED",
                                "Command is blacklisted: " + command, 0));
            }
        }

        // 5. Find executor
        ActionExecutor executor = executors.get(capability.getType());
        if (executor == null) {
            return loggedResult(ctx, capability, params, startMs,
                    ExecutionResult.failure("No executor for type: " + capability.getType()));
        }

        // 6. Execute
        return executor.execute(ctx, capability, params)
                .thenApply(result -> {
                    long duration = System.currentTimeMillis() - startMs;
                    logAudit(ctx, capability, params, result, duration);
                    return result;
                })
                .exceptionally(t -> {
                    logger.warning("[mcp-ai-tooling] Execution error: " + t.getMessage());
                    ExecutionResult err = ExecutionResult.failure(ctx.requestId(), "EXECUTION_FAILED",
                            "Unexpected error: " + t.getMessage(), System.currentTimeMillis() - startMs);
                    logAudit(ctx, capability, params, err, System.currentTimeMillis() - startMs);
                    return err;
                });
    }

    private CompletableFuture<ExecutionResult> loggedResult(ExecutionContext ctx, Capability cap,
                                                              Map<String, Object> params,
                                                              long startMs, ExecutionResult result) {
        long duration = System.currentTimeMillis() - startMs;
        logAudit(ctx, cap, params, result, duration);
        return CompletableFuture.completedFuture(result);
    }

    private void logAudit(ExecutionContext ctx, Capability cap, Map<String, Object> params,
                           ExecutionResult result, long durationMs) {
        if (auditLogger == null) return;
        try {
            AuditEntry entry = AuditEntry.builder()
                    .agentId(ctx.agent().getAgentId())
                    .requestId(ctx.requestId())
                    .capability(cap.getId())
                    .actionType(cap.getType().name())
                    .parameters(JsonUtil.toJson(params))
                    .result(result.isSuccess() ? "SUCCESS" : "FAILURE")
                    .durationMs(durationMs)
                    .sideEffects(result.getSideEffects().isEmpty() ? null
                            : JsonUtil.toJson(result.getSideEffects()))
                    .errorMessage(result.isSuccess() ? null : result.getMessage())
                    .build();
            auditLogger.log(entry);
        } catch (Exception e) {
            logger.warning("[mcp-ai-tooling] Audit log error: " + e.getMessage());
        }
    }

    public void drainAndShutdown(Duration timeout) {
        asyncPool.shutdown();
        try {
            asyncPool.awaitTermination(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {}
    }

    public Map<CapabilityType, ActionExecutor> getExecutors() {
        return Collections.unmodifiableMap(executors);
    }
}
