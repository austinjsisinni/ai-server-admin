package com.mcpapi.tooling.execution;

import java.util.List;
import java.util.Map;

/**
 * Structured result returned from any executed capability.
 */
public final class ExecutionResult {

    private final String requestId;
    private final boolean success;
    private final Object data;
    private final String message;
    private final List<SideEffect> sideEffects;
    private final long durationMs;
    private final String errorCode;

    private ExecutionResult(String requestId, boolean success, Object data, String message,
                             List<SideEffect> sideEffects, long durationMs, String errorCode) {
        this.requestId = requestId;
        this.success = success;
        this.data = data;
        this.message = message;
        this.sideEffects = sideEffects != null ? List.copyOf(sideEffects) : List.of();
        this.durationMs = durationMs;
        this.errorCode = errorCode;
    }

    public static ExecutionResult success(String requestId, Object data, String message,
                                           List<SideEffect> sideEffects, long durationMs) {
        return new ExecutionResult(requestId, true, data, message, sideEffects, durationMs, null);
    }

    public static ExecutionResult success(Object data, String message) {
        return new ExecutionResult(null, true, data, message, List.of(), 0, null);
    }

    public static ExecutionResult success(String message) {
        return new ExecutionResult(null, true, Map.of(), message, List.of(), 0, null);
    }

    public static ExecutionResult failure(String requestId, String errorCode, String message, long durationMs) {
        return new ExecutionResult(requestId, false, null, message, List.of(), durationMs, errorCode);
    }

    public static ExecutionResult failure(String message) {
        return new ExecutionResult(null, false, null, message, List.of(), 0, "EXECUTION_FAILED");
    }

    public String getRequestId() { return requestId; }
    public boolean isSuccess() { return success; }
    public Object getData() { return data; }
    public String getMessage() { return message; }
    public List<SideEffect> getSideEffects() { return sideEffects; }
    public long getDurationMs() { return durationMs; }
    public String getErrorCode() { return errorCode; }

    /** Represents a side-effect that occurred during execution. */
    public record SideEffect(String type, Map<String, Object> details) {
        public static SideEffect of(String type, Map<String, Object> details) {
            return new SideEffect(type, details);
        }
    }
}
