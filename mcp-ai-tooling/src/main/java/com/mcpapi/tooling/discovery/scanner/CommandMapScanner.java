package com.mcpapi.tooling.discovery.scanner;

import com.mcpapi.tooling.api.capability.*;
import com.mcpapi.tooling.discovery.DiscoveryScanner;
import com.mcpapi.tooling.util.ReflectionUtil;
import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.command.PluginCommand;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * Scans the Bukkit CommandMap for all registered commands.
 */
public class CommandMapScanner implements DiscoveryScanner {

    private final boolean enabled;
    private final Logger logger;

    public CommandMapScanner(boolean enabled, Logger logger) {
        this.enabled = enabled;
        this.logger = logger;
    }

    @Override public String id() { return "command_map"; }
    @Override public int priority() { return 10; }
    @Override public boolean isEnabled() { return enabled; }

    /** Walk the class hierarchy to find the {@code knownCommands} field. */
    @SuppressWarnings("unchecked")
    private Map<String, Command> getKnownCommands(CommandMap commandMap) {
        Class<?> clazz = commandMap.getClass();
        while (clazz != null && clazz != Object.class) {
            try {
                java.lang.reflect.Field f = clazz.getDeclaredField("knownCommands");
                f.setAccessible(true);
                return (Map<String, Command>) f.get(commandMap);
            } catch (NoSuchFieldException ignored) {
                clazz = clazz.getSuperclass();
            } catch (Exception e) {
                logger.warning("[mcp-ai-tooling] CommandMapScanner: failed to read knownCommands: " + e.getMessage());
                return null;
            }
        }
        return null;
    }

    @Override
    public CompletableFuture<List<Capability>> scan() {
        return CompletableFuture.supplyAsync(() -> {
            List<Capability> caps = new ArrayList<>();
            try {
                CommandMap commandMap = ReflectionUtil.getCommandMap();
                if (commandMap == null) {
                    logger.warning("[mcp-ai-tooling] CommandMapScanner: commandMap is null");
                    return caps;
                }

                Map<String, Command> knownCommands = getKnownCommands(commandMap);
                if (knownCommands == null) {
                    logger.warning("[mcp-ai-tooling] CommandMapScanner: knownCommands field not found on "
                            + commandMap.getClass().getName());
                    return caps;
                }

                Set<String> seen = new HashSet<>();
                for (Map.Entry<String, Command> entry : knownCommands.entrySet()) {
                    try {
                    Command cmd = entry.getValue();
                    if (cmd == null) continue;
                    String name = cmd.getName();
                    if (name == null || name.isBlank()) continue;
                    if (!seen.add(name)) continue;

                    String pluginName = "server";
                    if (cmd instanceof PluginCommand pc && pc.getPlugin() != null) {
                        pluginName = pc.getPlugin().getName();
                    }

                    List<CapabilityParam> params = new ArrayList<>();
                    params.add(CapabilityParam.required("command", "string",
                            "Full command string (e.g. '" + name + "')"));
                    String usage = cmd.getUsage();
                    if (usage != null && !usage.isBlank()) {
                        params.add(CapabilityParam.optional("args", "string",
                                "Arguments: " + usage.replace("<command>", name), ""));
                    }

                    Capability.Builder builder = Capability.builder()
                            .id("command." + name)
                            .name(name)
                            .description(cmd.getDescription() != null && !cmd.getDescription().isBlank()
                                    ? cmd.getDescription() : "Bukkit command /" + name)
                            .type(CapabilityType.COMMAND)
                            .sourcePlugin(pluginName)
                            .resultSchema(CapabilityResult.TEXT)
                            .requiredPermission("mcp.command.execute")
                            .readOnly(false)
                            .confidence("HIGH");
                    params.forEach(builder::parameter);
                    caps.add(builder.build());
                    } catch (Exception entryEx) {
                        // skip malformed command entries
                    }
                }
            } catch (Exception e) {
                logger.warning("[mcp-ai-tooling] CommandMapScanner error: " + e.getMessage());
            }

            // Log a summary line plus the full sorted list at FINE so it's visible
            // in the server log at default INFO level (summary) and debug logs (detail).
            logger.info("[mcp-ai-tooling] CommandMapScanner: found " + caps.size() + " commands");

            // Build a grouped breakdown: plugin → [commands…]
            Map<String, List<String>> byPlugin = new TreeMap<>();
            for (Capability cap : caps) {
                byPlugin
                    .computeIfAbsent(cap.getSourcePlugin(), k -> new ArrayList<>())
                    .add(cap.getName());
            }
            StringBuilder sb = new StringBuilder("[mcp-ai-tooling] Discovered commands by source:\n");
            for (Map.Entry<String, List<String>> entry : byPlugin.entrySet()) {
                List<String> names = entry.getValue();
                Collections.sort(names);
                sb.append("  [").append(entry.getKey()).append("] (")
                  .append(names.size()).append("): ")
                  .append(String.join(", ", names))
                  .append('\n');
            }
            logger.info(sb.toString().stripTrailing());

            return caps;
        });
    }
}
