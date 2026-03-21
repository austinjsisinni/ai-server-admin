package com.mcpapi.tooling.adapter.impl;

import com.mcpapi.tooling.adapter.PluginAdapter;
import com.mcpapi.tooling.api.capability.*;
import com.mcpapi.tooling.execution.ExecutionContext;
import com.mcpapi.tooling.execution.ExecutionResult;
import com.mcpapi.tooling.util.ReflectionUtil;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * LuckPerms adapter — query/set permissions via the LuckPerms API.
 */
public class LuckPermsAdapter implements PluginAdapter {

    private static final String LP_API = "net.luckperms.api.LuckPerms";
    private static final Logger LOG = Logger.getLogger("mcp-ai-tooling");

    @Override public String targetPlugin() { return "LuckPerms"; }

    @Override
    public boolean isAvailable() {
        return ReflectionUtil.classExists(LP_API)
                && Bukkit.getPluginManager().isPluginEnabled("LuckPerms");
    }

    @Override
    public List<Capability> discoverCapabilities() {
        return List.of(
            cap("adapter.luckperms.has_permission", "luckperms.has_permission",
                "Check if a player has a permission node", CapabilityType.QUERY, true,
                List.of(CapabilityParam.required("player", "string", "Player name"),
                        CapabilityParam.required("permission", "string", "Permission node"))),
            cap("adapter.luckperms.get_groups", "luckperms.get_groups",
                "Get the groups a player belongs to", CapabilityType.QUERY, true,
                List.of(CapabilityParam.required("player", "string", "Player name")))
        );
    }

    @Override
    public CompletableFuture<ExecutionResult> execute(String action,
                                                       Map<String, Object> params,
                                                       ExecutionContext ctx) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                String playerName = (String) params.get("player");
                Player player = Bukkit.getPlayerExact(playerName);
                if (player == null) return ExecutionResult.failure("Player not online: " + playerName);

                return switch (action.toLowerCase()) {
                    case "has_permission" -> {
                        String perm = (String) params.get("permission");
                        boolean has = player.hasPermission(perm);
                        yield ExecutionResult.success(
                                Map.of("player", playerName, "permission", perm, "has", has),
                                "Permission checked");
                    }
                    case "get_groups" -> {
                        // Use LuckPerms API via reflection to avoid compile-time dep
                        Class<?> lpClass = Class.forName(LP_API);
                        var reg = Bukkit.getServicesManager().getRegistration(lpClass);
                        if (reg == null) yield ExecutionResult.failure("LuckPerms API not registered");
                        Object lp = reg.getProvider();
                        Object userManager = ReflectionUtil.invokeMethod(lp, "getUserManager",
                                new Class[0], new Object[0], LOG);
                        Object user = userManager != null ? ReflectionUtil.invokeMethod(
                                userManager, "getUser",
                                new Class[]{UUID.class}, new Object[]{player.getUniqueId()}, LOG) : null;
                        if (user == null) yield ExecutionResult.failure("LuckPerms user not found");
                        Object data = ReflectionUtil.invokeMethod(user, "data",
                                new Class[0], new Object[0], LOG);
                        // Simplified — returns serialised groups via toString
                        yield ExecutionResult.success(
                                Map.of("player", playerName, "user_data", data != null ? data.toString() : ""),
                                "Groups retrieved");
                    }
                    default -> ExecutionResult.failure("Unknown LuckPerms action: " + action);
                };
            } catch (Exception e) {
                return ExecutionResult.failure("LuckPerms error: " + e.getMessage());
            }
        });
    }

    private static Capability cap(String id, String name, String desc, CapabilityType type,
                                   boolean readOnly, List<CapabilityParam> params) {
        var b = Capability.builder().id(id).name(name).description(desc).type(type)
                .sourcePlugin("LuckPerms").requiredPermission("mcp.adapter.luckperms")
                .readOnly(readOnly).confidence("HIGH");
        for (CapabilityParam p : params) b.parameter(p);
        return b.build();
    }
}
