package com.mcpapi.tooling.execution.executor;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.weather.WeatherChangeEvent;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Listens to common Bukkit events and relays them to the EventSubscriptionExecutor.
 */
public class BukkitEventRelay implements Listener {

    private final EventSubscriptionExecutor executor;

    public BukkitEventRelay(EventSubscriptionExecutor executor) {
        this.executor = executor;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (!executor.isSubscribed("PlayerJoinEvent")) return;
        Map<String, Object> data = new LinkedHashMap<>();
        Map<String, Object> playerData = new LinkedHashMap<>();
        playerData.put("uuid", event.getPlayer().getUniqueId().toString());
        playerData.put("name", event.getPlayer().getName());
        data.put("player", playerData);
        data.put("joinMessage", event.joinMessage() != null
                ? net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                        .serialize(event.joinMessage())
                : "");
        executor.onEvent("PlayerJoinEvent", data);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerQuit(PlayerQuitEvent event) {
        if (!executor.isSubscribed("PlayerQuitEvent")) return;
        Map<String, Object> data = Map.of(
                "player", event.getPlayer().getName(),
                "uuid", event.getPlayer().getUniqueId().toString()
        );
        executor.onEvent("PlayerQuitEvent", data);
    }

    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerChat(AsyncPlayerChatEvent event) {
        if (!executor.isSubscribed("PlayerChatEvent")) return;
        Map<String, Object> data = new LinkedHashMap<>();
        Map<String, Object> playerData = new LinkedHashMap<>();
        playerData.put("uuid", event.getPlayer().getUniqueId().toString());
        playerData.put("name", event.getPlayer().getName());
        data.put("player", playerData);
        data.put("message", event.getMessage());
        data.put("format", event.getFormat());
        executor.onEvent("PlayerChatEvent", data);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (!executor.isSubscribed("BlockBreakEvent")) return;
        Map<String, Object> blockData = Map.of(
                "material", event.getBlock().getType().name(),
                "x", event.getBlock().getX(),
                "y", event.getBlock().getY(),
                "z", event.getBlock().getZ(),
                "world", event.getBlock().getWorld().getName()
        );
        Map<String, Object> data = Map.of(
                "player", event.getPlayer().getName(),
                "block", blockData
        );
        executor.onEvent("BlockBreakEvent", data);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (!executor.isSubscribed("BlockPlaceEvent")) return;
        Map<String, Object> blockData = Map.of(
                "material", event.getBlock().getType().name(),
                "x", event.getBlock().getX(),
                "y", event.getBlock().getY(),
                "z", event.getBlock().getZ(),
                "world", event.getBlock().getWorld().getName()
        );
        Map<String, Object> data = Map.of(
                "player", event.getPlayer().getName(),
                "block", blockData
        );
        executor.onEvent("BlockPlaceEvent", data);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDeath(EntityDeathEvent event) {
        if (!executor.isSubscribed("EntityDeathEvent")) return;
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("entityType", event.getEntity().getType().name());
        data.put("entityName", event.getEntity().customName() != null
                ? net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                        .serialize(event.getEntity().customName())
                : null);
        data.put("world", event.getEntity().getWorld().getName());
        var lastDamage = event.getEntity().getLastDamageCause();
        if (lastDamage != null && lastDamage.getEntity() instanceof org.bukkit.entity.Player killer) {
            data.put("killedBy", killer.getName());
        }
        executor.onEvent("EntityDeathEvent", data);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntitySpawn(EntitySpawnEvent event) {
        if (!executor.isSubscribed("EntitySpawnEvent")) return;
        Map<String, Object> data = Map.of(
                "entityType", event.getEntity().getType().name(),
                "uuid", event.getEntity().getUniqueId().toString(),
                "world", event.getEntity().getWorld().getName(),
                "x", event.getEntity().getLocation().getX(),
                "y", event.getEntity().getLocation().getY(),
                "z", event.getEntity().getLocation().getZ()
        );
        executor.onEvent("EntitySpawnEvent", data);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWeatherChange(WeatherChangeEvent event) {
        if (!executor.isSubscribed("WeatherChangeEvent")) return;
        Map<String, Object> data = Map.of(
                "world", event.getWorld().getName(),
                "toWeatherState", event.toWeatherState()
        );
        executor.onEvent("WeatherChangeEvent", data);
    }
}
