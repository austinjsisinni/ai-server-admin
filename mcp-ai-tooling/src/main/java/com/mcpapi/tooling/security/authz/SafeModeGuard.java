package com.mcpapi.tooling.security.authz;

import com.mcpapi.tooling.persistence.ConfigManager;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

/**
 * Manages the safe-mode toggle.
 * When safe-mode is on, all mutating actions are blocked.
 */
public class SafeModeGuard {

    private final AtomicBoolean safeModeEnabled = new AtomicBoolean(false);
    private final Logger logger;

    public SafeModeGuard(ConfigManager configManager, Logger logger) {
        this.logger = logger;
        reload(configManager);
    }

    public void reload(ConfigManager configManager) {
        boolean enabled = configManager.getConfig().getBoolean("security.safe-mode.enabled", false);
        safeModeEnabled.set(enabled);
        if (enabled) {
            logger.warning("[mcp-ai-tooling] Safe mode is ENABLED — all mutations blocked.");
        }
    }

    public boolean isSafeModeEnabled() {
        return safeModeEnabled.get();
    }

    public void setSafeMode(boolean enabled) {
        safeModeEnabled.set(enabled);
        logger.warning("[mcp-ai-tooling] Safe mode " + (enabled ? "ENABLED" : "DISABLED") + " by admin command.");
    }

    /**
     * Returns true if the action should be blocked due to safe mode.
     * Read-only operations are always allowed.
     */
    public boolean shouldBlock(boolean isReadOnly) {
        return safeModeEnabled.get() && !isReadOnly;
    }
}
