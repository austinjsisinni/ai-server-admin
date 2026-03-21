package com.mcpapi.tooling.adapter.generic;

import com.mcpapi.tooling.adapter.PluginAdapter;
import com.mcpapi.tooling.api.capability.*;
import com.mcpapi.tooling.execution.ExecutionContext;
import com.mcpapi.tooling.execution.ExecutionResult;
import com.mcpapi.tooling.util.ReflectionUtil;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * Fallback adapter that discovers public methods on the main class of any
 * plugin not covered by a dedicated adapter.
 */
public class GenericReflectionAdapter implements PluginAdapter {

    private static final Logger LOG = Logger.getLogger("mcp-ai-tooling");

    private final Plugin targetPlugin;

    public GenericReflectionAdapter(Plugin targetPlugin) {
        this.targetPlugin = targetPlugin;
    }

    @Override public String targetPlugin() { return targetPlugin.getName(); }

    @Override
    public boolean isAvailable() {
        return Bukkit.getPluginManager().isPluginEnabled(targetPlugin.getName());
    }

    @Override
    public List<Capability> discoverCapabilities() {
        List<Capability> caps = new ArrayList<>();
        String pluginName = targetPlugin.getName();

        for (Method method : targetPlugin.getClass().getMethods()) {
            if (!Modifier.isPublic(method.getModifiers())) continue;
            if (method.getDeclaringClass() == Object.class) continue;
            // Only no-arg methods for safety
            if (method.getParameterCount() != 0) continue;

            String id = "adapter." + pluginName.toLowerCase() + "." + method.getName().toLowerCase();
            caps.add(Capability.builder()
                    .id(id)
                    .name(pluginName.toLowerCase() + "." + method.getName())
                    .description("Auto-discovered: " + method.getName() + "() on " + pluginName)
                    .type(CapabilityType.QUERY)
                    .sourcePlugin(pluginName)
                    .requiredPermission("mcp.adapter.generic")
                    .readOnly(true)
                    .confidence("LOW")
                    .build());
        }
        return caps;
    }

    @Override
    public CompletableFuture<ExecutionResult> execute(String action,
                                                       Map<String, Object> params,
                                                       ExecutionContext ctx) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                Method method = targetPlugin.getClass().getMethod(action);
                Object result = method.invoke(targetPlugin);
                return ExecutionResult.success(
                        Map.of("result", result != null ? result.toString() : "null"),
                        "Invoked " + action);
            } catch (Exception e) {
                return ExecutionResult.failure("Generic adapter error: " + e.getMessage());
            }
        });
    }
}
