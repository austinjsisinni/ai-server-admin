package com.mcpapi.tooling.discovery;

import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.adapter.AdapterManager;
import com.mcpapi.tooling.discovery.registry.CapabilityRegistry;

import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;

/**
 * Orchestrates all DiscoveryScanners and the AdapterManager to build
 * the initial capability catalog and support incremental updates.
 */
public class DiscoveryEngine {

    private final List<DiscoveryScanner> scanners = new ArrayList<>();
    private final AdapterManager adapterManager;
    private final CapabilityRegistry registry;
    private final Logger logger;

    public DiscoveryEngine(AdapterManager adapterManager,
                            CapabilityRegistry registry,
                            Logger logger) {
        this.adapterManager = adapterManager;
        this.registry = registry;
        this.logger = logger;
    }

    public void registerScanner(DiscoveryScanner scanner) {
        scanners.sort(Comparator.comparingInt(DiscoveryScanner::priority));
        scanners.add(scanner);
        scanners.sort(Comparator.comparingInt(DiscoveryScanner::priority));
    }

    /**
     * Perform a full scan: all scanners + all adapters.
     * Replaces the entire registry when done.
     * @return CompletableFuture resolving to total capability count
     */
    public CompletableFuture<Integer> fullScan() {
        logger.info("[mcp-ai-tooling] Starting full capability scan...");

        List<CompletableFuture<List<Capability>>> futures = new ArrayList<>();
        for (DiscoveryScanner scanner : scanners) {
            if (!scanner.isEnabled()) continue;
            futures.add(scanner.scan().exceptionally(t -> {
                logger.warning("[mcp-ai-tooling] Scanner " + scanner.id() + " failed: " + t.getMessage());
                return Collections.emptyList();
            }));
        }

        return CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                .thenApply(v -> {
                    List<Capability> allCaps = new ArrayList<>();
                    for (CompletableFuture<List<Capability>> f : futures) {
                        allCaps.addAll(f.join());
                    }
                    // Add adapter capabilities
                    allCaps.addAll(adapterManager.discoverAll());

                    registry.replaceAll(allCaps, "full_scan");
                    logger.info("[mcp-ai-tooling] Full scan complete: " + allCaps.size()
                            + " capabilities registered (v" + registry.getVersion() + ")");
                    return allCaps.size();
                });
    }

    /**
     * Incremental update for a specific plugin (on plugin enable/disable).
     */
    public CompletableFuture<Void> updatePlugin(String pluginName, boolean pluginEnabled) {
        if (!pluginEnabled) {
            int removed = registry.unregisterByPlugin(pluginName);
            logger.info("[mcp-ai-tooling] Plugin disabled " + pluginName + ": removed " + removed + " capabilities");
            return CompletableFuture.completedFuture(null);
        }

        List<CompletableFuture<List<Capability>>> futures = new ArrayList<>();
        for (DiscoveryScanner scanner : scanners) {
            if (!scanner.isEnabled()) continue;
            futures.add(scanner.scan().exceptionally(t -> Collections.emptyList()));
        }

        return CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                .thenAccept(v -> {
                    List<Capability> pluginCaps = new ArrayList<>();
                    for (CompletableFuture<List<Capability>> f : futures) {
                        f.join().stream()
                                .filter(c -> pluginName.equalsIgnoreCase(c.getSourcePlugin()))
                                .forEach(pluginCaps::add);
                    }
                    registry.updatePlugin(pluginName, pluginCaps,
                            "plugin_enabled:" + pluginName);
                    logger.info("[mcp-ai-tooling] Updated " + pluginName + ": "
                            + pluginCaps.size() + " capabilities");
                });
    }

    public List<DiscoveryScanner> getScanners() {
        return Collections.unmodifiableList(scanners);
    }
}
