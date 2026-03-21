package com.mcpapi.tooling.util;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandMap;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.logging.Logger;

/**
 * Safe reflection utilities.
 */
public final class ReflectionUtil {

    private ReflectionUtil() {}

    /**
     * Get the server's CommandMap via reflection.
     * Paper exposes this directly; Spigot requires reflection on CraftServer.
     */
    public static CommandMap getCommandMap() {
        // Paper 1.20+ exposes it via Bukkit.getCommandMap()
        try {
            Method m = Bukkit.getServer().getClass().getMethod("getCommandMap");
            return (CommandMap) m.invoke(Bukkit.getServer());
        } catch (NoSuchMethodException e) {
            // Fallback: Spigot CraftServer field
            try {
                Field f = Bukkit.getServer().getClass().getDeclaredField("commandMap");
                f.setAccessible(true);
                return (CommandMap) f.get(Bukkit.getServer());
            } catch (Exception ex) {
                throw new RuntimeException("Cannot access CommandMap", ex);
            }
        } catch (Exception e) {
            throw new RuntimeException("Cannot access CommandMap", e);
        }
    }

    /**
     * Safely get a field value using reflection.
     */
    public static <T> T getField(Object obj, Class<?> clazz, String fieldName) {
        try {
            Field f = clazz.getDeclaredField(fieldName);
            f.setAccessible(true);
            @SuppressWarnings("unchecked")
            T value = (T) f.get(obj);
            return value;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Check if a class is available on the classpath.
     */
    public static boolean classExists(String className) {
        try {
            Class.forName(className);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /**
     * Safely invoke a method, returning null on any error.
     */
    public static <T> T invokeMethod(Object target, String methodName, Class<?>[] paramTypes,
                                      Object[] args, Logger logger) {
        try {
            Method m = target.getClass().getMethod(methodName, paramTypes);
            @SuppressWarnings("unchecked")
            T result = (T) m.invoke(target, args);
            return result;
        } catch (Exception e) {
            if (logger != null) {
                logger.fine("[mcp-ai-tooling] Reflection invoke failed: " + methodName + " - " + e.getMessage());
            }
            return null;
        }
    }
}
