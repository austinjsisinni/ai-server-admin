package com.mcpapi.tooling.util;

import com.google.gson.*;

import java.time.Instant;
import java.util.Map;

/**
 * JSON serialization/deserialization utilities using Gson.
 */
public final class JsonUtil {

    private static final Gson GSON = createGson();

    private JsonUtil() {}

    public static Gson createGson() {
        return new GsonBuilder()
                .disableHtmlEscaping()
                .serializeNulls()
                .registerTypeAdapter(Instant.class, (JsonSerializer<Instant>)
                        (src, type, ctx) -> new JsonPrimitive(src.toString()))
                .registerTypeAdapter(Instant.class, (JsonDeserializer<Instant>)
                        (json, type, ctx) -> Instant.parse(json.getAsString()))
                .create();
    }

    public static String toJson(Object obj) {
        return GSON.toJson(obj);
    }

    public static <T> T fromJson(String json, Class<T> clazz) {
        return GSON.fromJson(json, clazz);
    }

    public static JsonObject parseObject(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> toMap(String json) {
        return GSON.fromJson(json, Map.class);
    }

    /**
     * Build a standard success response envelope.
     */
    public static Map<String, Object> successResponse(Object data, String requestId, long durationMs) {
        return Map.of(
                "success", true,
                "data", data,
                "meta", Map.of(
                        "requestId", requestId,
                        "timestamp", Instant.now().toString(),
                        "durationMs", durationMs
                )
        );
    }

    /**
     * Build a standard error response envelope.
     */
    public static Map<String, Object> errorResponse(String code, String message,
                                                      Object details, String requestId) {
        return Map.of(
                "success", false,
                "error", Map.of(
                        "code", code,
                        "message", message,
                        "details", details != null ? details : Map.of()
                ),
                "meta", Map.of(
                        "requestId", requestId,
                        "timestamp", Instant.now().toString()
                )
        );
    }
}
