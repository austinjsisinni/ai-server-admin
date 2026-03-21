package com.mcpapi.tooling.transport.protocol;

import java.util.Map;

/**
 * Represents an inbound request from an AI agent or client.
 */
public class McpRequest {

    private String requestId;
    private String capabilityId;
    private Map<String, Object> params;
    private String agentId;    // extracted from auth token
    private long timestamp;

    public McpRequest() {}

    public McpRequest(String requestId, String capabilityId, Map<String, Object> params) {
        this.requestId = requestId;
        this.capabilityId = capabilityId;
        this.params = params;
        this.timestamp = System.currentTimeMillis();
    }

    public String getRequestId() { return requestId; }
    public void setRequestId(String requestId) { this.requestId = requestId; }

    public String getCapabilityId() { return capabilityId; }
    public void setCapabilityId(String capabilityId) { this.capabilityId = capabilityId; }

    public Map<String, Object> getParams() { return params; }
    public void setParams(Map<String, Object> params) { this.params = params; }

    public String getAgentId() { return agentId; }
    public void setAgentId(String agentId) { this.agentId = agentId; }

    public long getTimestamp() { return timestamp; }
    public void setTimestamp(long timestamp) { this.timestamp = timestamp; }
}
