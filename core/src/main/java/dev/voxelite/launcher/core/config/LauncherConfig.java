package dev.voxelite.launcher.core.config;

import com.google.gson.JsonElement;
import com.google.gson.annotations.SerializedName;

/**
 * Config remoto (T1.1) — esquema idéntico al config.json del servidor.
 * `online`: boolean true → Microsoft; false → offline. La string URL de
 * AZauth se eliminó del alcance (2026-12-08, T4.13): el esquema remoto NO
 * cambia (lo comparte el launcher Electron) pero el port ya no la
 * interpreta — cualquier valor que no sea `true` se trata como offline.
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
        return !isMicrosoft();
    }
}