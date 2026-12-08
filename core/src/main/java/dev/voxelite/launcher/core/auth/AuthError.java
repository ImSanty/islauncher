package dev.voxelite.launcher.core.auth;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;

/**
 * AuthError del original: `{ error, errorType, message?, ...extras }`. Los
 * extras del payload (`raw`) se conservan; `refresh_token` se propaga en los
 * errores de xbl/xsts/mcLogin/mcStore/mcProfile/xboxAccount como en
 * `Microsoft.getAccount`.
 */
public record AuthError(
    String error,
    @SerializedName("errorType") String errorType,
    String message,
    @SerializedName("refresh_token") String refreshToken,
    JsonObject raw) {

    public static AuthError of(String error, String errorType, JsonObject raw, String refreshToken) {
        String message = null;
        if (raw != null) {
            // error_description (AAD/oauth2) -> errorMessage (minecraftservices) ->
            // message (varios). Sin el fallback el popup de la UI quedaba EN BLANCO
            // con los errores XBL/XSTS o sintéticos (NO_MINECRAFT_*) que no traen
            // error_description (login real 2026-12-07: popup vacío tras el signin).
            for (String key : new String[] { "error_description", "errorMessage", "message" }) {
                JsonElement el = raw.get(key);
                if (el != null && el.isJsonPrimitive()) {
                    message = el.getAsString();
                    break;
                }
            }
        }
        if (message == null) {
            message = error; // el popup nunca en blanco
        }
        return new AuthError(error, errorType, message, refreshToken, raw);
    }

    public static AuthError network(String message) {
        return new AuthError(message, "network", message, null, null);
    }
}
