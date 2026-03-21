package com.mcpapi.tooling.persistence.audit;

/**
 * Immutable audit record representing a single agent action.
 */
public record AuditEntry(
        long id,
        String timestamp,
        String agentId,
        String requestId,
        String capability,
        String actionType,       // COMMAND, QUERY, MUTATION, EVENT_SUB
        String parameters,       // JSON string
        String result,           // SUCCESS, FAILURE, DENIED, RATE_LIMITED
        long durationMs,
        String sideEffects,      // JSON string
        String errorMessage
) {
    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private String agentId;
        private String requestId;
        private String capability;
        private String actionType;
        private String parameters;
        private String result;
        private long durationMs;
        private String sideEffects;
        private String errorMessage;

        public Builder agentId(String v) { this.agentId = v; return this; }
        public Builder requestId(String v) { this.requestId = v; return this; }
        public Builder capability(String v) { this.capability = v; return this; }
        public Builder actionType(String v) { this.actionType = v; return this; }
        public Builder parameters(String v) { this.parameters = v; return this; }
        public Builder result(String v) { this.result = v; return this; }
        public Builder durationMs(long v) { this.durationMs = v; return this; }
        public Builder sideEffects(String v) { this.sideEffects = v; return this; }
        public Builder errorMessage(String v) { this.errorMessage = v; return this; }

        public AuditEntry build() {
            return new AuditEntry(
                    0, java.time.Instant.now().toString(),
                    agentId, requestId, capability, actionType,
                    parameters, result, durationMs, sideEffects, errorMessage
            );
        }
    }
}
