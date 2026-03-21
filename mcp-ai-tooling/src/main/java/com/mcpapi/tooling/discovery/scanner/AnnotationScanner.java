package com.mcpapi.tooling.discovery.scanner;

import com.mcpapi.tooling.api.annotation.*;
import com.mcpapi.tooling.api.capability.*;
import com.mcpapi.tooling.discovery.DiscoveryScanner;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * Scans plugin main classes for @McpExposed, @McpCommand, @McpAction, @McpQuery annotations.
 */
public class AnnotationScanner implements DiscoveryScanner {

    private final boolean enabled;
    private final Logger logger;

    public AnnotationScanner(boolean enabled, Logger logger) {
        this.enabled = enabled;
        this.logger = logger;
    }

    @Override public String id() { return "annotation"; }
    @Override public int priority() { return 20; }
    @Override public boolean isEnabled() { return enabled; }

    @Override
    public CompletableFuture<List<Capability>> scan() {
        return CompletableFuture.supplyAsync(() -> {
            List<Capability> caps = new ArrayList<>();
            for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) {
                if (!plugin.isEnabled()) continue;
                Class<?> clazz = plugin.getClass();
                if (!clazz.isAnnotationPresent(McpExposed.class)) continue;

                for (Method method : clazz.getMethods()) {
                    Capability cap = null;
                    if (method.isAnnotationPresent(McpCommand.class)) {
                        McpCommand ann = method.getAnnotation(McpCommand.class);
                        cap = buildCap(method, plugin, ann.name(), ann.description(),
                                ann.permission(), CapabilityType.COMMAND, false, "HIGH");
                    } else if (method.isAnnotationPresent(McpAction.class)) {
                        McpAction ann = method.getAnnotation(McpAction.class);
                        cap = buildCap(method, plugin, ann.name(), ann.description(),
                                ann.permission(), CapabilityType.ACTION, false, "HIGH");
                    } else if (method.isAnnotationPresent(McpQuery.class)) {
                        McpQuery ann = method.getAnnotation(McpQuery.class);
                        cap = buildCap(method, plugin, ann.name(), ann.description(),
                                ann.permission(), CapabilityType.QUERY, true, "HIGH");
                    }
                    if (cap != null) caps.add(cap);
                }
            }
            logger.info("[mcp-ai-tooling] AnnotationScanner: found " + caps.size() + " capabilities");
            return caps;
        });
    }

    private Capability buildCap(Method method, Plugin plugin, String name, String description,
                                  String permission, CapabilityType type, boolean readOnly, String confidence) {
        String capName = name.isBlank() ? method.getName() : name;
        String id = "annotation." + plugin.getName().toLowerCase() + "." + capName.toLowerCase();

        List<CapabilityParam> params = new ArrayList<>();
        for (Parameter p : method.getParameters()) {
            params.add(CapabilityParam.optional(p.getName(), p.getType().getSimpleName().toLowerCase(),
                    "Parameter " + p.getName(), null));
        }

        Capability.Builder builder = Capability.builder()
                .id(id)
                .name(capName)
                .description(description.isBlank() ? "Annotated method: " + method.getName() : description)
                .type(type)
                .sourcePlugin(plugin.getName())
                .resultSchema(CapabilityResult.OBJECT)
                .requiredPermission(permission.isBlank() ? "mcp.action.execute" : permission)
                .readOnly(readOnly)
                .confidence(confidence);
        params.forEach(builder::parameter);
        return builder.build();
    }
}
