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

/** PlaceholderAPI adapter — resolve placeholders for a player. */
public class PlaceholderAPIAdapter implements PluginAdapter {

    private static final String PAPI_CLASS = "me.clip.placeholderapi.PlaceholderAPI";
    private static final Logger LOG = Logger.getLogger("mcp-ai-tooling");

    @Override public String targetPlugin() { return "PlaceholderAPI"; }

    @Override
    public boolean isAvailable() {
        return ReflectionUtil.classExists(PAPI_CLASS)
                && Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI");
    }

    @Override
    public List<Capability> discoverCapabilities() {
        return List.of(
            Capability.builder()
                .id("adapter.placeholderapi.set_placeholders")
                .name("placeholderapi.set_placeholders")
                .description("Set placeholders in a string for a player")
                .type(CapabilityType.QUERY)
                .sourcePlugin("PlaceholderAPI")
                .parameter(CapabilityParam.required("player", "string", "Player name"))
                .parameter(CapabilityParam.required("text", "string", "Text with placeholders"))
                .requiredPermission("mcp.adapter.placeholderapi")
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

                return switch (action.toLowerCase()) {
                    case "set_placeholders" -> {
                        String text = (String) params.getOrDefault("text", "");
                        String result = (String) ReflectionUtil.invokeMethod(
                                Class.forName(PAPI_CLASS), "setPlaceholders",
                                new Class[]{Player.class, String.class},
                                new Object[]{player, text}, LOG);
                        yield ExecutionResult.success(
                                Map.of("player", playerName, "result", result != null ? result : text),
                                "Placeholders set");
                    }
                    default -> ExecutionResult.failure("Unknown PlaceholderAPI action: " + action);
                };
            } catch (Exception e) {
                return ExecutionResult.failure("PlaceholderAPI error: " + e.getMessage());
            }
        });
    }
}
