package dev.voxelite.launcher.core.launch;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

import dev.voxelite.launcher.core.launch.MinecraftModels.ClientDownload;
import dev.voxelite.launcher.core.launch.MinecraftModels.Library;
import dev.voxelite.launcher.core.launch.MinecraftModels.VersionJson;

/** T3.12: parse de `MinecraftVersionJSON` (string + rules, default-user-jvm, logging). */
class MinecraftModelsTest {

    private static final String VERSION_JSON = """
        {"javaVersion":{"component":"java-runtime-delta","majorVersion":21},
        "libraries":[
          {"name":"org.lwjgl:lwjgl:3.3.2","downloads":{"artifact":{"path":"org/lwjgl/lwjgl/lwjgl/3.3.2/lwjgl-3.3.2.jar","sha1":"aaa","size":100,"url":"https://maven.example/lwjgl-3.3.2.jar"}},
           "rules":[{"action":"allow","os":{"name":"windows"}}]},
          {"name":"org.lwjgl:lwjgl-stubby:3.3.2","natives":{"windows":"lwjgl-stubby-3.3.2-natives-windows.jar"},
           "rules":[{"action":"allow","os":{"name":"osx"}}]},
          {"name":"com.mojang:log4j-core:2.19","downloads":{"artifact":{"path":"com/mojang/log4j-core/2.19/log4j-core-2.19.jar","sha1":"ccc","size":300,"url":"https://maven.example/log4j-core-2.19.jar"}}}
        ],
        "mainClass":"net.minecraft.client.main.Main",
        "minecraftArguments":"--username --version",
        "assets":"1.19","assetIndex":{"id":"1.19","url":"https://launchermeta.example/1.19.json","sha1":"b","size":10,"totalSize":500},
        "arguments":{"game":["--game-dir",{"rules":[{"action":"allow","features":{"is-legacy-launcher":true}}],"value":["--foo","--bar"]}],
         "jvm":["-XX:UseSSE=4",{"rules":[{"action":"disallow","os":{"name":"osx"}}],"value":"-Djava"}],
         "default-user-jvm":["-XX:HeapDumpPath=MojangTricksIntelDriversForPerformance_javaw.exe_minecraft.exe.heapdump"]},
        "downloads":{"client":{"sha1":"c","size":200,"url":"https://launchermeta.example/client.jar"},
                     "client-mapping":{"sha1":"d","size":50,"url":"https://maven.example/mappings.txt"}},
        "logging":{"client":{"argument":"-Dlog4j.configurationFile=%s","file":{"id":"client","sha1":"e","size":10,"url":"https://launchermeta.example/log4j2.xml"},"type":"file"}},
        "type":"release","id":"1.20.5"}
        """;

    @Test
    void parseaVersionJsonCompleto() {
        VersionJson json = new Gson().fromJson(VERSION_JSON, VersionJson.class);
        assertEquals("1.20.5", json.id);
        assertEquals("release", json.type);
        assertEquals("1.19", json.assets);
        assertEquals("net.minecraft.client.main.Main", json.mainClass);
        assertEquals("--username --version", json.minecraftArguments);
        assertEquals("java-runtime-delta", json.javaVersion.component());
        assertEquals(21, json.javaVersion.majorVersion());
        assertEquals("1.19", json.assetIndex.id());
        assertEquals(500, json.assetIndex.totalSize());
        assertEquals("-Dlog4j.configurationFile=%s", json.logging.client().argument());
        assertEquals("https://launchermeta.example/log4j2.xml", json.logging.client().file().url());

        // downloads: client + client-mapping
        ClientDownload client = json.downloads.get("client");
        assertEquals("c", client.sha1());
        assertEquals(200, client.size());
        assertEquals(50, json.downloads.get("client-mapping").size());

        // libraries: natives map, rules, artifact
        assertEquals(3, json.libraries.size());
        Library first = json.libraries.get(0);
        assertEquals("org/lwjgl/lwjgl/lwjgl/3.3.2/lwjgl-3.3.2.jar", first.downloads().artifact().path());
        assertEquals("windows", first.rules().get(0).os().name());
        assertEquals("lwjgl-stubby-3.3.2-natives-windows.jar",
            json.libraries.get(1).natives().get("windows"));

        // arguments: strings + objetos con rules/value, default-user-jvm
        assertEquals(2, json.arguments.game().size());
        assertEquals("--game-dir", json.arguments.game().get(0).getAsString());
        JsonObject gameRule = json.arguments.game().get(1).getAsJsonObject();
        assertEquals("allow", gameRule.getAsJsonArray("rules").get(0).getAsJsonObject()
            .get("action").getAsString());
        assertEquals(2, gameRule.get("value").getAsJsonArray().size());
        assertEquals(2, json.arguments.jvm().size());
        assertEquals(1, json.arguments.defaultUserJvm().size());
        assertTrue(json.arguments.defaultUserJvm().get(0).getAsString().contains("HeapDumpPath"));
    }

    @Test
    void nativesListMutable() {
        VersionJson json = new Gson().fromJson(VERSION_JSON, VersionJson.class);
        assertNull(json.nativesList);
        json.setNativesList(true);
        assertEquals(Boolean.TRUE, json.nativesList);
    }
}
