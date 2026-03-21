package com.mcpapi.tooling.transport.protocol;

/**
 * Standard JSON envelope for all API responses.
 */
public class McpResponse {

    private final boolean success;
    private final String requestId;
    private final Object data;
    private final String message;
    private final String errorCode;
    private final long durationMs;

    private McpResponse(boolean success, String requestId, Object data,
                         String message, String errorCode, long durationMs) {
        this.success = success;
        this.requestId = requestId;
        this.data = data;
        this.message = message;
        this.errorCode = errorCode;
        this.durationMs = durationMs;
    }

    public static McpResponse success(String requestId, Object data, String message, long durationMs) {
        return new McpResponse(true, requestId, data, message, null, durationMs);
    }

    public static McpResponse error(String requestId, String errorCode, String message, long durationMs) {
        return new McpResponse(false, requestId, null, message, errorCode, durationMs);
    }

    public boolean isSuccess() { return success; }
    public String getRequestId() { return requestId; }
    public Object getData() { return data; }
    public String getMessage() { return message; }
    public String getErrorCode() { return errorCode; }
    public long getDurationMs() { return durationMs; }
}
