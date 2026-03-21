package com.mcpapi.tooling.api.capability;

import java.util.*;

/**
 * Core capability model. Represents a single discoverable, invocable action or query
 * exposed by the server to AI agents.
 */
public final class Capability {

    private final String id;
    private final String name;
    private final String description;
    private final CapabilityType type;
    private final String sourcePlugin;
    private final List<CapabilityParam> parameters;
    private final CapabilityResult resultSchema;
    private final String requiredPermission;
    private final Set<String> tags;
    private final boolean readOnly;
    private final boolean requiresMainThread;
    private final String confidence; // HIGH, MEDIUM, LOW

    private Capability(Builder builder) {
        this.id = Objects.requireNonNull(builder.id, "id");
        this.name = Objects.requireNonNull(builder.name, "name");
        this.description = builder.description != null ? builder.description : "";
        this.type = Objects.requireNonNull(builder.type, "type");
        this.sourcePlugin = Objects.requireNonNull(builder.sourcePlugin, "sourcePlugin");
        this.parameters = Collections.unmodifiableList(new ArrayList<>(builder.parameters));
        this.resultSchema = builder.resultSchema != null ? builder.resultSchema : CapabilityResult.OBJECT;
        this.requiredPermission = builder.requiredPermission != null ? builder.requiredPermission : "";
        this.tags = Collections.unmodifiableSet(new LinkedHashSet<>(builder.tags));
        this.readOnly = builder.readOnly;
        this.requiresMainThread = builder.requiresMainThread;
        this.confidence = builder.confidence != null ? builder.confidence : "HIGH";
    }

    public String getId() { return id; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public CapabilityType getType() { return type; }
    public String getSourcePlugin() { return sourcePlugin; }
    public List<CapabilityParam> getParameters() { return parameters; }
    public CapabilityResult getResultSchema() { return resultSchema; }
    public String getRequiredPermission() { return requiredPermission; }
    public Set<String> getTags() { return tags; }
    public boolean isReadOnly() { return readOnly; }
    public boolean isRequiresMainThread() { return requiresMainThread; }
    public String getConfidence() { return confidence; }

    public static Builder builder() {
        return new Builder();
    }

    @Override
    public String toString() {
        return "Capability{id='" + id + "', type=" + type + ", source='" + sourcePlugin + "'}";
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Capability c)) return false;
        return id.equals(c.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }

    public static class Builder {
        private String id;
        private String name;
        private String description;
        private CapabilityType type;
        private String sourcePlugin;
        private final List<CapabilityParam> parameters = new ArrayList<>();
        private CapabilityResult resultSchema;
        private String requiredPermission;
        private final Set<String> tags = new LinkedHashSet<>();
        private boolean readOnly = false;
        private boolean requiresMainThread = false;
        private String confidence;

        public Builder id(String id) { this.id = id; return this; }
        public Builder name(String name) { this.name = name; return this; }
        public Builder description(String description) { this.description = description; return this; }
        public Builder type(CapabilityType type) { this.type = type; return this; }
        public Builder sourcePlugin(String sourcePlugin) { this.sourcePlugin = sourcePlugin; return this; }
        public Builder resultSchema(CapabilityResult resultSchema) { this.resultSchema = resultSchema; return this; }
        public Builder requiredPermission(String permission) { this.requiredPermission = permission; return this; }
        public Builder readOnly(boolean readOnly) { this.readOnly = readOnly; return this; }
        public Builder requiresMainThread(boolean requiresMainThread) { this.requiresMainThread = requiresMainThread; return this; }
        public Builder confidence(String confidence) { this.confidence = confidence; return this; }

        public Builder parameter(String name, String type, boolean required, String description) {
            this.parameters.add(new CapabilityParam(name, type, description, required, null));
            return this;
        }

        public Builder parameter(CapabilityParam param) {
            this.parameters.add(param);
            return this;
        }

        public Builder tag(String tag) { this.tags.add(tag); return this; }
        public Builder tags(Collection<String> tags) { this.tags.addAll(tags); return this; }

        public Capability build() {
            return new Capability(this);
        }
    }
}
