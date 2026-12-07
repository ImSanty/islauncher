package dev.voxelite.launcher.core.auth;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

/** T2.6: cadena device-code + XBL/XSTS/mcLogin/mcstore/profile/xboxAccount. */
class MicrosoftAuthTest {

    private static final String DEVICECODE = "{\"device_code\":\"dc1\",\"user_code\":\"ABCD-1234\","
        + "\"verification_uri\":\"https://microsoft.com/link\",\"expires_in\":900,\"interval\":0}";
    private static final String TOKEN = "{\"access_token\":\"msa_token\",\"refresh_token\":\"msa_refresh\"}";
    private static final String XBL = "{\"Token\":\"xbl_token\",\"DisplayClaims\":{\"xui\":[{\"uhs\":\"uhs123\"}]}}";
    private static final String XSTS = "{\"Token\":\"xsts_token\"}";
    private static final String MCLOGIN = "{\"access_token\":\"mc_token\",\"expires_in\":86400,\"username\":\"Steve\"}";
    private static final String MCSTORE = "{\"items\":[{\"name\":\"game_minecraft\"}]}";
    private static final String PROFILE = "{\"id\":\"abc-uuid\",\"name\":\"Steve\","
        + "\"skins\":[{\"id\":\"std\",\"url\":\"https://skin.example/std\"}],\"capes\":[]}";
    private static final String XBOX = "{\"Token\":\"xsts2\",\"DisplayClaims\":{\"xui\":"
        + "[{\"gtg\":\"SteveG\",\"agg\":\"0\",\"xid\":2535423982381234}]}}";

    /** Cadena XBL→XSTS→mcLogin→mcstore→profile→skin→xbox (8 respuestas). */
    private static FakeTransport chain() {
        return new FakeTransport()
            .respond(200, XBL)
            .respond(200, XSTS)
            .respond(200, MCLOGIN)
            .respond(200, MCSTORE)
            .respond(200, PROFILE)
            .respondBytes(200, "PNG".getBytes(StandardCharsets.UTF_8))
            .respond(200, XBOX);
    }

    private static FakeTransport fullChain() {
        // respondFirst: la última agregada se consume primero → DEVICECODE, TOKEN, cadena
        return chain().respondFirst(200, TOKEN).respondFirst(200, DEVICECODE);
    }

    @Test
    void deviceFlowCadenaCompleta() {
        FakeTransport t = fullChain();
        Microsoft m = new Microsoft(null, null, t);

        Microsoft.DeviceOutcome d = m.requestDeviceCode();
        assertNull(d.error());
        assertEquals("ABCD-1234", d.code().userCode());

        AuthOutcome outcome = m.pollDeviceCode(d.code(), () -> false);
        assertTrue(outcome instanceof AuthOutcome.Success);
        AuthUser user = ((AuthOutcome.Success) outcome).user();

        assertEquals("mc_token", user.accessToken());
        assertEquals("abc-uuid", user.uuid());
        assertEquals("Steve", user.name());
        assertEquals("{}", user.userProperties());
        assertEquals("msa_refresh", user.refreshToken());
        assertEquals("Xbox", user.meta().type());
        assertNull(user.meta().online());
        assertEquals(Boolean.FALSE, user.meta().demo());
        assertTrue(user.meta().accessTokenExpiresIn() > System.currentTimeMillis());
        assertEquals(2535423982381234L, user.xboxAccount().get("xuid").getAsLong());
        assertEquals("SteveG", user.xboxAccount().get("gamertag").getAsString());
        assertEquals("0", user.xboxAccount().get("ageGroup").getAsString());
        assertEquals(1, user.profile().skins().size());
        assertEquals("data:image/png;base64,"
            + java.util.Base64.getEncoder().encodeToString("PNG".getBytes(StandardCharsets.UTF_8)),
            user.profile().skins().get(0).get("base64").getAsString());

        // bodies y headers de la cadena, en orden (T2.7: el device flow va a los
        // endpoints AAD con el client Azure, no a MSA con el client oficial)
        assertEquals("POST", t.requests().get(0).method());
        assertEquals("https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode",
            t.requests().get(0).url());
        assertTrue(t.postBody(0).contains("client_id=" + Microsoft.DEVICE_FLOW_CLIENT_ID));
        assertTrue(t.postBody(0).contains("scope=XboxLive.signin+offline_access"));
        assertFalse(t.postBody(0).contains("grant_type"),
            "el endpoint devicecode de AAD no lleva grant_type");
        assertEquals("https://login.microsoftonline.com/consumers/oauth2/v2.0/token",
            t.requests().get(1).url());
        assertTrue(t.postBody(1).contains("grant_type=device_code"));
        assertTrue(t.postBody(1).contains("device_code=dc1"));
        assertTrue(t.postBody(1).contains("client_id=" + Microsoft.DEVICE_FLOW_CLIENT_ID));
        // bodies JSON se parsean (Gson escapa '=' como = al serializar)
        JsonObject xblReq = new Gson().fromJson(t.postBody(2), JsonObject.class);
        assertEquals("d=msa_token", xblReq.getAsJsonObject("Properties").get("RpsTicket").getAsString());
        assertEquals("http://auth.xboxlive.com", xblReq.get("RelyingParty").getAsString());
        JsonObject xstsReq = new Gson().fromJson(t.postBody(3), JsonObject.class);
        assertEquals("rp://api.minecraftservices.com/", xstsReq.get("RelyingParty").getAsString());
        assertEquals("RETAIL", xstsReq.getAsJsonObject("Properties").get("SandboxId").getAsString());
        JsonObject mcReq = new Gson().fromJson(t.postBody(4), JsonObject.class);
        assertEquals("XBL3.0 x=uhs123;xsts_token", mcReq.get("identityToken").getAsString());
        assertEquals("GET", t.requests().get(5).method());
        assertTrue(t.requests().get(5).url().contains("entitlements/mcstore"));
        assertTrue(t.requests().get(6).url().contains("minecraft/profile"));
        // segunda llamada XSTS (xboxAccount) con RelyingParty xboxlive.com
        JsonObject xboxReq = new Gson().fromJson(t.postBody(8), JsonObject.class);
        assertEquals("http://xboxlive.com", xboxReq.get("RelyingParty").getAsString());
    }

    @Test
    void sinCuentaMinecraftPropagaRefreshToken() {
        // oauth2 se pasa parseado (no se fetchea): la cola empieza en XBL
        FakeTransport t = new FakeTransport()
            .respond(200, XBL)
            .respond(200, XSTS)
            .respond(200, "{\"access_token\":\"mc_token\",\"expires_in\":86400}");
        Microsoft m = new Microsoft(null, null, t);

        JsonObject oauth2 = new Gson().fromJson(TOKEN, JsonObject.class);
        AuthOutcome outcome = m.getAccount(oauth2);
        assertTrue(outcome instanceof AuthOutcome.Failure);
        AuthError err = ((AuthOutcome.Failure) outcome).error();
        assertEquals("NO_MINECRAFT_ACCOUNT", err.error());
        assertEquals("mcLogin", err.errorType());
        assertEquals("msa_refresh", err.refreshToken());
    }

    @Test
    void sinEntitlements() {
        FakeTransport t = new FakeTransport()
            .respond(200, XBL)
            .respond(200, XSTS)
            .respond(200, MCLOGIN)
            .respond(200, "{\"items\":[{\"name\":\"codec\"}]}");
        Microsoft m = new Microsoft(null, null, t);
        AuthOutcome outcome = m.getAccount(new Gson().fromJson(TOKEN, JsonObject.class));
        AuthError err = ((AuthOutcome.Failure) outcome).error();
        assertEquals("NO_MINECRAFT_ENTITLEMENTS", err.error());
        assertEquals("mcStore", err.errorType());
    }

    @Test
    void xblLlevaRefreshToken() {
        FakeTransport t = new FakeTransport().respond(200, "{\"error\":\"XboxLiveAuthFailure\"}");
        Microsoft m = new Microsoft(null, null, t);
        AuthError err = ((AuthOutcome.Failure) m.getAccount(new Gson().fromJson(TOKEN, JsonObject.class)))
            .error();
        assertEquals("xbl", err.errorType());
        assertEquals("msa_refresh", err.refreshToken());
        assertEquals("XboxLiveAuthFailure", err.error(), "la forma string se conserva tal cual");
    }

    @Test
    void errorXblEnFormaObjetoConservaErrorTypeYRefreshToken() {
        // A2: varios fallos XBL/XSTS vienen como {"error":{code,message}}; el
        // getAsString() del port lanzaba UnsupportedOperationException → catch
        // global → AuthError.network(null) (error de red genérico, refresh_token
        // perdido). El original (truthy check) aceptaba cualquier forma.
        FakeTransport t = new FakeTransport()
            .respond(200, "{\"error\":{\"code\":\"XboxLiveAuthFailure\",\"message\":\"Auth failed\"}}");
        Microsoft m = new Microsoft(null, null, t);
        AuthError err = ((AuthOutcome.Failure) m.getAccount(new Gson().fromJson(TOKEN, JsonObject.class)))
            .error();
        assertEquals("xbl", err.errorType(), "no se degrada a 'network'");
        assertEquals("msa_refresh", err.refreshToken());
        assertEquals("Auth failed", err.error());
        assertNotNull(err.raw(), "el payload raw se conserva");
    }

    @Test
    void errorObjetoSinMessageUsaCode() {
        FakeTransport t = new FakeTransport().respond(200, "{\"error\":{\"code\":2148916233}}");
        Microsoft m = new Microsoft(null, null, t);
        AuthError err = ((AuthOutcome.Failure) m.getAccount(new Gson().fromJson(TOKEN, JsonObject.class)))
            .error();
        assertEquals("xbl", err.errorType());
        assertEquals("2148916233", err.error(), "sin message cae al code");
    }

    @Test
    void errorXstsEnFormaObjetoNoSeDegradaANetwork() {
        FakeTransport t = new FakeTransport()
            .respond(200, XBL)
            .respond(200, "{\"error\":{\"code\":\"XstsInvalidRpsToken\",\"message\":\"Invalid RPS token\"}}");
        Microsoft m = new Microsoft(null, null, t);
        AuthError err = ((AuthOutcome.Failure) m.getAccount(new Gson().fromJson(TOKEN, JsonObject.class)))
            .error();
        assertEquals("xsts", err.errorType());
        assertEquals("Invalid RPS token", err.error());
        assertEquals("msa_refresh", err.refreshToken());
    }

    @Test
    void refreshGateRefrescaSoloProfile() {
        long expires = System.currentTimeMillis() + 86400_000L;
        AuthUser acc = new AuthUser("mc_token", "ct", "abc-uuid", "Steve", "{}",
            new AuthUser.Meta(null, "Xbox", expires, false),
            null, new AuthUser.Profile(java.util.List.of(), java.util.List.of()), null, "msa_refresh");

        FakeTransport t = new FakeTransport()
            .respond(200, PROFILE)
            .respondBytes(200, "PNG".getBytes(StandardCharsets.UTF_8));
        Microsoft m = new Microsoft(null, null, t);

        AuthOutcome outcome = m.refresh(acc);
        AuthUser updated = ((AuthOutcome.Success) outcome).user();
        assertEquals("mc_token", updated.accessToken());
        assertEquals(1, updated.profile().skins().size());
        // gate: solo profile (y su skin), nunca el endpoint de token
        assertEquals(2, t.requests().size());
        assertTrue(t.requests().get(0).url().contains("minecraft/profile"));
        assertTrue(t.requests().get(1).url().contains("skin.example"));
        assertTrue(t.requests().stream().noneMatch(r -> r.url().contains("oauth20_token.srf")));
    }

    @Test
    void refreshTokenCuandoExpirado() {
        long expires = System.currentTimeMillis() - 10_000L;
        AuthUser acc = new AuthUser("mc_token", "ct", "abc-uuid", "Steve", "{}",
            new AuthUser.Meta(null, "Xbox", expires, false),
            null, null, null, "msa_refresh");

        FakeTransport t = chain().respondFirst(200, TOKEN);
        Microsoft m = new Microsoft(null, null, t);
        AuthOutcome outcome = m.refresh(acc);
        assertTrue(t.requests().get(0).url().contains("oauth20_token.srf"));
        assertTrue(t.postBody(0).contains("grant_type=refresh_token"));
        assertTrue(t.postBody(0).contains("refresh_token=msa_refresh"));
        assertTrue(outcome instanceof AuthOutcome.Success);
        assertTrue(t.requests().stream().noneMatch(r -> r.url().contains("login.microsoftonline.com")),
            "cuenta MSA: sin reintento AAD (paridad con el original, 1 request)");
    }

    /** T2.7: polling del device flow contra el endpoint AAD con el client del config. */
    @Test
    void pollingDelDeviceCodeVaAAADConClientIdDelConfig() {
        FakeTransport t = new FakeTransport()
            .respond(200, "{\"error\":\"authorization_pending\"}");
        Microsoft m = new Microsoft("mi-client-config", null, t);
        Microsoft.DeviceCode code =
            new Microsoft.DeviceCode("dc1", "ABCD-1234", "https://microsoft.com/link", 900, 0);

        AtomicInteger checks = new AtomicInteger();
        AuthOutcome outcome = m.pollDeviceCode(code, () -> checks.incrementAndGet() > 1);
        assertTrue(outcome instanceof AuthOutcome.Failure);
        assertEquals("cancel", ((AuthOutcome.Failure) outcome).error().error());
        assertEquals(1, t.requests().size());
        assertEquals("https://login.microsoftonline.com/consumers/oauth2/v2.0/token",
            t.requests().get(0).url());
        assertTrue(t.postBody(0).contains("grant_type=device_code"));
        assertTrue(t.postBody(0).contains("client_id=mi-client-config"));
        assertTrue(t.postBody(0).contains("device_code=dc1"));
    }

    /** T2.7: refresh de cuenta AAD (device flow): MSA responde invalid_grant → reintento AAD. */
    @Test
    void refreshCuentaAadReintentaEnAadCuandoMsaDevuelveInvalidGrant() {
        long expires = System.currentTimeMillis() - 10_000L;
        AuthUser acc = new AuthUser("mc_token", "ct", "abc-uuid", "Steve", "{}",
            new AuthUser.Meta(null, "Xbox", expires, false),
            null, null, null, "aad_refresh");

        // cola: invalid_grant (MSA) → TOKEN (AAD) → cadena getAccount
        FakeTransport t = chain()
            .respondFirst(200, TOKEN)
            .respondFirst(200, "{\"error\":\"invalid_grant\",\"error_description\":\"AADSTS70000\"}");
        Microsoft m = new Microsoft(null, null, t);
        AuthOutcome outcome = m.refresh(acc);
        assertTrue(outcome instanceof AuthOutcome.Success);
        assertEquals(9, t.requests().size(), "1 MSA + 1 AAD + 7 de la cadena");
        assertTrue(t.requests().get(0).url().contains("oauth20_token.srf"));
        assertTrue(t.postBody(0).contains("client_id=" + Microsoft.DEFAULT_CLIENT_ID));
        assertTrue(t.postBody(0).contains("refresh_token=aad_refresh"));
        assertTrue(t.requests().get(1).url()
            .equals("https://login.microsoftonline.com/consumers/oauth2/v2.0/token"));
        assertTrue(t.postBody(1).contains("client_id=" + Microsoft.DEVICE_FLOW_CLIENT_ID));
        assertTrue(t.postBody(1).contains("refresh_token=aad_refresh"));
    }

    /** T2.7: un error MSA que no es invalid_grant no dispara el reintento AAD. */
    @Test
    void refreshErrorNoInvalidGrantNoReintentaEnAad() {
        long expires = System.currentTimeMillis() - 10_000L;
        AuthUser acc = new AuthUser("mc_token", "ct", "abc-uuid", "Steve", "{}",
            new AuthUser.Meta(null, "Xbox", expires, false),
            null, null, null, "msa_refresh");

        FakeTransport t = new FakeTransport()
            .respond(200, "{\"error\":\"invalid_client\",\"error_description\":\"AADSTS700016\"}");
        Microsoft m = new Microsoft(null, null, t);
        AuthError err = ((AuthOutcome.Failure) m.refresh(acc)).error();
        assertEquals("invalid_client", err.error());
        assertEquals(1, t.requests().size(), "sin reintento AAD");
    }

    @Test
    void roundTripVdbConservaKeysDelOriginal() {
        FakeTransport t = fullChain();
        Microsoft m = new Microsoft(null, null, t);
        AuthUser user = ((AuthOutcome.Success) m.pollDeviceCode(m.requestDeviceCode().code(), () -> false))
            .user();

        String json = new Gson().toJson(user);
        JsonObject obj = new Gson().fromJson(json, JsonObject.class);
        // keys exactos del AuthResponse del original (accounts.vdb lo lee Electron)
        assertTrue(obj.has("access_token"));
        assertTrue(obj.has("client_token"));
        assertTrue(obj.has("uuid"));
        assertTrue(obj.has("name"));
        assertTrue(obj.has("user_properties"));
        assertTrue(obj.has("refresh_token"));
        JsonObject meta = obj.getAsJsonObject("meta");
        assertEquals("Xbox", meta.get("type").getAsString());
        assertTrue(meta.get("access_token_expires_in").getAsJsonPrimitive().isNumber());
        assertFalse(meta.has("online"));
        JsonObject xbox = obj.getAsJsonObject("xboxAccount");
        assertTrue(xbox.get("xuid").getAsJsonPrimitive().isNumber());
        assertTrue(obj.getAsJsonObject("profile").getAsJsonArray("skins").size() == 1);

        // ida y vuelta por el cifrado .vdb
        String enc = dev.voxelite.launcher.core.db.VdbCrypto.encrypt(json);
        assertEquals(json, dev.voxelite.launcher.core.db.VdbCrypto.decrypt(enc));
    }
}
