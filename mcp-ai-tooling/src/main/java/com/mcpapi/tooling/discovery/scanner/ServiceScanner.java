package com.mcpapi.tooling.discovery.scanner;

import com.mcpapi.tooling.api.capability.*;
import com.mcpapi.tooling.discovery.DiscoveryScanner;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * Scans Bukkit ServicesManager for registered service providers
 * and exposes their public methods as SERVICE capabilities.
 */
public class ServiceScanner implements DiscoveryScanner {

    private final boolean enabled;
    private final Logger logger;

    public ServiceScanner(boolean enabled, Logger logger) {
        this.enabled = enabled;
        this.logger = logger;
    }

    @Override public String id() { return "service"; }
    @Override public int priority() { return 30; }
    @Override public boolean isEnabled() { return enabled; }

    @Override
    public CompletableFuture<List<Capability>> scan() {
        return CompletableFuture.supplyAsync(() -> {
            List<Capability> caps = new ArrayList<>();
            try {
                Collection<Class<?>> services = Bukkit.getServicesManager().getKnownServices();
                for (Class<?> serviceClass : services) {
                    var reg = Bukkit.getServicesManager().getRegistration(serviceClass);
                    if (reg == null) continue;
                    Plugin plugin = reg.getPlugin();

                    for (Method method : serviceClass.getMethods()) {
                        if (!Modifier.isPublic(method.getModifiers())) continue;
                        if (method.getDeclaringClass() == Object.class) continue;

                        String id = "service." + serviceClass.getSimpleName().toLowerCase()
                                + "." + method.getName().toLowerCase();
                        caps.add(Capability.builder()
                                .id(id)
                                .name(serviceClass.getSimpleName() + "." + method.getName())
                                .description("Service method: " + serviceClass.getName() + "#" + method.getName())
                                .type(CapabilityType.SERVICE)
                                .sourcePlugin(plugin.getName())
                                .resultSchema(CapabilityResult.OBJECT)
                                .requiredPermission("mcp.service.query")
                                .readOnly(true)
                                .confidence("MEDIUM")
                                .build());
                    }
                }
            } catch (Exception e) {
                logger.warning("[mcp-ai-tooling] ServiceScanner error: " + e.getMessage());
            }
            logger.info("[mcp-ai-tooling] ServiceScanner: found " + caps.size() + " service capabilities");
            return caps;
        });
    }
}
