package com.mcpapi.tooling.persistence.db;

import com.mcpapi.tooling.persistence.ConfigManager;

import java.io.File;
import java.util.logging.Logger;

/**
 * @deprecated No longer used.  Persistence is now exclusively in-memory with a
 * disk journal written at shutdown.  This stub is retained only so that any
 * transitional references still compile; it will be removed in a future cleanup.
 */
@Deprecated
public class DatabaseManager {

    public DatabaseManager(ConfigManager configManager, Logger logger, File dataFolder) {
        // no-op – database removed in favour of in-memory + journal persistence
    }

    /** @deprecated no-op */
    @Deprecated
    public void init() {}

    /** @deprecated no-op */
    @Deprecated
    public void shutdown() {}

    /** @deprecated always false */
    @Deprecated
    public boolean isAvailable() { return false; }
}

