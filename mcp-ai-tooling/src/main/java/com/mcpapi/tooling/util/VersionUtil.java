package com.mcpapi.tooling.util;

import org.bukkit.Bukkit;

/**
 * Server version detection utilities.
 */
public final class VersionUtil {

    private VersionUtil() {}

    public static String getServerVersion() {
        return Bukkit.getBukkitVersion();
    }

    public static boolean isPaper() {
        try {
            Class.forName("io.papermc.paper.event.player.AsyncChatEvent");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    public static boolean isFolia() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    public static int getMajorVersion() {
        String version = Bukkit.getBukkitVersion(); // e.g., "1.21-R0.1-SNAPSHOT"
        try {
            String[] parts = version.split("[.-]");
            return Integer.parseInt(parts[1]); // minor version (e.g., 21)
        } catch (Exception e) {
            return 20; // safe default
        }
    }
}
