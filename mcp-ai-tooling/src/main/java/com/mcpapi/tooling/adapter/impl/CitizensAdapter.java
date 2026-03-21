package com.mcpapi.tooling.adapter.impl;

import com.mcpapi.tooling.adapter.PluginAdapter;
import com.mcpapi.tooling.api.capability.*;
import com.mcpapi.tooling.execution.ExecutionContext;
import com.mcpapi.tooling.execution.ExecutionResult;
import com.mcpapi.tooling.util.ReflectionUtil;
import org.bukkit.Bukkit;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/** Citizens NPC adapter — list, create, remove NPCs. */
public class CitizensAdapter implements PluginAdapter {

    private static final String CITIZENS_CLASS = "net.citizensnpcs.api.CitizensAPI";
    private static final Logger LOG = Logger.getLogger("mcp-ai-tooling");

    @Override public String targetPlugin() { return "Citizens"; }

    @Override
    public boolean isAvailable() {
        return ReflectionUtil.classExists(CITIZENS_CLASS)
                && Bukkit.getPluginManager().isPluginEnabled("Citizens");
    }

    @Override
    public List<Capability> discoverCapabilities() {
        return List.of(
            Capability.builder()
                .id("adapter.citizens.list_npcs")
                .name("citizens.list_npcs")
                .description("List all registered Citizens NPCs")
                .type(CapabilityType.QUERY)
                .sourcePlugin("Citizens")
                .requiredPermission("mcp.adapter.citizens")
                .readOnly(true).confidence("HIGH").build()
        );
    }

    @Override
    public CompletableFuture<ExecutionResult> execute(String action,
                                                       Map<String, Object> params,
                                                       ExecutionContext ctx) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                Object registry = ReflectionUtil.invokeMethod(
                        Class.forName(CITIZENS_CLASS), "getNPCRegistry",
                        new Class[0], new Object[0], LOG);

                return switch (action.toLowerCase()) {
                    case "list_npcs" -> {
                        if (registry == null) yield ExecutionResult.failure("Citizens registry unavailable");
                        Iterable<?> npcs = (Iterable<?>) ReflectionUtil.invokeMethod(
                                registry, "sorted", new Class[0], new Object[0], LOG);
                        List<Map<String, Object>> list = new ArrayList<>();
                        if (npcs != null) {
                            for (Object npc : npcs) {
                                int id = (int) ReflectionUtil.invokeMethod(npc, "getId",
                                        new Class[0], new Object[0], LOG);
                                String name = (String) ReflectionUtil.invokeMethod(npc, "getName",
                                        new Class[0], new Object[0], LOG);
                                list.add(Map.of("id", id, "name", name != null ? name : ""));
                            }
                        }
                        yield ExecutionResult.success(Map.of("npcs", list, "count", list.size()),
                                list.size() + " NPCs");
                    }
                    default -> ExecutionResult.failure("Unknown Citizens action: " + action);
                };
            } catch (Exception e) {
                return ExecutionResult.failure("Citizens error: " + e.getMessage());
            }
        });
    }
}
