package com.mcpapi.tooling.api.event;

import com.mcpapi.tooling.security.auth.AgentIdentity;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.Map;

/**
 * Fired whenever an AI agent performs an action (execute, query, etc.).
 * Other plugins can listen to monitor or veto agent actions.
 */
public class AgentActionEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final AgentIdentity agent;
    private final String capabilityId;
    private final Map<String, Object> params;
    private final String requestId;
    private boolean cancelled;

    public AgentActionEvent(AgentIdentity agent, String capabilityId,
                             Map<String, Object> params, String requestId) {
        super(true); // async
        this.agent = agent;
        this.capabilityId = capabilityId;
        this.params = params;
        this.requestId = requestId;
        this.cancelled = false;
    }

    public AgentIdentity getAgent() { return agent; }
    public String getCapabilityId() { return capabilityId; }
    public Map<String, Object> getParams() { return params; }
    public String getRequestId() { return requestId; }
    public boolean isCancelled() { return cancelled; }
    public void setCancelled(boolean cancelled) { this.cancelled = cancelled; }

    @Override
    public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
