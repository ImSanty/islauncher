package dev.voxelite.launcher.ui.panels;

import com.google.gson.JsonObject;

/**
 * Helpers de lectura de JsonObject (Batch 3 #38): una sola copia de los
 * helpers que tenían duplicados los 3 paneles (y AppShell para str/intOrNull).
 * Bodies verbatim de los originales; los call sites no cambian vía import
 * estático.
 */
public final class JsonUtil {

    private JsonUtil() {
    }

    public static JsonObject obj(JsonObject parent, String key) {
        return parent != null && parent.has(key) && parent.get(key).isJsonObject()
            ? parent.getAsJsonObject(key) : null;
    }

    public static JsonObject ensureObj(JsonObject parent, String key) {
        JsonObject child = obj(parent, key);
        if (child == null) {
            child = new JsonObject();
            parent.add(key, child);
        }
        return child;
    }

    public static String str(JsonObject obj, String key) {
        return obj != null && obj.has(key) && !obj.get(key).isJsonNull() ? obj.get(key).getAsString() : null;
    }

    public static Integer intOrNull(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        try {
            return obj.get(key).getAsInt();
        } catch (Exception e) {
            return null;
        }
    }

    public static long longOrNull(JsonObject obj, String key) {
        Integer v = intOrNull(obj, key);
        return v != null ? v : 0;
    }

    /** Nullable: la usa SettingsPanel. */
    public static Double doubleOrNull(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        try {
            return obj.get(key).getAsDouble();
        } catch (Exception e) {
            return null;
        }
    }

    /** Con fallback: la usa HomePanel. */
    public static double doubleOrNull(JsonObject obj, String key, double fallback) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return fallback;
        }
        try {
            return obj.get(key).getAsDouble();
        } catch (Exception e) {
            return fallback;
        }
    }
}