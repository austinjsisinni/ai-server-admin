package com.mcpapi.tooling.command;

import com.mcpapi.tooling.api.McpToolingAPI;
import com.mcpapi.tooling.security.authz.SafeModeGuard;
import com.mcpapi.tooling.discovery.DiscoveryEngine;
import com.mcpapi.tooling.persistence.ConfigManager;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.plugin.Plugin;

import java.util.Arrays;
import java.util.List;

/**
 * Handler for the /mcptool admin command.
 * Subcommands: status, reload, safemode on|off, catalog, tokens, audit, rollback
 */
public class McpToolCommand implements CommandExecutor, TabCompleter {

    private final Plugin plugin;
    private final McpToolingAPI api;
    private final SafeModeGuard safeModeGuard;
    private final ConfigManager configManager;
    private final DiscoveryEngine discoveryEngine;

    public McpToolCommand(Plugin plugin, McpToolingAPI api,
                           SafeModeGuard safeModeGuard, ConfigManager configManager,
                           DiscoveryEngine discoveryEngine) {
        this.plugin = plugin;
        this.api = api;
        this.safeModeGuard = safeModeGuard;
        this.configManager = configManager;
        this.discoveryEngine = discoveryEngine;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("mcp.admin")) {
            sender.sendMessage("§c[MCP] You don't have permission to use this command.");
            return true;
        }

        if (args.length == 0) {
            sendHelp(sender);
            return true;
        }

        return switch (args[0].toLowerCase()) {
            case "status" -> doStatus(sender);
            case "reload" -> doReload(sender);
            case "safemode" -> doSafeMode(sender, args);
            case "catalog" -> doCatalog(sender, args);
            case "rescan" -> doRescan(sender);
            case "version" -> doVersion(sender);
            default -> { sendHelp(sender); yield true; }
        };
    }

    private boolean doStatus(CommandSender sender) {
        var catalog = api.getCatalog();
        sender.sendMessage("§a[MCP] Status:");
        sender.sendMessage("§7  Version: §f" + api.getVersion());
        sender.sendMessage("§7  Capabilities: §f" + catalog.getCapabilities().size());
        sender.sendMessage("§7  Catalog v" + catalog.getCatalogVersion());
        sender.sendMessage("§7  Safe mode: §f" + (safeModeGuard.isSafeModeEnabled() ? "§cON" : "§aOFF"));
        return true;
    }

    private boolean doReload(CommandSender sender) {
        sender.sendMessage("§a[MCP] Reloading config...");
        configManager.reload();
        sender.sendMessage("§a[MCP] Config reloaded.");
        return true;
    }

    private boolean doSafeMode(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage("§c[MCP] Usage: /mcptool safemode <on|off>");
            return true;
        }
        if ("on".equalsIgnoreCase(args[1])) {
            safeModeGuard.setSafeMode(true);
            sender.sendMessage("§c[MCP] Safe mode §lENABLED§r§c — mutations blocked.");
        } else {
            safeModeGuard.setSafeMode(false);
            sender.sendMessage("§a[MCP] Safe mode §lDISABLED§r§a — mutations allowed.");
        }
        return true;
    }

    private boolean doCatalog(CommandSender sender, String[] args) {
        var catalog = api.getCatalog();
        int total = catalog.getCapabilities().size();
        sender.sendMessage("§a[MCP] Catalog v" + catalog.getCatalogVersion()
                + " — " + total + " capabilities");
        if (args.length > 1 && "list".equalsIgnoreCase(args[1])) {
            catalog.getCapabilities().stream().limit(20).forEach(cap ->
                    sender.sendMessage("§7  " + cap.getId() + " §8[" + cap.getType() + "]"));
            if (total > 20) sender.sendMessage("§7  ... and " + (total - 20) + " more");
        }
        return true;
    }

    private boolean doRescan(CommandSender sender) {
        sender.sendMessage("§a[MCP] Starting capability re-scan...");
        discoveryEngine.fullScan().thenAccept(count ->
                sender.sendMessage("§a[MCP] Scan complete: " + count + " capabilities discovered"));
        return true;
    }

    private boolean doVersion(CommandSender sender) {
        sender.sendMessage("§a[MCP] mcp-ai-tooling v" + api.getVersion());
        return true;
    }

    private void sendHelp(CommandSender sender) {
        sender.sendMessage("§6[MCP] Commands:");
        sender.sendMessage("§7  /mcptool status    §8— plugin status");
        sender.sendMessage("§7  /mcptool reload    §8— reload config");
        sender.sendMessage("§7  /mcptool safemode <on|off> §8— toggle safe mode");
        sender.sendMessage("§7  /mcptool catalog [list] §8— show catalog info");
        sender.sendMessage("§7  /mcptool rescan    §8— re-scan capabilities");
        sender.sendMessage("§7  /mcptool version   §8— plugin version");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command,
                                       String alias, String[] args) {
        if (args.length == 1) {
            return Arrays.asList("status", "reload", "safemode", "catalog", "rescan", "version");
        }
        if (args.length == 2 && "safemode".equalsIgnoreCase(args[0])) {
            return Arrays.asList("on", "off");
        }
        if (args.length == 2 && "catalog".equalsIgnoreCase(args[0])) {
            return List.of("list");
        }
        return List.of();
    }
}
