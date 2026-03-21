package com.mcpapi.tooling.adapter.impl;

import com.mcpapi.tooling.adapter.PluginAdapter;
import com.mcpapi.tooling.api.capability.*;
import com.mcpapi.tooling.execution.ExecutionContext;
import com.mcpapi.tooling.execution.ExecutionResult;
import com.mcpapi.tooling.util.ReflectionUtil;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * Adapter for Vault — economy and permissions bridge.
 */
public class VaultAdapter implements PluginAdapter {

    private static final String VAULT_ECONOMY_CLASS = "net.milkbowl.vault.economy.Economy";
    private static final Logger LOG = Logger.getLogger("mcp-ai-tooling");

    @Override
    public String targetPlugin() { return "Vault"; }

    @Override
    public boolean isAvailable() {
        return ReflectionUtil.classExists(VAULT_ECONOMY_CLASS)
                && Bukkit.getPluginManager().isPluginEnabled("Vault");
    }

    @Override
    public List<Capability> discoverCapabilities() {
        return List.of(
                Capability.builder()
                        .id("adapter.vault.get_balance")
                        .name("vault.get_balance")
                        .description("Get a player's economy balance via Vault")
                        .type(CapabilityType.QUERY)
                        .sourcePlugin("Vault")
                        .parameter(CapabilityParam.required("player", "string", "Player name or UUID"))
                        .requiredPermission("mcp.adapter.vault")
                        .readOnly(true).confidence("HIGH").build(),
                Capability.builder()
                        .id("adapter.vault.deposit")
                        .name("vault.deposit")
                        .description("Deposit an amount into a player's economy account via Vault")
                        .type(CapabilityType.ACTION)
                        .sourcePlugin("Vault")
                        .parameter(CapabilityParam.required("player", "string", "Player name"))
                        .parameter(CapabilityParam.required("amount", "number", "Amount to deposit"))
                        .requiredPermission("mcp.adapter.vault")
                        .readOnly(false).confidence("HIGH").build(),
                Capability.builder()
                        .id("adapter.vault.withdraw")
                        .name("vault.withdraw")
                        .description("Withdraw an amount from a player's economy account via Vault")
                        .type(CapabilityType.ACTION)
                        .sourcePlugin("Vault")
                        .parameter(CapabilityParam.required("player", "string", "Player name"))
                        .parameter(CapabilityParam.required("amount", "number", "Amount to withdraw"))
                        .requiredPermission("mcp.adapter.vault")
                        .readOnly(false).confidence("HIGH").build()
        );
    }

    @Override
    public CompletableFuture<ExecutionResult> execute(String action,
                                                       Map<String, Object> params,
                                                       ExecutionContext ctx) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                Object economy = getEconomy();
                if (economy == null) {
                    return ExecutionResult.failure("Vault economy provider not available");
                }

                String playerName = (String) params.get("player");
                if (playerName == null || playerName.isBlank()) {
                    return ExecutionResult.failure("Missing required parameter: player");
                }

                @SuppressWarnings("deprecation")
                OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayer(playerName);

                return switch (action.toLowerCase()) {
                    case "get_balance" -> {
                        double balance = (double) ReflectionUtil.invokeMethod(
                                economy, "getBalance",
                                new Class[]{OfflinePlayer.class},
                                new Object[]{offlinePlayer}, LOG);
                        yield ExecutionResult.success(
                                Map.of("player", playerName, "balance", balance),
                                "Balance retrieved");
                    }
                    case "deposit" -> {
                        double amount = ((Number) params.get("amount")).doubleValue();
                        Object response = ReflectionUtil.invokeMethod(
                                economy, "depositPlayer",
                                new Class[]{OfflinePlayer.class, double.class},
                                new Object[]{offlinePlayer, amount}, LOG);
                        boolean txSuccess = response != null && (boolean) ReflectionUtil.invokeMethod(
                                response, "transactionSuccess", new Class[0], new Object[0], LOG);
                        yield ExecutionResult.success(
                                Map.of("player", playerName, "amount", amount, "success", txSuccess),
                                txSuccess ? "Deposit successful" : "Deposit failed");
                    }
                    case "withdraw" -> {
                        double amount = ((Number) params.get("amount")).doubleValue();
                        Object response = ReflectionUtil.invokeMethod(
                                economy, "withdrawPlayer",
                                new Class[]{OfflinePlayer.class, double.class},
                                new Object[]{offlinePlayer, amount}, LOG);
                        boolean txSuccess = response != null && (boolean) ReflectionUtil.invokeMethod(
                                response, "transactionSuccess", new Class[0], new Object[0], LOG);
                        yield ExecutionResult.success(
                                Map.of("player", playerName, "amount", amount, "success", txSuccess),
                                txSuccess ? "Withdrawal successful" : "Withdrawal failed");
                    }
                    default -> ExecutionResult.failure("Unknown Vault action: " + action);
                };
            } catch (Exception e) {
                return ExecutionResult.failure("Vault error: " + e.getMessage());
            }
        });
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private Object getEconomy() {
        try {
            Class economyClass = Class.forName(VAULT_ECONOMY_CLASS);
            org.bukkit.plugin.RegisteredServiceProvider rsp =
                    Bukkit.getServicesManager().getRegistration(economyClass);
            return rsp != null ? rsp.getProvider() : null;
        } catch (Exception e) {
            return null;
        }
    }
}
