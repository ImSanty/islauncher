package dev.voxelite.launcher.core.auth;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

/** T2.6: AZauth — urls resueltos, 2FA, estados, skin 404, keys de accounts.vdb. */
class AZauthTest {

    private static final String SUCCESS = "{\"access_token\":\"az_token\",\"uuid\":\"az-uuid\","
        + "\"username\":\"Steve\",\"id\":123456789012345678,\"banned\":false,\"money\":100,"
        + "\"role\":\"user\",\"email_verified\":true}";

    @Test
    void urlsResueltosComoNodeURL() {
        AZauth a = new AZauth("https://azauth.example/base/", new FakeTransport());
        assertEquals("https://azauth.example/api/auth", a.authUrl());
        assertEquals("https://azauth.example/api/skin-api/skins", a.skinAPI());
    }

    @Test
    void pending2faDevuelveA2F() {
        FakeTransport t = new FakeTransport().respond(200, "{\"status\":\"pending\",\"reason\":\"2fa\"}");
        AZauth a = new AZauth("https://azauth.example", t);
        AuthOutcome outcome = a.login("steve@x.com", "pass", null);
        assertTrue(outcome instanceof AuthOutcome.A2F);
        assertTrue(t.postBody(0).contains("\"code\":null"));
    }

    @Test
    void statusErrorDevuelveFailure() {
        FakeTransport t = new FakeTransport()
            .respond(200, "{\"status\":\"error\",\"reason\":\"bad_login\",\"message\":\"Credenciales inválidas\"}");
        AZauth a = new AZauth("https://azauth.example", t);
        AuthOutcome outcome = a.login("steve@x.com", "pass", null);
        AuthError err = ((AuthOutcome.Failure) outcome).error();
        assertEquals("AZauth", err.errorType());
        assertEquals("Credenciales inválidas", err.message());
        assertEquals("bad_login", err.raw().get("reason").getAsString());
    }

    @Test
    void loginExitoConSkin() {
        FakeTransport t = new FakeTransport()
            .respond(200, SUCCESS)
            .respondBytes(200, "PNG".getBytes(StandardCharsets.UTF_8));
        AZauth a = new AZauth("https://azauth.example", t);
        AuthUser user = ((AuthOutcome.Success) a.login("steve@x.com", "pass", "123456")).user();

        assertEquals("az_token", user.accessToken());
        assertEquals("az-uuid", user.clientToken()); // client_token = data.uuid
        assertEquals("az-uuid", user.uuid());
        assertEquals("Steve", user.name());
        assertEquals("{}", user.userProperties());
        assertEquals(Boolean.FALSE, user.meta().online());
        assertEquals("AZauth", user.meta().type());
        assertNull(user.xboxAccount());
        assertEquals(123456789012345678L, user.userInfo().id());
        assertEquals(Boolean.FALSE, user.userInfo().banned());
        assertEquals(100, user.userInfo().money());
        assertEquals("user", user.userInfo().role());
        assertEquals(Boolean.TRUE, user.userInfo().verified());
        assertEquals(1, user.profile().skins().size());
        JsonObject skin = user.profile().skins().get(0);
        assertEquals("https://azauth.example/api/skin-api/skins/123456789012345678", skin.get("url").getAsString());
        assertTrue(skin.get("base64").getAsString().startsWith("data:image/png;base64,"));
        assertTrue(t.postBody(0).contains("\"code\":\"123456\""));
    }

    @Test
    void skin404SoloUrl() {
        FakeTransport t = new FakeTransport().respond(200, SUCCESS).respond(404, "Not Found");
        AZauth a = new AZauth("https://azauth.example", t);
        AuthUser user = ((AuthOutcome.Success) a.login("steve@x.com", "pass", null)).user();
        JsonObject skin = user.profile().skins().get(0);
        assertTrue(skin.has("url"));
        assertFalse(skin.has("base64"));
    }

    @Test
    void verifyUsaAccessToken() {
        FakeTransport t = new FakeTransport()
            .respond(200, SUCCESS)
            .respondBytes(200, "PNG".getBytes(StandardCharsets.UTF_8));
        AZauth a = new AZauth("https://azauth.example", t);
        AuthUser acc = new AuthUser("az_token", null, null, null, null, null, null, null, null, null);
        AuthUser updated = ((AuthOutcome.Success) a.verify(acc)).user();
        assertTrue(t.postBody(0).contains("\"access_token\":\"az_token\""));
        assertTrue(t.requests().get(0).url().endsWith("/api/auth/verify"));
        assertEquals("Steve", updated.name());
    }

    @Test
    void signout() {
        FakeTransport ok = new FakeTransport().respond(200, "{\"status\":\"ok\"}");
        assertTrue(new AZauth("https://azauth.example", ok)
            .signout(new AuthUser("az_token", null, null, null, null, null, null, null, null, null)));
        FakeTransport fail = new FakeTransport().respond(200, "{\"error\":\"invalid token\"}");
        assertFalse(new AZauth("https://azauth.example", fail)
            .signout(new AuthUser("az_token", null, null, null, null, null, null, null, null, null)));
    }

    @Test
    void roundTripVdbConservaKeys() {
        FakeTransport t = new FakeTransport()
            .respond(200, SUCCESS)
            .respondBytes(200, "PNG".getBytes(StandardCharsets.UTF_8));
        AuthUser user = ((AuthOutcome.Success) new AZauth("https://azauth.example", t)
            .login("steve@x.com", "pass", null)).user();

        JsonObject obj = new Gson().fromJson(new Gson().toJson(user), JsonObject.class);
        assertTrue(obj.has("access_token"));
        assertTrue(obj.has("client_token"));
        assertTrue(obj.has("user_info"));
        assertFalse(obj.has("refresh_token"));
        assertEquals(Boolean.FALSE, obj.getAsJsonObject("meta").get("online").getAsBoolean());
        assertEquals("AZauth", obj.getAsJsonObject("meta").get("type").getAsString());
        assertEquals(123456789012345678L, obj.getAsJsonObject("user_info").get("id").getAsLong());
        assertEquals(1, obj.getAsJsonObject("profile").getAsJsonArray("skins").size());

        String enc = dev.voxelite.launcher.core.db.VdbCrypto.encrypt(new Gson().toJson(user));
        assertEquals(new Gson().toJson(user), dev.voxelite.launcher.core.db.VdbCrypto.decrypt(enc));
    }
}
