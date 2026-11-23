package dev.voxelite.launcher.core.auth;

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
        if (raw != null && raw.has("error_description")) {
            message = raw.get("error_description").getAsString();
        }
        return new AuthError(error, errorType, message, refreshToken, raw);
    }

    public static AuthError network(String message) {
        return new AuthError(message, "network", message, null, null);
    }
}
