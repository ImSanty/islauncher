package dev.voxelite.launcher.core.launch;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import dev.voxelite.launcher.core.launch.MinecraftModels.VersionJson;

/**
 * T3.12: `GetInfoVersion` (`Minecraft-Json.js`) con getter fake (sin red):
 * manifiesto, shorthands, versión explícita, y el literal `Minecraft <v> is not found.`
 */
class VersionResolverTest {

    private static final String MANIFEST = """
        {"latest":{"release":"1.20.5","snapshot":"1.20.6-rc1"},
         "versions":[
           {"id":"1.20.5","type":"release","url":"https://example/1.20.5.json","time":"t1","releaseTime":"r1"},
           {"id":"1.20.6-rc1","type":"snapshot","url":"https://example/1.20.6.json","time":"t2","releaseTime":"r2"},
           {"id":"1.8","type":"release","url":"https://example/1.8.json","time":"t3","releaseTime":"r3"}
         ]}
        """;

    private static String versionJson(String id) {
        return "{\"id\":\"" + id + "\",\"type\":\"release\",\"mainClass\":\"net.minecraft.client.main.Main\"}";
    }

    /** Getter que registra las URLs pedidas y responde fixtures locales. */
    private static final class FakeGetter implements VersionResolver.Getter {
        final List<String> urls = new ArrayList<>();

        @Override
        public String get(String url) {
            urls.add(url);
            if (url.contains("version_manifest_v2.json")) {
                return MANIFEST;
            }
            if (url.endsWith("1.20.5.json")) {
                return versionJson("1.20.5");
            }
            if (url.endsWith("1.20.6.json")) {
                return versionJson("1.20.6-rc1");
            }
            if (url.endsWith("1.8.json")) {
                return versionJson("1.8");
            }
            throw new IllegalStateException("url inesperada: " + url);
        }
    }

    private VersionResolver resolverWith(String version, FakeGetter getter) {
        LaunchOptions options = new LaunchOptions();
        options.version = version;
        return new VersionResolver(options, getter);
    }

    @Test
    void latestReleaseResuelveManifiesto() {
        FakeGetter getter = new FakeGetter();
        VersionResolver.Result r = resolverWith("latest_release", getter).get();

        assertTrue(r instanceof VersionResolver.Ok);
        VersionResolver.Ok ok = (VersionResolver.Ok) r;
        assertEquals("1.20.5", ok.version());
        assertEquals("1.20.5", ok.json().id);
        assertEquals("net.minecraft.client.main.Main", ok.json().mainClass);

        // manifiesto con cache-buster `?_t=`, luego la url de la versión
        assertTrue(getter.urls.get(0).startsWith(
            "https://launchermeta.mojang.com/mc/game/version_manifest_v2.json?_t="));
        assertEquals("https://example/1.20.5.json", getter.urls.get(1));
    }

    @Test
    void shorthandsDeLatest() {
        for (String shorthand : List.of("r", "lr")) {
            VersionResolver.Ok ok = (VersionResolver.Ok) resolverWith(shorthand, new FakeGetter()).get();
            assertEquals("1.20.5", ok.version());
        }
        for (String shorthand : List.of("latest_snapshot", "s", "ls")) {
            VersionResolver.Ok ok = (VersionResolver.Ok) resolverWith(shorthand, new FakeGetter()).get();
            assertEquals("1.20.6-rc1", ok.version());
        }
    }

    @Test
    void versionExplicita() {
        FakeGetter getter = new FakeGetter();
        VersionResolver.Ok ok = (VersionResolver.Ok) resolverWith("1.8", getter).get();
        assertEquals("1.8", ok.version());
        assertEquals("1.8", ok.infoVersion().id());
        assertEquals("https://example/1.8.json", getter.urls.get(1));
    }

    @Test
    void versionNoEncontradaConMensajeLiteral() {
        VersionResolver.Result r = resolverWith("9.9", new FakeGetter()).get();
        assertTrue(r instanceof VersionResolver.Err);
        assertEquals("Minecraft 9.9 is not found.", ((VersionResolver.Err) r).message());
    }
}
