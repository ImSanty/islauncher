package dev.voxelite.launcher.core.config;

import com.google.gson.JsonElement;
import com.google.gson.annotations.SerializedName;

/**
 * Config remoto (T1.1) — esquema idéntico al config.json del servidor.
 * `online`: boolean true → Microsoft; string URL → AZauth; false → offline.
 */
public record LauncherConfig(
    @SerializedName("client_id") String clientId, // A3: contrato remoto en snake_case
    JsonElement online,
    boolean maintenance,
    @SerializedName("maintenance_message") String maintenanceMessage,
    String rss,
    @SerializedName("dataDirectory") String dataDirectory) {

    public boolean isMicrosoft() {
        return online != null && online.isJsonPrimitive() && online.getAsJsonPrimitive().isBoolean()
            && online.getAsBoolean();
    }

    public boolean isOffline() {
        return online == null
            || (online.isJsonPrimitive() && online.getAsJsonPrimitive().isBoolean() && !online.getAsBoolean());
    }

    public boolean isAzauth() {
        return online != null && online.isJsonPrimitive() && online.getAsJsonPrimitive().isString();
    }

    public String azauthUrl() {
        return isAzauth() ? online.getAsString() : null;
    }
}
