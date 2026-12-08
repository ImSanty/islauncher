package dev.voxelite.launcher.core.auth;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.annotations.SerializedName;

/**
 * Authenticator Microsoft (T2.1, T2.2, T2.7), cadena OAuth2 → Xbox Live → XSTS →
 * Minecraft Services idéntica a `Microsoft.js` del original: endpoints, bodies,
 * headers, aritmética del gate de refresh y códigos de error. La UI usa el
 * flujo MSA del original (ventana Electron → navegador + pegar código, D-2.1);
 * el device code flow queda en core, sin uso por la UI desde 2026-12-07
 * (allowlist de AppIDs de Mojang, ver abajo). Los parámetros del original
 * (client_id, scope, cobrandid) se conservan en `authorizationUrl()`.
 *
 * <p><b>Dos client_ids (desde 2026-12-07, T2.7):</b>
 * <ul>
 * <li><b>Flujo MSA</b> (`authorizationUrl` + `exchangeCodeForToken`, el del
 * original): client oficial {@link #DEFAULT_CLIENT_ID} contra login.live.com.
 * Verificado funcional (login real del usuario, 2026-11-28).</li>
 * <li><b>Device flow</b> (`requestDeviceCode`/`pollDeviceCode`): app Azure del
 * usuario ({@link #DEVICE_FLOW_CLIENT_ID}) contra los endpoints AAD estándar
 * (login.microsoftonline.com/consumers). MSA no expone device flow a terceros
 * (verificación 2026-11-28: token.srf exige grant_type, grant_type=device_code
 * es solo polling, authorize.srf responde HTML/vacío). Prerrequisito:
 * "Allow public client flows" habilitado en la app Azure (Authentication);
 * sin eso el endpoint devicecode responde AADSTS70002 (verificado 2026-12-07
 * con curl). Desde 2026-12-07 la UI no lo usa: el token AAD se emite y
 * XBL/XSTS responden, pero `login_with_xbox` corta con 403 "Invalid app
 * registration" (aka.ms/AppRegInfo) porque el AppID no está en la allowlist
 * de Mojang (revisión por email en batches semanales; device flow y flujo de
 * navegador comparten AppID, así que ningún flow lo evita).</li>
 * </ul>
 * El `client_id` del config remoto (`config.clientId`) sobrescribe ambos; sin
 * él cada flujo usa su default. {@link #refresh(AuthUser)} detecta el origen de
 * la cuenta sin guardar nada extra (el esquema de `AuthUser.Meta` se comparte
 * con Electron): los refresh tokens emitidos por AAD son rechazados por
 * oauth20_token.srf con `invalid_grant` → reintenta una vez en el endpoint AAD
 * con el client de device flow; los tokens MSA conservan el comportamiento del
 * original (un solo request).
 */
public final class Microsoft {

    public static final String DEFAULT_CLIENT_ID = "00000000402b5328";
    public static final String DEFAULT_REDIRECT_URI = "https://login.live.com/oauth20_desktop.srf";
    /**
     * App Azure del usuario (T2.7) para el device flow: MSA no expone device
     * flow a terceros (ver class javadoc). Requiere "Allow public client
     * flows" habilitado en Azure (Authentication tab).
     */
    public static final String DEVICE_FLOW_CLIENT_ID = "109e74bb-1224-4c1b-9413-c5da01eaaf31";

    private static final String MSA_TOKEN_URL = "https://login.live.com/oauth20_token.srf";
    // Endpoints AAD para el device flow con el client Azure. Tenant `consumers`
    // (cuentas personales), NO `common`: con `common` una app de terceros recibe
    // AADSTS90011 al emitir el token ("The scope 'XboxLive.signin offline_access'
    // is not configured for this tenant") aunque el devicecode se emita;
    // `consumers` emite el token y el access_token es válido en la cadena
    // XBL/XSTS (verificado 2026-12-07: login real falló en `common`; launcher de
    // referencia MCUGLauncher usa `consumers` + openiddict/openiddict-core#1763).
    private static final String AAD_DEVICE_CODE_URL =
        "https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode";
    private static final String AAD_TOKEN_URL =
        "https://login.microsoftonline.com/consumers/oauth2/v2.0/token";
    private static final String SCOPE = "XboxLive.signin offline_access";

    private static final Gson GSON = new Gson();

    private final String clientId;
    /** client_id del device flow: override del config o el default Azure (T2.7). */
    private final String deviceClientId;
    private final String redirectUri;
    private final HttpTransport transport;

    public Microsoft(String clientId, String redirectUri) {
        this(clientId, redirectUri, new JdkHttpTransport());
    }

    public Microsoft(String clientId, String redirectUri, HttpTransport transport) {
        String override = clientId != null && !clientId.isEmpty() ? clientId : null;
        this.clientId = override != null ? override : DEFAULT_CLIENT_ID;
        this.deviceClientId = override != null ? override : DEVICE_FLOW_CLIENT_ID;
        this.redirectUri = redirectUri != null && !redirectUri.isEmpty() ? redirectUri : DEFAULT_REDIRECT_URI;
        this.transport = transport;
    }

    public record DeviceCode(
        @SerializedName("device_code") String deviceCode,
        @SerializedName("user_code") String userCode,
        @SerializedName("verification_uri") String verificationUri,
        @SerializedName("expires_in") long expiresIn,
        @SerializedName("interval") long interval) {
    }

    /** device_code + error (la UI muestra `user_code` y abre `verification_uri`). */
    public record DeviceOutcome(DeviceCode code, AuthError error) {
    }

    /** URL del flow con navegador del original (cobrandid y prompt incluidos). */
    public String authorizationUrl() {
        return "https://login.live.com/oauth20_authorize.srf?client_id=" + clientId
            + "&response_type=code&redirect_uri=" + redirectUri
            + "&scope=XboxLive.signin%20offline_access"
            + "&cobrandid=8058f65d-ce06-4c30-9559-473c9275a65d&prompt=select_account";
    }

    /** Paso 1 del device flow: pedir device_code (endpoint AAD, client Azure). */
    public DeviceOutcome requestDeviceCode() {
        try {
            // El endpoint devicecode de AAD no lleva grant_type: client_id + scope
            HttpTransport.Response r = transport.postForm(AAD_DEVICE_CODE_URL,
                "client_id=" + deviceClientId
                    + "&scope=" + URLEncoder.encode(SCOPE, StandardCharsets.UTF_8),
                Map.of());
            JsonObject payload = JsonParser.parseString(r.body()).getAsJsonObject();
            if (payload.has("error")) {
                return new DeviceOutcome(null,
                    AuthError.of(errorText(payload.get("error")), "oauth2", payload, null)); // A2
            }
            return new DeviceOutcome(GSON.fromJson(payload, DeviceCode.class), null);
        } catch (Exception e) {
            return new DeviceOutcome(null, AuthError.network(e.getMessage()));
        }
    }

    /**
     * Paso 2: polling del token. `authorization_pending` sigue; `slow_down`
     * suma 5s al intervalo; `expired_token`/`invalid_grant` → error.
     * `canceled` permite cancelar desde la UI (devuelve error `cancel`).
     */
    public AuthOutcome pollDeviceCode(DeviceCode code, BooleanSupplier canceled) {
        long interval = code.interval();
        long deadline = System.currentTimeMillis() + code.expiresIn() * 1000L;
        while (System.currentTimeMillis() < deadline) {
            if (canceled.getAsBoolean()) {
                return AuthOutcome.failure(new AuthError("cancel", "oauth2", null, null, null));
            }
            try {
                Thread.sleep(interval * 1000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return AuthOutcome.failure(AuthError.network("interrupted"));
            }
            try {
                HttpTransport.Response r = transport.postForm(AAD_TOKEN_URL,
                    "grant_type=device_code&client_id=" + deviceClientId
                        + "&device_code=" + code.deviceCode(),
                    Map.of());
                JsonObject payload = JsonParser.parseString(r.body()).getAsJsonObject();
                String error = payload.has("error") ? errorText(payload.get("error")) : null; // A2
                if ("authorization_pending".equals(error)) {
                    continue;
                }
                if ("slow_down".equals(error)) {
                    interval += 5;
                    continue;
                }
                if (error != null) {
                    return AuthOutcome.failure(AuthError.of(error, "oauth2", payload, null));
                }
                return getAccount(payload);
            } catch (Exception e) {
                return AuthOutcome.failure(AuthError.network(e.getMessage()));
            }
        }
        return AuthOutcome.failure(new AuthError("expired_token", "oauth2", null, null, null));
    }

    /** Flow completo: device_code + navegador del sistema + polling. */
    public AuthOutcome login() {
        DeviceOutcome d = requestDeviceCode();
        if (d.error() != null) {
            return AuthOutcome.failure(d.error());
        }
        openBrowser(d.code().verificationUri());
        return pollDeviceCode(d.code(), () -> false);
    }

    /** Intercambio authorization_code → token (flow del original con ventana). */
    public AuthOutcome exchangeCodeForToken(String code) {
        try {
            HttpTransport.Response r = transport.postForm(MSA_TOKEN_URL,
                "client_id=" + clientId + "&code=" + code
                    + "&grant_type=authorization_code&redirect_uri=" + redirectUri,
                Map.of());
            JsonObject oauth2 = JsonParser.parseString(r.body()).getAsJsonObject();
            if (oauth2.has("error")) {
                return AuthOutcome.failure(
                    AuthError.of(errorText(oauth2.get("error")), "oauth2", oauth2, null)); // A2
            }
            return getAccount(oauth2);
        } catch (Exception e) {
            return AuthOutcome.failure(AuthError.network(e.getMessage()));
        }
    }

    /** Gate del original (ms): si restan >7200 para expirar, solo se refresca el profile. */
    public AuthOutcome refresh(AuthUser acc) {
        long timeStamp = System.currentTimeMillis();
        Long expires = acc.meta() != null ? acc.meta().accessTokenExpiresIn() : null;
        if (expires != null && timeStamp < (expires - 7200)) {
            JsonObject mcLogin = new JsonObject();
            mcLogin.addProperty("access_token", acc.accessToken());
            ProfileResult p = getProfile(mcLogin);
            if (p.error() != null) {
                return AuthOutcome.failure(p.error());
            }
            AuthUser updated = new AuthUser(
                acc.accessToken(), acc.clientToken(), acc.uuid(), acc.name(),
                acc.userProperties(), acc.meta(), acc.xboxAccount(),
                new AuthUser.Profile(toList(p.skins()), toList(p.capes())),
                acc.userInfo(), acc.refreshToken());
            return AuthOutcome.success(updated);
        }
        // Origen del refresh token sin estado extra (T2.7): oauth20_token.srf
        // rechaza con invalid_grant los tokens emitidos por AAD (device flow) →
        // se reintenta una vez en el endpoint AAD con el client de device flow.
        // Las cuentas MSA conservan el comportamiento del original (1 request).
        // El original no agrega refresh_token a los errores oauth2.
        try {
            HttpTransport.Response r = transport.postForm(MSA_TOKEN_URL,
                refreshTokenBody(clientId, acc.refreshToken()), Map.of());
            JsonObject oauth2 = JsonParser.parseString(r.body()).getAsJsonObject();
            if (!oauth2.has("error")) {
                return getAccount(oauth2);
            }
            String msaError = errorText(oauth2.get("error"));
            if (!"invalid_grant".equals(msaError)) {
                return AuthOutcome.failure(AuthError.of(msaError, "oauth2", oauth2, null));
            }
            HttpTransport.Response r2 = transport.postForm(AAD_TOKEN_URL,
                refreshTokenBody(deviceClientId, acc.refreshToken()), Map.of());
            JsonObject oauth2Aad = JsonParser.parseString(r2.body()).getAsJsonObject();
            if (oauth2Aad.has("error")) {
                return AuthOutcome.failure(
                    AuthError.of(errorText(oauth2Aad.get("error")), "oauth2", oauth2Aad, null)); // A2
            }
            return getAccount(oauth2Aad);
        } catch (Exception e) {
            return AuthOutcome.failure(AuthError.network(e.getMessage()));
        }
    }

    private static String refreshTokenBody(String clientId, String refreshToken) {
        return "grant_type=refresh_token&client_id=" + clientId
            + "&refresh_token=" + refreshToken;
    }

    /** Cadena XBL → XSTS → mcLogin → mcstore → profile → xboxAccount. */
    public AuthOutcome getAccount(JsonObject oauth2) {
        String refreshToken = oauth2.has("refresh_token") ? oauth2.get("refresh_token").getAsString() : null;
        try {
            JsonObject xblReq = new JsonObject();
            JsonObject props = new JsonObject();
            props.addProperty("AuthMethod", "RPS");
            props.addProperty("SiteName", "user.auth.xboxlive.com");
            props.addProperty("RpsTicket", "d=" + oauth2.get("access_token").getAsString());
            xblReq.add("Properties", props);
            xblReq.addProperty("RelyingParty", "http://auth.xboxlive.com");
            xblReq.addProperty("TokenType", "JWT");

            HttpTransport.Response xblRes = transport.postJson("https://user.auth.xboxlive.com/user/authenticate",
                GSON.toJson(xblReq), Map.of("Accept", "application/json"));
            JsonObject xbl = JsonParser.parseString(xblRes.body()).getAsJsonObject();
            if (xbl.has("error")) {
                return AuthOutcome.failure(
                    AuthError.of(errorText(xbl.get("error")), "xbl", xbl, refreshToken)); // A2
            }

            JsonObject xstsReq = new JsonObject();
            JsonObject xstsProps = new JsonObject();
            xstsProps.addProperty("SandboxId", "RETAIL");
            JsonArray userTokens = new JsonArray();
            userTokens.add(xbl.get("Token"));
            xstsProps.add("UserTokens", userTokens);
            xstsReq.add("Properties", xstsProps);
            xstsReq.addProperty("RelyingParty", "rp://api.minecraftservices.com/");
            xstsReq.addProperty("TokenType", "JWT");

            HttpTransport.Response xstsRes = transport.postJson("https://xsts.auth.xboxlive.com/xsts/authorize",
                GSON.toJson(xstsReq), Map.of("Accept", "application/json"));
            JsonObject xsts = JsonParser.parseString(xstsRes.body()).getAsJsonObject();
            if (xsts.has("error")) {
                return AuthOutcome.failure(
                    AuthError.of(errorText(xsts.get("error")), "xsts", xsts, refreshToken)); // A2
            }

            String uhs = xbl.getAsJsonObject("DisplayClaims").getAsJsonArray("xui").get(0)
                .getAsJsonObject().get("uhs").getAsString();
            JsonObject mcReq = new JsonObject();
            mcReq.addProperty("identityToken", "XBL3.0 x=" + uhs + ";" + xsts.get("Token").getAsString());

            HttpTransport.Response mcRes = transport.postJson(
                "https://api.minecraftservices.com/authentication/login_with_xbox",
                GSON.toJson(mcReq), Map.of("Accept", "application/json"));
            JsonObject mcLogin = JsonParser.parseString(mcRes.body()).getAsJsonObject();
            if (mcLogin.has("error")) {
                return AuthOutcome.failure(
                    AuthError.of(errorText(mcLogin.get("error")), "mcLogin", mcLogin, refreshToken)); // A2
            }
            if (!mcLogin.has("username") || mcLogin.get("username").getAsString().isEmpty()) {
                return AuthOutcome.failure(
                    AuthError.of("NO_MINECRAFT_ACCOUNT", "mcLogin", mcLogin, refreshToken));
            }

            HttpTransport.Response storeRes = transport.get("https://api.minecraftservices.com/entitlements/mcstore",
                Map.of("Authorization", "Bearer " + mcLogin.get("access_token").getAsString()));
            JsonObject mcstore = JsonParser.parseString(storeRes.body()).getAsJsonObject();
            if (mcstore.has("error")) {
                return AuthOutcome.failure(
                    AuthError.of(errorText(mcstore.get("error")), "mcStore", mcstore, refreshToken)); // A2
            }
            boolean owned = false;
            if (mcstore.has("items") && mcstore.get("items").isJsonArray()) {
                for (JsonElement item : mcstore.getAsJsonArray("items")) {
                    String name = item.getAsJsonObject().get("name").getAsString();
                    if ("game_minecraft".equals(name) || "product_minecraft".equals(name)) {
                        owned = true;
                        break;
                    }
                }
            }
            if (!owned) {
                return AuthOutcome.failure(
                    AuthError.of("NO_MINECRAFT_ENTITLEMENTS", "mcStore", mcstore, refreshToken));
            }

            ProfileResult profile = getProfile(mcLogin);
            if (profile.error() != null) {
                return AuthOutcome.failure(
                    AuthError.of(profile.error().error(), "mcProfile", profile.error().raw(), refreshToken));
            }

            JsonObject xboxReq = new JsonObject();
            JsonObject xboxProps = new JsonObject();
            xboxProps.addProperty("SandboxId", "RETAIL");
            JsonArray xboxTokens = new JsonArray();
            xboxTokens.add(xbl.get("Token"));
            xboxProps.add("UserTokens", xboxTokens);
            xboxReq.add("Properties", xboxProps);
            xboxReq.addProperty("RelyingParty", "http://xboxlive.com");
            xboxReq.addProperty("TokenType", "JWT");

            HttpTransport.Response xboxRes = transport.postJson("https://xsts.auth.xboxlive.com/xsts/authorize",
                GSON.toJson(xboxReq), Map.of());
            JsonObject xbox = JsonParser.parseString(xboxRes.body()).getAsJsonObject();
            if (xbox.has("error")) {
                return AuthOutcome.failure(
                    AuthError.of(errorText(xbox.get("error")), "xboxAccount", xbox, refreshToken)); // A2
            }
            JsonObject xui = xbox.getAsJsonObject("DisplayClaims").getAsJsonArray("xui").get(0)
                .getAsJsonObject();
            JsonObject xboxAccount = new JsonObject();
            xboxAccount.add("xuid", xui.get("xid"));
            xboxAccount.add("gamertag", xui.get("gtg"));
            xboxAccount.add("ageGroup", xui.get("agg"));

            AuthUser user = new AuthUser(
                mcLogin.get("access_token").getAsString(),
                UUID.randomUUID().toString(),
                profile.profile.get("id").getAsString(),
                profile.profile.get("name").getAsString(),
                "{}",
                new AuthUser.Meta(null, "Xbox",
                    System.currentTimeMillis() + mcLogin.get("expires_in").getAsLong() * 1000L, false),
                xboxAccount,
                new AuthUser.Profile(toList(profile.skins()), toList(profile.capes())),
                null,
                refreshToken);
            return AuthOutcome.success(user);
        } catch (Exception e) {
            return AuthOutcome.failure(AuthError.network(e.getMessage()));
        }
    }

    /** GET /minecraft/profile → {id, name, skins, capes} con base64 inyectado. */
    private record ProfileResult(JsonObject profile, JsonArray skins, JsonArray capes, AuthError error) {
    }

    private ProfileResult getProfile(JsonObject mcLogin) {
        try {
            HttpTransport.Response r = transport.get("https://api.minecraftservices.com/minecraft/profile",
                Map.of("Authorization", "Bearer " + mcLogin.get("access_token").getAsString()));
            JsonObject payload = JsonParser.parseString(r.body()).getAsJsonObject();
            if (payload.has("error")) {
                return new ProfileResult(null, null, null,
                    AuthError.of(errorText(payload.get("error")), "mcProfile", payload, null)); // A2
            }
            JsonArray skins = payload.has("skins") && payload.get("skins").isJsonArray()
                ? payload.getAsJsonArray("skins") : new JsonArray();
            JsonArray capes = payload.has("capes") && payload.get("capes").isJsonArray()
                ? payload.getAsJsonArray("capes") : new JsonArray();
            addBase64(skins);
            addBase64(capes);
            JsonObject profile = new JsonObject();
            profile.add("id", payload.get("id"));
            profile.add("name", payload.get("name"));
            profile.add("skins", skins);
            profile.add("capes", capes);
            return new ProfileResult(profile, skins, capes, null);
        } catch (Exception e) {
            return new ProfileResult(null, null, null, AuthError.network(e.getMessage()));
        }
    }

    /**
     * A2: el campo `error` del payload puede venir en forma string o en forma
     * de OBJETO (`{"code":...,"message":...}` — forma real de varios fallos
     * XBL/XSTS). El original usaba un truthy check que aceptaba cualquier
     * forma conservando errorType y refresh_token; el `getAsString()` del port
     * lanzaba UnsupportedOperationException con la forma objeto y el catch
     * global lo degradaba a error de red con mensaje null.
     */
    private static String errorText(JsonElement error) {
        if (error.isJsonPrimitive()) {
            return error.getAsString();
        }
        if (error.isJsonObject()) {
            JsonObject obj = error.getAsJsonObject();
            if (obj.has("message") && obj.get("message").isJsonPrimitive()) {
                return obj.get("message").getAsString();
            }
            if (obj.has("code") && obj.get("code").isJsonPrimitive()) {
                return obj.get("code").getAsString();
            }
        }
        return error.toString();
    }

    /** `getBase64` del original: `response.ok` → base64; si no, cadena vacía. */
    private static List<JsonObject> toList(JsonArray arr) {
        List<JsonObject> out = new ArrayList<>();
        for (JsonElement el : arr) {
            out.add(el.getAsJsonObject());
        }
        return out;
    }

    private void addBase64(JsonArray items) {
        for (JsonElement el : items) {
            JsonObject o = el.getAsJsonObject();
            if (o.has("url") && !o.get("url").isJsonNull()) {
                String url = o.get("url").getAsString();
                String b64 = "";
                try {
                    HttpTransport.Response r = transport.get(url, Map.of());
                    if (r.status() >= 200 && r.status() < 300) {
                        b64 = java.util.Base64.getEncoder().encodeToString(r.bytes());
                    }
                } catch (Exception e) {
                    b64 = "";
                }
                o.addProperty("base64", "data:image/png;base64," + b64);
            }
        }
    }

    private void openBrowser(String url) {
        try {
            if (java.awt.Desktop.isDesktopSupported()) {
                java.awt.Desktop.getDesktop().browse(URI.create(url));
            }
        } catch (Exception e) {
            // la UI muestra la URL para que el usuario la abra a mano
        }
    }

    public String clientId() {
        return clientId;
    }

    public String redirectUri() {
        return redirectUri;
    }
}
