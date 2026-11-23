package dev.voxelite.launcher.core.status;

import java.util.Base64;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import dev.voxelite.launcher.core.net.Http;

/**
 * Fallbacks externos (T1.7): api.mcstatus.io v2 + api.mcsrvstat.us/icon
 * → mismo modelo {icon, ping, players, online} que el SLP.
 * La dirección usa `ip:port` solo si port != 25565 (como el original).
 */
public final class ExternalStatus {

    private ExternalStatus() {
    }

    /** @return null si ambos APIs fallan (el catch → null del original). */
    public static ServerStatus fetch(String ip, int port) {
        String address = port != 25565 ? ip + ":" + port : ip;
        String icon = null;
        Integer ping = null;
        Integer players = null;
        boolean online = false;

        try {
            String body = Http.get("https://api.mcstatus.io/v2/status/java/" + address);
            JsonObject payload = JsonParser.parseString(body).getAsJsonObject();

            if (payload.has("icon") && payload.get("icon").isJsonPrimitive()) {
                String raw = payload.get("icon").getAsString();
                icon = raw.startsWith("data:image") ? raw : "data:image/png;base64," + raw;
            }

            if (payload.has("latency")) {
                JsonElement latency = payload.get("latency");
                if (latency.isJsonPrimitive() && latency.getAsJsonPrimitive().isNumber()) {
                    ping = latency.getAsInt();
                } else if (latency.isJsonObject()) {
                    for (String key : new String[] { "median", "average", "mean", "min", "max" }) {
                        if (latency.getAsJsonObject().has(key)
                            && latency.getAsJsonObject().get(key).isJsonPrimitive()
                            && latency.getAsJsonObject().get(key).getAsJsonPrimitive().isNumber()) {
                            ping = latency.getAsJsonObject().get(key).getAsInt();
                            break;
                        }
                    }
                }
            }

            if (payload.has("players") && payload.get("players").isJsonObject()) {
                JsonObject playersPayload = payload.getAsJsonObject("players");
                if (playersPayload.has("online") && isNumber(playersPayload.get("online"))) {
                    players = playersPayload.get("online").getAsInt();
                } else if (playersPayload.has("connected") && isNumber(playersPayload.get("connected"))) {
                    players = playersPayload.get("connected").getAsInt();
                } else if (playersPayload.has("sample") && playersPayload.get("sample").isJsonArray()) {
                    players = playersPayload.getAsJsonArray("sample").size();
                }
            }

            if (payload.has("online") && isBool(payload.get("online"))) {
                online = payload.get("online").getAsBoolean();
            }
        } catch (Exception e) {
            // mcstatus.io no disponible: se sigue al fallback de icon
        }

        if (icon == null) {
            try {
                byte[] bytes = Http.getBytes("https://api.mcsrvstat.us/icon/" + address);
                if (bytes != null && bytes.length > 0) {
                    icon = "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes);
                }
            } catch (Exception e) {
                // sin icon
            }
        }

        Integer normalizedPing = ping != null && ping >= 0 ? Math.max(0, Math.round(ping)) : null;
        Integer normalizedPlayers = players != null && players >= 0 ? Math.max(0, Math.round(players)) : null;
        return new ServerStatus(online, normalizedPing, normalizedPlayers, null, icon, null);
    }

    private static boolean isNumber(JsonElement element) {
        return element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber();
    }

    private static boolean isBool(JsonElement element) {
        return element.isJsonPrimitive() && element.getAsJsonPrimitive().isBoolean();
    }
}
