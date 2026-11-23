package dev.voxelite.launcher.core.auth;

import java.net.URI;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Authenticator AZauth (T2.3), idéntico a `AZauth.js`: la base URL se resuelve
 * contra `/api/auth` y `/api/skin-api/skins` (como `new URL(...)` de Node),
 * estados `pending/2fa` → A2F, `error` → Failure, skin 404 → solo `url`.
 */
public final class AZauth {

    private static final Gson GSON = new Gson();
    /** Para bodies: `JSON.stringify` del original escribe `code: null`; Gson default lanza. */
    private static final Gson REQ_GSON = new com.google.gson.GsonBuilder().serializeNulls().create();

    private final String authUrl;
    private final String skinAPI;
    private final HttpTransport transport;

    public AZauth(String base) {
        this(base, new JdkHttpTransport());
    }

    public AZauth(String base, HttpTransport transport) {
        URI baseUri = URI.create(base);
        this.authUrl = baseUri.resolve("/api/auth").toString();
        this.skinAPI = baseUri.resolve("/api/skin-api/skins").toString();
        this.transport = transport;
    }

    /** login: `{ email, password, code }`; `pending`+`2fa` → A2F. */
    public AuthOutcome login(String username, String password, String code) {
        JsonObject req = new JsonObject();
        req.addProperty("email", username);
        req.addProperty("password", password);
        req.add("code", code == null ? com.google.gson.JsonNull.INSTANCE : GSON.toJsonTree(code));
        return handlePost(authUrl + "/authenticate", req);
    }

    /** verify: `{ access_token }` → usuario actualizado o error. */
    public AuthOutcome verify(AuthUser user) {
        JsonObject req = new JsonObject();
        req.addProperty("access_token", user.accessToken());
        return handlePost(authUrl + "/verify", req);
    }

    /** signout: `data.error` → false, si no true. */
    public boolean signout(AuthUser user) {
        try {
            JsonObject req = new JsonObject();
            req.addProperty("access_token", user.accessToken());
            HttpTransport.Response r = transport.postJson(authUrl + "/logout", GSON.toJson(req), Map.of());
            JsonObject data = JsonParser.parseString(r.body()).getAsJsonObject();
            return !data.has("error");
        } catch (Exception e) {
            return false;
        }
    }

    /** skin: GET `skinAPI/{uuid}`; 404 → `{url}`; si no, `{url, base64}`. */
    public JsonObject skin(String uuid) {
        String url = skinAPI + "/" + uuid;
        try {
            HttpTransport.Response r = transport.get(url, Map.of("Content-Type", "application/json"));
            JsonObject skin = new JsonObject();
            skin.addProperty("url", url);
            if (r.status() == 404) {
                return skin;
            }
            skin.addProperty("base64",
                "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(r.bytes()));
            return skin;
        } catch (Exception e) {
            JsonObject skin = new JsonObject();
            skin.addProperty("url", url);
            return skin;
        }
    }

    private AuthOutcome handlePost(String url, JsonObject body) {
        try {
            HttpTransport.Response r = transport.postJson(url, REQ_GSON.toJson(body), Map.of());
            JsonObject data = JsonParser.parseString(r.body()).getAsJsonObject();
            String status = str(data, "status");
            String reason = str(data, "reason");
            if ("pending".equals(status) && "2fa".equals(reason)) {
                return AuthOutcome.a2f();
            }
            if ("error".equals(status)) {
                // `{ error: true, reason, message }` del original: reason queda en raw
                return AuthOutcome.failure(new AuthError("true", "AZauth", str(data, "message"), null, data));
            }
            AuthUser user = new AuthUser(
                data.get("access_token").getAsString(),
                data.get("uuid").getAsString(),
                data.get("uuid").getAsString(),
                data.get("username").getAsString(),
                "{}",
                new AuthUser.Meta(false, "AZauth", null, null),
                null,
                new AuthUser.Profile(List.of(skin(str(data, "id"))), null),
                new AuthUser.UserInfo(lng(data, "id"), bool(data, "banned"),
                    integer(data, "money"), str(data, "role"), bool(data, "email_verified")),
                null);
            return AuthOutcome.success(user);
        } catch (Exception e) {
            return AuthOutcome.failure(AuthError.network(e.getMessage()));
        }
    }

    private static String str(JsonObject o, String key) {
        JsonElement el = o.get(key);
        return el == null || el.isJsonNull() ? null : el.getAsString();
    }

    private static Long lng(JsonObject o, String key) {
        JsonElement el = o.get(key);
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber() ? el.getAsLong() : null;
    }

    private static Integer integer(JsonObject o, String key) {
        JsonElement el = o.get(key);
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber() ? el.getAsInt() : null;
    }

    private static Boolean bool(JsonObject o, String key) {
        JsonElement el = o.get(key);
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isBoolean() ? el.getAsBoolean() : null;
    }

    public String authUrl() {
        return authUrl;
    }

    public String skinAPI() {
        return skinAPI;
    }
}
