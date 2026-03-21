package com.mcpapi.tooling.api.capability;

/**
 * Enumeration of all capability types.
 */
public enum CapabilityType {
    /** A Minecraft server command (dispatched via CommandMap). */
    COMMAND,
    /** A read-only query that returns server/world state. */
    QUERY,
    /** A mutating action with side effects. */
    ACTION,
    /** A subscribable event stream. */
    EVENT,
    /** An exposed service interface from ServicesManager. */
    SERVICE
}
