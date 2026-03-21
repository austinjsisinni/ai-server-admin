package com.mcpapi.tooling.api.capability;

/**
 * Describes a single parameter for a Capability.
 */
public record CapabilityParam(
        String name,
        String type,        // JSON Schema type: string, integer, number, boolean, object, array
        String description,
        boolean required,
        Object defaultValue
) {
    public static CapabilityParam required(String name, String type, String description) {
        return new CapabilityParam(name, type, description, true, null);
    }

    public static CapabilityParam optional(String name, String type, String description, Object defaultValue) {
        return new CapabilityParam(name, type, description, false, defaultValue);
    }
}
