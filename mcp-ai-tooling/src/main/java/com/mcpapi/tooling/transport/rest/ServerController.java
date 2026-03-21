package com.mcpapi.tooling.transport.rest;

import com.mcpapi.tooling.execution.ExecutionContext;
import com.mcpapi.tooling.execution.ExecutionGateway;
import com.mcpapi.tooling.util.JsonUtil;
import io.javalin.Javalin;
import io.javalin.http.Context;
import org.bukkit.Bukkit;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * GET /api/v1/server/status
 * GET /api/v1/server/players
 * GET /api/v1/server/plugins
 * GET /api/v1/ping
 * GET /api/v1/health
 */
public class ServerController {

    public void registerRoutes(Javalin app) {
        app.get("/api/v1/ping", ctx -> ctx.json(
                JsonUtil.successResponse(Map.of("pong", true, "ts", System.currentTimeMillis()),
                        UUID.randomUUID().toString(), 0L)));
        app.get("/api/v1/health", this::health);
        app.get("/api/v1/server/status", this::serverStatus);
        app.get("/api/v1/server/players", this::listPlayers);
        app.get("/api/v1/server/plugins", this::listPlugins);
    }

    private void health(Context ctx) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("status", "ok");
        data.put("online_players", Bukkit.getOnlinePlayers().size());
        data.put("max_players", Bukkit.getMaxPlayers());
        data.put("tps_approx", Bukkit.getTPS() != null ? Bukkit.getTPS()[0] : -1d);
        ctx.json(JsonUtil.successResponse(data, UUID.randomUUID().toString(), 0L));
    }

    private void serverStatus(Context ctx) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("version", Bukkit.getVersion());
        data.put("bukkit_version", Bukkit.getBukkitVersion());
        data.put("online_mode", Bukkit.getOnlineMode());
        data.put("online_players", Bukkit.getOnlinePlayers().size());
        data.put("max_players", Bukkit.getMaxPlayers());
        data.put("worlds", Bukkit.getWorlds().size());
        data.put("plugins_loaded", Bukkit.getPluginManager().getPlugins().length);
        data.put("uptime_ms", System.currentTimeMillis());
        ctx.json(JsonUtil.successResponse(data, UUID.randomUUID().toString(), 0L));
    }

    private void listPlayers(Context ctx) {
        var players = Bukkit.getOnlinePlayers().stream().map(p -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", p.getName());
            m.put("uuid", p.getUniqueId().toString());
            m.put("world", p.getWorld().getName());
            m.put("health", p.getHealth());
            m.put("game_mode", p.getGameMode().name());
            m.put("op", p.isOp());
            return m;
        }).toList();
        ctx.json(JsonUtil.successResponse(Map.of("players", players, "count", players.size()),
                UUID.randomUUID().toString(), 0L));
    }

    private void listPlugins(Context ctx) {
        var plugins = java.util.Arrays.stream(Bukkit.getPluginManager().getPlugins()).map(p -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", p.getName());
            m.put("version", p.getPluginMeta().getVersion());
            m.put("enabled", p.isEnabled());
            m.put("authors", p.getPluginMeta().getAuthors());
            return m;
        }).toList();
        ctx.json(JsonUtil.successResponse(Map.of("plugins", plugins, "count", plugins.size()),
                UUID.randomUUID().toString(), 0L));
    }
}
