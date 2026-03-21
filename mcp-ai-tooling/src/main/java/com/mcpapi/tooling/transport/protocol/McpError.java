package com.mcpapi.tooling.transport.protocol;

/**
 * Standard error object returned in error responses.
 */
public record McpError(String code, String message, String detail) {

    public static McpError of(String code, String message) {
        return new McpError(code, message, null);
    }

    public static McpError of(String code, String message, String detail) {
        return new McpError(code, message, detail);
    }

    // Common error codes
    public static final String AUTH_FAILED        = "AUTH_FAILED";
    public static final String PERMISSION_DENIED  = "PERMISSION_DENIED";
    public static final String RATE_LIMITED       = "RATE_LIMITED";
    public static final String SAFE_MODE          = "SAFE_MODE";
    public static final String NOT_FOUND          = "NOT_FOUND";
    public static final String BAD_REQUEST        = "BAD_REQUEST";
    public static final String INTERNAL_ERROR     = "INTERNAL_ERROR";
    public static final String COMMAND_BLACKLISTED = "COMMAND_BLACKLISTED";
}
