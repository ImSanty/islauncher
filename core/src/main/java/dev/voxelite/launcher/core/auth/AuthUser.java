package dev.voxelite.launcher.core.auth;

import java.util.List;

import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;

/**
 * AuthResponse con los mismos keys que `types.d.ts` del original, para que las
 * cuentas guardadas en `accounts.vdb` sean leídas por el launcher Electron.
 * `xboxAccount`/`skins`/`capes` se guardan como JsonObject crudos: xuid es
 * number y los skins conservan sus keys originales + `base64` inyectado.
 */
public record AuthUser(
    @SerializedName("access_token") String accessToken,
    @SerializedName("client_token") String clientToken,
    String uuid,
    String name,
    @SerializedName("user_properties") String userProperties,
    Meta meta,
    @SerializedName("xboxAccount") JsonObject xboxAccount,
    Profile profile,
    @SerializedName("user_info") UserInfo userInfo,
    @SerializedName("refresh_token") String refreshToken) {

    public record Meta(
        Boolean online,
        String type,
        @SerializedName("access_token_expires_in") Long accessTokenExpiresIn,
        Boolean demo) {
    }

    public record Profile(List<JsonObject> skins, List<JsonObject> capes) {
    }

    public record UserInfo(
        Long id,
        Boolean banned,
        Integer money,
        String role,
        Boolean verified) {
    }
}
