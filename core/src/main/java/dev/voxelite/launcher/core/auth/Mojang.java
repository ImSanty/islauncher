package dev.voxelite.launcher.core.auth;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Authenticator Mojang (T2.4), espejo de `Mojang.js`: login offline sin
 * password (UUID de 32 hex aleatorios), `/authenticate` con
 * `agent{name:"Minecraft",version:1}`, `/refresh`, `/validate` (204 → true),
 * `/invalidate` (body "" → true) y `ChangeAuthApi` como `changeAuthApi`.
 */
public final class Mojang {

    private static final Gson GSON = new Gson();
    private static final SecureRandom RANDOM = new SecureRandom();

    private String apiUrl = "https://authserver.mojang.com";
    private final HttpTransport transport;

    public Mojang() {
        this(new JdkHttpTransport());
    }

    public Mojang(HttpTransport transport) {
        this.transport = transport;
    }

    /** `ChangeAuthApi` del original. */
    public void changeAuthApi(String url) {
        apiUrl = url;
    }

    public String apiUrl() {
        return apiUrl;
    }

    /** login: sin password → cuenta offline (`meta.online=false`); con password → `/authenticate`. */
    public AuthOutcome login(String username, String password) {
        String uuid = randomHex();
        if (password == null || password.isEmpty()) {
            return AuthOutcome.success(new AuthUser(uuid, uuid, uuid, username, "{}",
                new AuthUser.Meta(false, "Mojang", null, null), null, null, null, null));
        }
        try {
            JsonObject agent = new JsonObject();
            agent.addProperty("name", "Minecraft");
            agent.addProperty("version", 1);
            JsonObject req = new JsonObject();
            req.add("agent", agent);
            req.addProperty("username", username);
            req.addProperty("password", password);
            req.addProperty("clientToken", uuid);
            req.addProperty("requestUser", true);

            HttpTransport.Response r = transport.postJson(apiUrl + "/authenticate", GSON.toJson(req), Map.of());
            JsonObject message = JsonParser.parseString(r.body()).getAsJsonObject();
            if (message.has("error")) {
                return AuthOutcome.failure(mojangError(message));
            }
            return AuthOutcome.success(onlineUser(message));
        } catch (Exception e) {
            return AuthOutcome.failure(AuthError.network(e.getMessage()));
        }
    }

    /** refresh: `/refresh` con `accessToken` + `clientToken`. */
    public AuthOutcome refresh(AuthUser acc) {
        try {
            JsonObject req = new JsonObject();
            req.addProperty("accessToken", acc.accessToken());
            req.addProperty("clientToken", acc.clientToken());
            req.addProperty("requestUser", true);

            HttpTransport.Response r = transport.postJson(apiUrl + "/refresh", GSON.toJson(req), Map.of());
            JsonObject message = JsonParser.parseString(r.body()).getAsJsonObject();
            if (message.has("error")) {
                return AuthOutcome.failure(mojangError(message));
            }
            return AuthOutcome.success(onlineUser(message));
        } catch (Exception e) {
            return AuthOutcome.failure(AuthError.network(e.getMessage()));
        }
    }

    /** validate: `status === 204`. */
    public boolean validate(AuthUser acc) {
        try {
            JsonObject req = new JsonObject();
            req.addProperty("accessToken", acc.accessToken());
            req.addProperty("clientToken", acc.clientToken());
            HttpTransport.Response r = transport.postJson(apiUrl + "/validate", GSON.toJson(req), Map.of());
            return r.status() == 204;
        } catch (Exception e) {
            return false;
        }
    }

    /** signout: `/invalidate`, body vacío → true. */
    public boolean signout(AuthUser acc) {
        try {
            JsonObject req = new JsonObject();
            req.addProperty("accessToken", acc.accessToken());
            req.addProperty("clientToken", acc.clientToken());
            HttpTransport.Response r = transport.postJson(apiUrl + "/invalidate", GSON.toJson(req), Map.of());
            return r.body().isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private AuthUser onlineUser(JsonObject message) {
        JsonObject selected = message.getAsJsonObject("selectedProfile");
        return new AuthUser(
            message.get("accessToken").getAsString(),
            message.get("clientToken").getAsString(),
            selected.get("id").getAsString(),
            selected.get("name").getAsString(),
            "{}",
            new AuthUser.Meta(true, "Mojang", null, null),
            null, null, null, null);
    }

    /** `{ error, errorMessage }` del original: message = errorMessage, raw = payload. */
    private AuthError mojangError(JsonObject message) {
        String errorMessage = message.has("errorMessage") ? message.get("errorMessage").getAsString() : null;
        return new AuthError(message.get("error").getAsString(), "Mojang", errorMessage, null, message);
    }

    private String randomHex() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
