package com.mcpapi.tooling;

import com.mcpapi.tooling.discovery.DiscoveryEngine;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;

import java.util.logging.Logger;

/**
 * Listens for plugin enable/disable events and triggers incremental
 * capability discovery so the catalog stays fresh at runtime.
 */
public class PluginLifecycleListener implements Listener {

    private final DiscoveryEngine discoveryEngine;
    private final Logger logger;

    public PluginLifecycleListener(DiscoveryEngine discoveryEngine, Logger logger) {
        this.discoveryEngine = discoveryEngine;
        this.logger = logger;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPluginEnable(PluginEnableEvent event) {
        String name = event.getPlugin().getName();
        logger.fine("[mcp-ai-tooling] Plugin enabled: " + name + " — updating capabilities");
        discoveryEngine.updatePlugin(name, true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPluginDisable(PluginDisableEvent event) {
        String name = event.getPlugin().getName();
        logger.fine("[mcp-ai-tooling] Plugin disabled: " + name + " — removing capabilities");
        discoveryEngine.updatePlugin(name, false);
    }
}
