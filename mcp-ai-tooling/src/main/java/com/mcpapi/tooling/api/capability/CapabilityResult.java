package com.mcpapi.tooling.api.capability;

/**
 * Describes the return type schema of a Capability.
 */
public record CapabilityResult(
        String type,        // JSON Schema type
        String description,
        String schema       // Inline JSON Schema fragment, if complex
) {
    public static final CapabilityResult TEXT = new CapabilityResult("string", "Text output", null);
    public static final CapabilityResult BOOLEAN = new CapabilityResult("boolean", "Success flag", null);
    public static final CapabilityResult OBJECT = new CapabilityResult("object", "Structured object", null);
    public static final CapabilityResult VOID = new CapabilityResult("null", "No return value", null);

    public static CapabilityResult of(String type, String description) {
        return new CapabilityResult(type, description, null);
    }
}
