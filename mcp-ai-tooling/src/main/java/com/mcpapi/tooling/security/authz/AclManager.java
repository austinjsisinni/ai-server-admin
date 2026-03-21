package com.mcpapi.tooling.security.authz;

import com.mcpapi.tooling.persistence.ConfigManager;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Manages command filter rules (blacklist + optional whitelist).
 */
public class AclManager {

    private final Set<String> blacklist = new HashSet<>();
    private final Set<String> whitelist = new HashSet<>();
    private boolean whitelistMode = false;

    public AclManager(ConfigManager configManager) {
        reload(configManager);
    }

    public void reload(ConfigManager configManager) {
        blacklist.clear();
        whitelist.clear();

        List<String> bl = configManager.getConfig()
                .getStringList("security.command-filter.blacklist");
        blacklist.addAll(bl.stream().map(String::toLowerCase).toList());

        List<String> wl = configManager.getConfig()
                .getStringList("security.command-filter.whitelist");
        whitelist.addAll(wl.stream().map(String::toLowerCase).toList());

        whitelistMode = !whitelist.isEmpty();
    }

    /**
     * Check if a command is permitted to be executed.
     *
     * @param command the command name (without slash, e.g. "weather")
     * @return true if allowed, false if filtered
     */
    public boolean isCommandAllowed(String command) {
        String cmd = command.toLowerCase().trim();
        // Strip leading slash if present
        if (cmd.startsWith("/")) cmd = cmd.substring(1);
        // Take first word (command name)
        int space = cmd.indexOf(' ');
        if (space > 0) cmd = cmd.substring(0, space);

        if (blacklist.contains(cmd)) return false;

        if (whitelistMode) {
            return whitelist.contains(cmd);
        }

        return true;
    }

    public Set<String> getBlacklist() { return Set.copyOf(blacklist); }
    public Set<String> getWhitelist() { return Set.copyOf(whitelist); }
    public boolean isWhitelistMode() { return whitelistMode; }
}
