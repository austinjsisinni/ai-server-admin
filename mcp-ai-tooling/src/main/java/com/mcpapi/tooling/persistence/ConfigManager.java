package com.mcpapi.tooling.persistence;

import java.util.logging.Logger;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Manages loading, saving, and accessing the plugin configuration.
 */
public class ConfigManager {

    private final JavaPlugin plugin;
    private final Logger logger;
    private FileConfiguration config;

    public ConfigManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
    }

    public void load() {
        plugin.saveDefaultConfig();
        plugin.reloadConfig();
        this.config = plugin.getConfig();
        logger.info("[mcp-ai-tooling] Configuration loaded.");
    }

    public void reload() {
        plugin.reloadConfig();
        this.config = plugin.getConfig();
        logger.info("[mcp-ai-tooling] Configuration reloaded.");
    }

    public FileConfiguration getConfig() {
        return config;
    }

    public boolean isDebug() {
        return config.getBoolean("general.debug", false);
    }

    public String getRestHost() {
        return config.getString("transport.rest.host", "127.0.0.1");
    }

    public int getRestPort() {
        return config.getInt("transport.rest.port", 8190);
    }

    public boolean isRestEnabled() {
        return config.getBoolean("transport.rest.enabled", true);
    }

    public boolean isSseEnabled() {
        return config.getBoolean("transport.sse.enabled", true);
    }

    public int getSseMaxConnections() {
        return config.getInt("transport.sse.max-connections", 20);
    }

    public int getSseHeartbeatSeconds() {
        return config.getInt("transport.sse.heartbeat-interval-seconds", 30);
    }

    public String getPersistenceType() {
        return config.getString("persistence.type", "memory");
    }

    /** Name of the world whose folder is used for journal files. */
    public String getJournalWorldName() {
        return config.getString("persistence.journal.world-name", "world");
    }

    public String getSqliteFile() {
        return config.getString("persistence.sqlite.file", "data/mcp-ai-tooling.db");
    }

    public boolean isAuditEnabled() {
        return config.getBoolean("persistence.audit.enabled", true);
    }

    public int getAuditRetentionDays() {
        return config.getInt("persistence.audit.retention-days", 30);
    }

    public boolean isRollbackEnabled() {
        return config.getBoolean("persistence.rollback.enabled", true);
    }

    public int getMaxSnapshots() {
        return config.getInt("persistence.rollback.max-snapshots", 1000);
    }

    public int getMaxBlocksPerSnapshot() {
        return config.getInt("persistence.rollback.max-blocks-per-snapshot", 10000);
    }

    public int getMaxBlocksPerRequest() {
        return config.getInt("security.max-blocks-per-request", 1000);
    }

    public int getMaxEntitiesPerRequest() {
        return config.getInt("security.max-entities-per-request", 50);
    }

    public boolean isAdapterEnabled(String adapterName) {
        return config.getBoolean("adapters." + adapterName + ".enabled", false);
    }

    public boolean isScannerEnabled(String scannerName) {
        return config.getBoolean("discovery.scanners." + scannerName + ".enabled", true);
    }

    public int getScannerPriority(String scannerName, int defaultPriority) {
        return config.getInt("discovery.scanners." + scannerName + ".priority", defaultPriority);
    }

    // ── Agent service ──────────────────────────────────────────────────

    public boolean isAgentServiceEnabled() {
        return config.getBoolean("agent-service.enabled", false);
    }

    public String getAgentServiceCommand() {
        return config.getString("agent-service.command", "python -m src.main");
    }

    public String getAgentServiceWorkingDirectory() {
        return config.getString("agent-service.working-directory", "plugins/mcp-ai-tooling/agent");
    }

    public long getAgentServiceStartupDelayTicks() {
        return config.getLong("agent-service.startup-delay-ticks", 20L);
    }

    public int getAgentServiceShutdownTimeoutSeconds() {
        return config.getInt("agent-service.shutdown-timeout-seconds", 10);
    }
}
