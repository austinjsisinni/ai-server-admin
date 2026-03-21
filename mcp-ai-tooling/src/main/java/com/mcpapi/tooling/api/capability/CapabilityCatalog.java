package com.mcpapi.tooling.api.capability;

import java.time.Instant;
import java.util.*;

/**
 * Immutable snapshot of all capabilities available at a point in time.
 */
public final class CapabilityCatalog {

    private final String serverVersion;
    private final String pluginVersion;
    private final Instant generatedAt;
    private final int catalogVersion;
    private final List<Capability> capabilities;

    public CapabilityCatalog(String serverVersion, String pluginVersion,
                              int catalogVersion, List<Capability> capabilities) {
        this.serverVersion = serverVersion;
        this.pluginVersion = pluginVersion;
        this.generatedAt = Instant.now();
        this.catalogVersion = catalogVersion;
        this.capabilities = Collections.unmodifiableList(new ArrayList<>(capabilities));
    }

    public String getServerVersion() { return serverVersion; }
    public String getPluginVersion() { return pluginVersion; }
    public Instant getGeneratedAt() { return generatedAt; }
    public int getCatalogVersion() { return catalogVersion; }
    public List<Capability> getCapabilities() { return capabilities; }

    /** Filter by type. */
    public List<Capability> byType(CapabilityType type) {
        return capabilities.stream()
                .filter(c -> c.getType() == type)
                .toList();
    }

    /** Filter by source plugin. */
    public List<Capability> byPlugin(String plugin) {
        return capabilities.stream()
                .filter(c -> c.getSourcePlugin().equalsIgnoreCase(plugin))
                .toList();
    }

    /** Find by ID. */
    public Optional<Capability> findById(String id) {
        return capabilities.stream()
                .filter(c -> c.getId().equals(id))
                .findFirst();
    }

    /** Full-text search across id, name, description. */
    public List<Capability> search(String query) {
        String lq = query.toLowerCase();
        return capabilities.stream()
                .filter(c -> c.getId().toLowerCase().contains(lq)
                        || c.getName().toLowerCase().contains(lq)
                        || c.getDescription().toLowerCase().contains(lq))
                .toList();
    }

    /** Paginated slice of capabilities. */
    public List<Capability> page(List<Capability> list, int page, int pageSize) {
        int from = page * pageSize;
        if (from >= list.size()) return Collections.emptyList();
        int to = Math.min(from + pageSize, list.size());
        return list.subList(from, to);
    }

    public int size() {
        return capabilities.size();
    }

    @Override
    public String toString() {
        return "CapabilityCatalog{version=" + catalogVersion + ", count=" + capabilities.size() + "}";
    }
}
