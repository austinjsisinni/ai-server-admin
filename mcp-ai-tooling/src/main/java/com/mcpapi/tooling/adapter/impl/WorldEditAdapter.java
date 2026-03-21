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

/** WorldEdit schematic/region adapter (read-only queries). */
public class WorldEditAdapter implements PluginAdapter {

    private static final String WE_CLASS = "com.sk89q.worldedit.WorldEdit";
    private static final Logger LOG = Logger.getLogger("mcp-ai-tooling");

    @Override public String targetPlugin() { return "WorldEdit"; }

    @Override
    public boolean isAvailable() {
        return ReflectionUtil.classExists(WE_CLASS)
                && Bukkit.getPluginManager().isPluginEnabled("WorldEdit");
    }

    @Override
    public List<Capability> discoverCapabilities() {
        return List.of(
            Capability.builder()
                .id("adapter.worldedit.version")
                .name("worldedit.version")
                .description("Get the WorldEdit version")
                .type(CapabilityType.QUERY)
                .sourcePlugin("WorldEdit")
                .requiredPermission("mcp.adapter.worldedit")
                .readOnly(true).confidence("HIGH").build()
        );
    }

    @Override
    public CompletableFuture<ExecutionResult> execute(String action,
                                                       Map<String, Object> params,
                                                       ExecutionContext ctx) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                Object we = ReflectionUtil.invokeMethod(
                        Class.forName(WE_CLASS), "getInstance", new Class[0], new Object[0], LOG);
                return switch (action.toLowerCase()) {
                    case "version" -> {
                        String version = we != null
                                ? String.valueOf(ReflectionUtil.invokeMethod(we, "getVersion",
                                        new Class[0], new Object[0], LOG))
                                : "unknown";
                        yield ExecutionResult.success(Map.of("version", version), "Version retrieved");
                    }
                    default -> ExecutionResult.failure("Unknown WorldEdit action: " + action);
                };
            } catch (Exception e) {
                return ExecutionResult.failure("WorldEdit error: " + e.getMessage());
            }
        });
    }
}
