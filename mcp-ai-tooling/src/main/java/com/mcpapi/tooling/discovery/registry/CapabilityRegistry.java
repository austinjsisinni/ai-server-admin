package com.mcpapi.tooling.discovery.registry;

import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.api.capability.CapabilityType;
import com.mcpapi.tooling.api.capability.CapabilityCatalog;
import com.mcpapi.tooling.api.event.CapabilitiesChangedEvent;
import org.bukkit.Bukkit;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * Thread-safe registry of all discovered Capability objects.
 * Fires CapabilitiesChangedEvent and notifies inline listeners when the catalog changes.
 */
public class CapabilityRegistry {

    private final ConcurrentHashMap<String, Capability> capabilities = new ConcurrentHashMap<>();
    private final AtomicInteger catalogVersion = new AtomicInteger(0);
    private final List<Consumer<List<Capability>>> changeListeners = new ArrayList<>();
    private final Logger logger;
    private final String serverVersion;
    private final String pluginVersion;

    public CapabilityRegistry(Logger logger, String serverVersion, String pluginVersion) {
        this.logger = logger;
        this.serverVersion = serverVersion;
        this.pluginVersion = pluginVersion;
    }

    public boolean register(Capability capability) {
        Objects.requireNonNull(capability, "capability must not be null");
        boolean isNew = capabilities.put(capability.getId(), capability) == null;
        if (isNew) logger.fine("[mcp-ai-tooling] Registered: " + capability.getId());
        return isNew;
    }

    public int registerAll(List<Capability> caps) {
        int added = 0;
        for (Capability c : caps) if (register(c)) added++;
        return added;
    }

    public boolean unregister(String id) {
        return capabilities.remove(id) != null;
    }

    public int unregisterByPlugin(String pluginName) {
        List<String> toRemove = capabilities.entrySet().stream()
                .filter(e -> pluginName.equalsIgnoreCase(e.getValue().getSourcePlugin()))
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());
        toRemove.forEach(capabilities::remove);
        return toRemove.size();
    }

    public synchronized void replaceAll(List<Capability> newCaps, String reason) {
        int oldSize = capabilities.size();
        capabilities.clear();
        int added = registerAll(newCaps);
        catalogVersion.incrementAndGet();
        notifyListeners();
        try {
            Bukkit.getServer().getPluginManager().callEvent(
                    new CapabilitiesChangedEvent(snapshot(), added, oldSize, reason));
        } catch (Exception ignored) {}
    }

    public synchronized void updatePlugin(String pluginName, List<Capability> newCaps, String reason) {
        int removed = unregisterByPlugin(pluginName);
        int added = registerAll(newCaps);
        if (added > 0 || removed > 0) {
            catalogVersion.incrementAndGet();
            notifyListeners();
            try {
                Bukkit.getServer().getPluginManager().callEvent(
                        new CapabilitiesChangedEvent(snapshot(), added, removed, reason));
            } catch (Exception ignored) {}
        }
    }

    public CapabilityCatalog snapshot() {
        return new CapabilityCatalog(serverVersion, pluginVersion,
                catalogVersion.get(), new ArrayList<>(capabilities.values()));
    }

    public Optional<Capability> findById(String id) {
        return Optional.ofNullable(capabilities.get(id));
    }

    /** Alias for findById (kept for compatibility). */
    public Optional<Capability> find(String id) {
        return findById(id);
    }

    public List<Capability> getAll() {
        return List.copyOf(capabilities.values());
    }

    public List<Capability> getByType(CapabilityType type) {
        return capabilities.values().stream()
                .filter(c -> c.getType() == type)
                .collect(Collectors.toList());
    }

    public List<Capability> getByPlugin(String pluginName) {
        return capabilities.values().stream()
                .filter(c -> pluginName.equalsIgnoreCase(c.getSourcePlugin()))
                .collect(Collectors.toList());
    }

    public int size() { return capabilities.size(); }
    public long getVersion() { return catalogVersion.get(); }

    public void addChangeListener(Consumer<List<Capability>> listener) {
        changeListeners.add(listener);
    }

    private void notifyListeners() {
        if (changeListeners.isEmpty()) return;
        List<Capability> snapshot = List.copyOf(capabilities.values());
        for (Consumer<List<Capability>> listener : changeListeners) {
            try { listener.accept(snapshot); } catch (Exception e) {
                logger.warning("[mcp-ai-tooling] Change listener threw: " + e.getMessage());
            }
        }
    }
}
