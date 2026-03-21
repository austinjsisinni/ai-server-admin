package com.mcpapi.tooling.execution.executor;

import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.api.capability.CapabilityType;
import com.mcpapi.tooling.execution.ExecutionContext;
import com.mcpapi.tooling.execution.ExecutionResult;
import com.mcpapi.tooling.security.authz.AclManager;
import com.mcpapi.tooling.util.MainThreadDispatcher;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * Executes server commands via the Bukkit CommandMap.
 * Commands run on the main thread through MainThreadDispatcher.
 */
public class CommandExecutor implements ActionExecutor {

    private final MainThreadDispatcher dispatcher;
    private final AclManager aclManager;
    private final Logger logger;

    public CommandExecutor(MainThreadDispatcher dispatcher, AclManager aclManager, Logger logger) {
        this.dispatcher = dispatcher;
        this.aclManager = aclManager;
        this.logger = logger;
    }

    @Override
    public Set<CapabilityType> supportedTypes() {
        return Set.of(CapabilityType.COMMAND);
    }

    @Override
    public CompletableFuture<ExecutionResult> execute(ExecutionContext ctx, Capability capability,
                                                       Map<String, Object> params) {
        String command = (String) params.get("command");
        if (command == null || command.isBlank()) {
            return CompletableFuture.completedFuture(
                    ExecutionResult.failure("Missing required parameter: command"));
        }

        // Strip leading slash
        if (command.startsWith("/")) command = command.substring(1);

        // ACL check
        if (!aclManager.isCommandAllowed(command)) {
            return CompletableFuture.completedFuture(
                    ExecutionResult.failure("Command is blacklisted: " + command.split(" ")[0]));
        }

        final String finalCommand = command;
        long start = System.currentTimeMillis();

        return dispatcher.runOnMain(() -> {
            try {
                // Try with output-capturing sender first; fall back to console sender
                // (some vanilla commands like /say require CraftBukkit-internal interfaces)
                CapturingCommandSender sender = new CapturingCommandSender();
                boolean success;
                String output;
                try {
                    success = Bukkit.dispatchCommand(sender, finalCommand);
                    output = String.join("\n", sender.getOutput());
                } catch (Exception e) {
                    logger.fine("[mcp-ai-tooling] Retrying command with console sender: " + e.getMessage());
                    success = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), finalCommand);
                    output = "";
                }
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("command", finalCommand);
                data.put("success", success);
                data.put("output", output);

                return ExecutionResult.success(data, success ? "Command executed" : "Command failed");
            } catch (Exception e) {
                logger.warning("[mcp-ai-tooling] Command execution error: " + e.getMessage());
                return ExecutionResult.failure("Command execution failed: " + e.getMessage());
            }
        });
    }

    /**
     * A fake CommandSender that captures output.
     */
    private static class CapturingCommandSender implements org.bukkit.command.CommandSender {
        private final List<String> output = new ArrayList<>();
        private final org.bukkit.permissions.PermissionAttachment attachment;

        CapturingCommandSender() {
            this.attachment = null;
        }

        @Override public void sendMessage(String message) { output.add(message); }
        @Override public void sendMessage(String... messages) { Collections.addAll(output, messages); }
        @Override public org.bukkit.Server getServer() { return Bukkit.getServer(); }
        @Override public String getName() { return "mcp-agent"; }
        @Override public net.kyori.adventure.text.Component name() { return net.kyori.adventure.text.Component.text("mcp-agent"); }
        @Override public boolean isPermissionSet(String name) { return true; }
        @Override public boolean isPermissionSet(org.bukkit.permissions.Permission perm) { return true; }
        @Override public boolean hasPermission(String name) { return true; }
        @Override public boolean hasPermission(org.bukkit.permissions.Permission perm) { return true; }
        @Override public org.bukkit.permissions.PermissionAttachment addAttachment(Plugin plugin, String name, boolean value) { return null; }
        @Override public org.bukkit.permissions.PermissionAttachment addAttachment(Plugin plugin) { return null; }
        @Override public org.bukkit.permissions.PermissionAttachment addAttachment(Plugin plugin, String name, boolean value, int ticks) { return null; }
        @Override public org.bukkit.permissions.PermissionAttachment addAttachment(Plugin plugin, int ticks) { return null; }
        @Override public void removeAttachment(org.bukkit.permissions.PermissionAttachment attachment) {}
        @Override public void recalculatePermissions() {}
        @Override public java.util.Set<org.bukkit.permissions.PermissionAttachmentInfo> getEffectivePermissions() { return Set.of(); }
        @Override public boolean isOp() { return true; }
        @Override public void setOp(boolean value) {}
        @Override public void sendMessage(net.kyori.adventure.text.Component message) {
            output.add(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(message));
        }
        @Override @SuppressWarnings("deprecation") public void sendMessage(java.util.UUID sender, String... messages) { Collections.addAll(output, messages); }
        @Override @SuppressWarnings("deprecation") public void sendMessage(java.util.UUID sender, String message) { output.add(message); }
        @Override public org.bukkit.command.CommandSender.Spigot spigot() { return new org.bukkit.command.CommandSender.Spigot(); }

        public List<String> getOutput() { return output; }
    }
}
