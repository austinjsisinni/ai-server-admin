package com.mcpapi.tooling.util;

import org.bukkit.Location;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.Bukkit;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Ensures Bukkit API calls are dispatched to the correct thread.
 * On Folia, uses the region/global scheduler if available.
 */
public class MainThreadDispatcher {

    private final Plugin plugin;
    private final boolean folia;

    public MainThreadDispatcher(Plugin plugin) {
        this.plugin = plugin;
        this.folia = VersionUtil.isFolia();
    }

    /**
     * Run a supplier on the main thread (or current thread if already there).
     * Returns a CompletableFuture that completes with the result.
     */
    public <T> CompletableFuture<T> runOnMain(Supplier<T> task) {
        if (!folia && Bukkit.isPrimaryThread()) {
            // Already on main thread — run immediately
            try {
                return CompletableFuture.completedFuture(task.get());
            } catch (Throwable t) {
                return CompletableFuture.failedFuture(t);
            }
        }

        CompletableFuture<T> future = new CompletableFuture<>();

        if (folia) {
            runOnFoliaGlobal(task, future);
        } else {
            Bukkit.getScheduler().runTask(plugin, () -> {
                try {
                    future.complete(task.get());
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                }
            });
        }

        return future;
    }

    /**
     * Run a task on the main thread without a return value.
     */
    public CompletableFuture<Void> runOnMain(Runnable task) {
        return runOnMain(() -> { task.run(); return null; });
    }

    /**
     * Folia-compatible: runs on the global region scheduler.
     */
    private <T> void runOnFoliaGlobal(Supplier<T> task, CompletableFuture<T> future) {
        try {
            Object globalScheduler = Bukkit.getServer().getClass()
                    .getMethod("getGlobalRegionScheduler")
                    .invoke(Bukkit.getServer());

            globalScheduler.getClass()
                    .getMethod("run", Plugin.class, java.util.function.Consumer.class)
                    .invoke(globalScheduler, plugin, (java.util.function.Consumer<Object>) scheduledTask -> {
                        try {
                            future.complete(task.get());
                        } catch (Throwable t) {
                            future.completeExceptionally(t);
                        }
                    });
        } catch (Exception e) {
            // Fallback to Bukkit scheduler
            Bukkit.getScheduler().runTask(plugin, () -> {
                try {
                    future.complete(task.get());
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                }
            });
        }
    }

    /**
     * Folia-compatible: runs on the region scheduler for a location-bound task.
     */
    public <T> CompletableFuture<T> runOnRegion(Location location, Supplier<T> task) {
        if (!folia) return runOnMain(task);

        CompletableFuture<T> future = new CompletableFuture<>();
        try {
            Object regionScheduler = Bukkit.getServer().getClass()
                    .getMethod("getRegionScheduler")
                    .invoke(Bukkit.getServer());

            regionScheduler.getClass()
                    .getMethod("run", Plugin.class, Location.class, java.util.function.Consumer.class)
                    .invoke(regionScheduler, plugin, location, (java.util.function.Consumer<Object>) st -> {
                        try {
                            future.complete(task.get());
                        } catch (Throwable t) {
                            future.completeExceptionally(t);
                        }
                    });
        } catch (Exception e) {
            runOnFoliaGlobal(task, future);
        }
        return future;
    }
}
