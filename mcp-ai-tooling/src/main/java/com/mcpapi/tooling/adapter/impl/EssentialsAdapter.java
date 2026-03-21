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

/** Essentials adapter — nickname, balance, teleport, etc. */
public class EssentialsAdapter implements PluginAdapter {

    private static final String ESS_CLASS = "com.earth2me.essentials.Essentials";
    private static final Logger LOG = Logger.getLogger("mcp-ai-tooling");

    @Override public String targetPlugin() { return "Essentials"; }

    @Override
    public boolean isAvailable() {
        return ReflectionUtil.classExists(ESS_CLASS)
                && Bukkit.getPluginManager().isPluginEnabled("Essentials");
    }

    @Override
    public List<Capability> discoverCapabilities() {
        return List.of(
            Capability.builder()
                .id("adapter.essentials.get_nickname")
                .name("essentials.get_nickname")
                .description("Get a player's Essentials nickname")
                .type(CapabilityType.QUERY)
                .sourcePlugin("Essentials")
                .parameter(CapabilityParam.required("player", "string", "Player name"))
                .requiredPermission("mcp.adapter.essentials")
                .readOnly(true).confidence("HIGH").build(),
            Capability.builder()
                .id("adapter.essentials.is_afk")
                .name("essentials.is_afk")
                .description("Check if a player is AFK")
                .type(CapabilityType.QUERY)
                .sourcePlugin("Essentials")
                .parameter(CapabilityParam.required("player", "string", "Player name"))
                .requiredPermission("mcp.adapter.essentials")
                .readOnly(true).confidence("HIGH").build()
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

                Object ess = Bukkit.getPluginManager().getPlugin("Essentials");

                return switch (action.toLowerCase()) {
                    case "get_nickname" -> {
                        Object essUser = ReflectionUtil.invokeMethod(ess, "getUser",
                                new Class[]{Player.class}, new Object[]{player}, LOG);
                        String nick = essUser != null ? (String) ReflectionUtil.invokeMethod(
                                essUser, "getNickname", new Class[0], new Object[0], LOG) : null;
                        yield ExecutionResult.success(
                                Map.of("player", playerName, "nickname", nick != null ? nick : playerName),
                                "Nickname retrieved");
                    }
                    case "is_afk" -> {
                        Object essUser = ReflectionUtil.invokeMethod(ess, "getUser",
                                new Class[]{Player.class}, new Object[]{player}, LOG);
                        Boolean afk = essUser != null ? (Boolean) ReflectionUtil.invokeMethod(
                                essUser, "isAfk", new Class[0], new Object[0], LOG) : null;
                        yield ExecutionResult.success(
                                Map.of("player", playerName, "afk", Boolean.TRUE.equals(afk)),
                                "AFK status retrieved");
                    }
                    default -> ExecutionResult.failure("Unknown Essentials action: " + action);
                };
            } catch (Exception e) {
                return ExecutionResult.failure("Essentials error: " + e.getMessage());
            }
        });
    }
}
