package com.mcpapi.tooling.discovery;

import com.mcpapi.tooling.api.capability.Capability;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Interface for all capability discovery scanners.
 */
public interface DiscoveryScanner {

    /** Unique scanner identifier */
    String id();

    /** Priority (lower = runs first) */
    int priority();

    /** Whether this scanner is enabled */
    boolean isEnabled();

    /**
     * Scan and return discovered capabilities.
     * Must not block the main thread for extended periods.
     */
    CompletableFuture<List<Capability>> scan();
}
