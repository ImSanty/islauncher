package dev.voxelite.launcher.core.auth;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

/** T2.6: Mojang — offline, authenticate/refresh, validate 204, invalidate "". */
class MojangTest {

    private static final String AUTH_OK = "{\"accessToken\":\"at\",\"clientToken\":\"ct\","
        + "\"selectedProfile\":{\"id\":\"sid\",\"name\":\"Steve\"}}";

    @Test
    void loginOfflineSinRequests() {
        FakeTransport t = new FakeTransport();
        AuthUser user = ((AuthOutcome.Success) new Mojang(t).login("Steve", null)).user();
        assertTrue(user.uuid().matches("[0-9a-f]{32}"));
        assertEquals(user.uuid(), user.accessToken());
        assertEquals(user.uuid(), user.clientToken());
        assertEquals("Steve", user.name());
        assertEquals("{}", user.userProperties());
        assertEquals(Boolean.FALSE, user.meta().online());
        assertEquals("Mojang", user.meta().type());
        assertEquals(0, t.requests().size());
    }

    @Test
    void loginOnline() {
        FakeTransport t = new FakeTransport().respond(200, AUTH_OK);
        AuthUser user = ((AuthOutcome.Success) new Mojang(t).login("Steve", "pass")).user();
        assertEquals("at", user.accessToken());
        assertEquals("ct", user.clientToken());
        assertEquals("sid", user.uuid());
        assertEquals("Steve", user.name());
        assertEquals(Boolean.TRUE, user.meta().online());
        assertTrue(t.postBody(0).contains("\"agent\":{\"name\":\"Minecraft\",\"version\":1}"));
        assertTrue(t.postBody(0).contains("\"username\":\"Steve\""));
        assertTrue(t.postBody(0).contains("\"requestUser\":true"));
        assertTrue(t.requests().get(0).url().endsWith("/authenticate"));
    }

    @Test
    void loginErrorConErrorMessage() {
        FakeTransport t = new FakeTransport()
            .respond(200, "{\"error\":\"NoAccessRight\",\"errorMessage\":\"Cannot access account\"}");
        AuthError err = ((AuthOutcome.Failure) new Mojang(t).login("Steve", "pass")).error();
        assertEquals("NoAccessRight", err.error());
        assertEquals("Mojang", err.errorType());
        assertEquals("Cannot access account", err.message());
    }

    @Test
    void refreshUsaAccessTokenYClientToken() {
        FakeTransport t = new FakeTransport().respond(200, AUTH_OK);
        Mojang m = new Mojang(t);
        AuthUser acc = new AuthUser("old", "ct", "sid", "Steve", "{}",
            new AuthUser.Meta(true, "Mojang", null, null), null, null, null, null);
        AuthUser updated = ((AuthOutcome.Success) m.refresh(acc)).user();
        assertTrue(t.postBody(0).contains("\"accessToken\":\"old\""));
        assertTrue(t.postBody(0).contains("\"clientToken\":\"ct\""));
        assertEquals("at", updated.accessToken());
        assertTrue(t.requests().get(0).url().endsWith("/refresh"));
    }

    @Test
    void validateSolo204() {
        AuthUser acc = new AuthUser("at", "ct", "sid", "Steve", "{}", null, null, null, null, null);
        assertTrue(new Mojang(new FakeTransport().respond(204, "")).validate(acc));
        assertFalse(new Mojang(new FakeTransport().respond(401, "{\"error\":\"NoAccessRight\"}")).validate(acc));
    }

    @Test
    void signoutBodyVacio() {
        AuthUser acc = new AuthUser("at", "ct", "sid", "Steve", "{}", null, null, null, null, null);
        assertTrue(new Mojang(new FakeTransport().respond(200, "")).signout(acc));
        assertFalse(new Mojang(new FakeTransport()
            .respond(200, "{\"error\":\"NoAccessRight\"}")).signout(acc));
    }

    @Test
    void changeAuthApiCambiaBaseUrl() {
        FakeTransport t = new FakeTransport().respond(204, "");
        Mojang m = new Mojang(t);
        m.changeAuthApi("https://auth.example.com");
        assertTrue(m.validate(new AuthUser("at", "ct", "sid", "Steve", "{}", null, null, null, null, null)));
        assertTrue(t.requests().get(0).url().startsWith("https://auth.example.com/validate"));
    }

    @Test
    void offlineRoundTripVdb() {
        AuthUser user = ((AuthOutcome.Success) new Mojang(new FakeTransport()).login("Steve", null)).user();
        String json = new Gson().toJson(user);
        JsonObject obj = new Gson().fromJson(json, JsonObject.class);
        assertEquals("Mojang", obj.getAsJsonObject("meta").get("type").getAsString());
        assertFalse(obj.has("xboxAccount"));
        assertFalse(obj.has("profile"));
        assertFalse(obj.has("user_info"));
        String enc = dev.voxelite.launcher.core.db.VdbCrypto.encrypt(json);
        assertEquals(json, dev.voxelite.launcher.core.db.VdbCrypto.decrypt(enc));
    }
}
