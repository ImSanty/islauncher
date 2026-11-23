package dev.voxelite.launcher.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.jupiter.api.Test;

import dev.voxelite.launcher.core.config.RemoteConfig;
import dev.voxelite.launcher.core.config.RemoteConfig.InstanceEntry;

class InstanceNormalizeTest {

    private final RemoteConfig config = new RemoteConfig("https://api.imsanty.com/v1");

    private JsonObject json(String s) {
        return JsonParser.parseString(s).getAsJsonObject();
    }

    @Test
    void urlDefaultAEscapearNombre() {
        InstanceEntry entry = config.normalize(json("{\"name\":\"Mod Pack\"}"));
        assertNotNull(entry);
        assertEquals("https://api.imsanty.com/v1/launcher/files?instance=Mod%20Pack", entry.url());
    }

    @Test
    void urlExistenteSeConserva() {
        InstanceEntry entry = config.normalize(json("{\"name\":\"X\",\"url\":\"https://files.example/1\"}"));
        assertEquals("https://files.example/1", entry.url());
    }

    @Test
    void entrySinNombreSeDescarta() {
        assertNull(config.normalize(json("{\"url\":\"u\"}")));
    }

    @Test
    void nameDesdeInstanceFallback() {
        InstanceEntry entry = config.normalize(json("{\"instance\":\"Legacy\"}"));
        assertEquals("Legacy", entry.name());
    }

    @Test
    void preservaTyposYLlamposDelEsquema() {
        InstanceEntry entry = config.normalize(json("""
            {"name":"Modpack","loadder":{"minecraft_version":"1.20.1","loadder_type":"forge",
             "loadder_version":"1.20.1-47.4.10"},"verify":true,"ignored":["config","logs"],
             "whitelistActive":true,"whitelist":["a","b"],"status":"online"}"""));
        assertEquals("forge", entry.loadder().loadderType());
        assertEquals("1.20.1-47.4.10", entry.loadder().loadderVersion());
        assertEquals("1.20.1", entry.loadder().minecraftVersion());
        assertEquals(Boolean.TRUE, entry.verify());
        assertEquals(List.of("config", "logs"), entry.ignored());
        assertEquals(Boolean.TRUE, entry.whitelistActive());
        assertEquals(List.of("a", "b"), entry.whitelist());
        assertEquals("online", entry.status());
        // el raw conserva los keys originales (loadder/loadder_type/loadder_version)
        assertEquals("forge", entry.raw().getAsJsonObject("loadder").get("loadder_type").getAsString());
    }

    @Test
    void objetoMapSeFlatteneaConLaClaveComoName() {
        // getInstanceList sobre payload objeto: { "Modpack": {...} } → name=Modpack
        String payload = """
            {"Modpack":{"loadder":{"minecraft_version":"1.20.1","loadder_type":"forge",
             "loadder_version":"47.4.10"},"verify":true,"ignored":["config"]}}""";
        List<InstanceEntry> list = parseObject(payload);
        assertEquals(1, list.size());
        assertEquals("Modpack", list.get(0).name());
        assertNotNull(list.get(0).url());
    }

    private List<InstanceEntry> parseObject(String payload) {
        JsonObject obj = JsonParser.parseString(payload).getAsJsonObject();
        JsonObject merged = new JsonObject();
        merged.addProperty("name", obj.entrySet().iterator().next().getKey());
        obj.entrySet().iterator().next().getValue().getAsJsonObject().entrySet()
            .forEach(e -> merged.add(e.getKey(), e.getValue()));
        return List.of(config.normalize(merged));
    }
}
