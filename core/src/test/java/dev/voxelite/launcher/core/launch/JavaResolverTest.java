package dev.voxelite.launcher.core.launch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;

import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;
import dev.voxelite.launcher.core.launch.MinecraftModels.VersionJson;

/** T3.6/T3.12: Mojang java-runtime (manifest con `bin/javaw.exe`) y fallback Zulu. */
class JavaResolverTest {

    private static final String ALL_JSON = """
        {"windows-x64":{"java-runtime-delta":[
          {"version":{"name":"21.0.29"},"manifest":{"url":"https://example/manifest.json"}}]}}
        """;

    private static final String MANIFEST = """
        {"files":{
          "bin/javaw.exe":{"type":"file","executable":true,"downloads":{"raw":{"url":"u1","sha1":"s1","size":10}}},
          "bin/java.dll":{"type":"file","executable":false,"downloads":{"raw":{"url":"u2","sha1":"s2","size":20}}},
          "bin":{"type":"directory"},
          "LICENSE":{"type":"file","executable":false,"downloads":{"raw":{"url":"u3","sha1":"s3","size":30}}}
        }}
        """;

    private static final String VERSION_JSON =
        "{\"id\":\"1.20.5\",\"type\":\"release\",\"javaVersion\":{\"component\":\"java-runtime-delta\",\"majorVersion\":21},"
            + "\"downloads\":{\"client\":{\"sha1\":\"c\",\"size\":1,\"url\":\"u\"}}}";

    private static String fwd(Path p) {
        return p.toString().replace('\\', '/');
    }

    @Test
    void mojangRuntimeConManifest() throws Exception {
        LaunchOptions options = new LaunchOptions();
        options.path = "C:/mc";
        VersionJson json = new Gson().fromJson(VERSION_JSON, VersionJson.class);

        JavaResolver resolver = new JavaResolver(options, url -> {
            if (url.contains("all.json")) {
                return ALL_JSON;
            }
            return MANIFEST;
        }, new Downloader());

        JavaResolver.JavaFiles result = resolver.getJavaFiles(json);
        assertFalse(result.error());

        List<DownloadFile> files = result.files();
        assertEquals(3, files.size()); // el dir "bin" y entradas sin downloads se saltan
        assertEquals("runtime/java-runtime-delta/bin/javaw.exe", files.get(0).path());
        assertEquals(Boolean.TRUE, files.get(0).executable());
        assertEquals("Java", files.get(0).type());
        assertEquals("runtime/java-runtime-delta/bin/java.dll", files.get(1).path());
        assertEquals(Boolean.FALSE, files.get(1).executable());
        assertEquals("runtime/java-runtime-delta/LICENSE", files.get(2).path());
        assertEquals("s3", files.get(2).sha1());

        assertTrue(result.path().endsWith("runtime/java-runtime-delta/bin/javaw.exe"));
    }

    @Test
    void forcedVersionUsaZuluYSinDescargaSiExiste(@TempDir Path root) throws Exception {
        LaunchOptions options = new LaunchOptions();
        options.path = fwd(root);
        options.java = new LaunchOptions.JavaOptions(null, "17", "jre");

        String rootName = "zulu17.44";
        Files.createDirectories(root.resolve("runtime/jre-17/" + rootName + "/bin"));
        Files.write(root.resolve("runtime/jre-17/" + rootName + "/bin/java"), "exe".getBytes());

        JavaResolver resolver = new JavaResolver(options, url -> {
            assertTrue(url.contains("api.azul.com"));
            return "[{\"name\":\"zulu17.44.zip\",\"download_url\":\"http://dl\"}]";
        }, new Downloader());

        JavaResolver.JavaFiles result = resolver.getJavaFiles(new Gson().fromJson(VERSION_JSON, VersionJson.class));
        assertTrue(result.files().isEmpty());
        assertEquals(fwd(root) + "/runtime/jre-17/zulu17.44/bin/java", result.path());
        assertFalse(result.error());
    }

    @Test
    void zuluVacioConMensajeLiteral() throws Exception {
        LaunchOptions options = new LaunchOptions();
        options.path = "C:/mc";
        options.java = new LaunchOptions.JavaOptions(null, "17", "jre");
        JavaResolver resolver = new JavaResolver(options, url -> "[]", new Downloader());

        JavaResolver.JavaFiles result = resolver.getJavaFiles(new Gson().fromJson(VERSION_JSON, VersionJson.class));
        assertTrue(result.error());
        assertEquals("No Java versions found for the specified parameters.", result.message());
        assertEquals("", result.path());
    }

    @Test
    void runtimeSinComponentUsaJreLegacy() throws Exception {
        LaunchOptions options = new LaunchOptions();
        options.path = "C:/mc";
        VersionJson json = new Gson().fromJson(
            "{\"id\":\"1.8\",\"type\":\"release\",\"downloads\":{\"client\":{\"sha1\":\"c\",\"size\":1,\"url\":\"u\"}}}",
            VersionJson.class);
        String allLegacy = "{\"windows-x64\":{\"jre-legacy\":[{\"version\":{\"name\":\"1.8.0_321\"},"
            + "\"manifest\":{\"url\":\"https://example/legacy.json\"}}]}}";
        JavaResolver resolver = new JavaResolver(options,
            url -> url.contains("all.json") ? allLegacy : MANIFEST, new Downloader());

        JavaResolver.JavaFiles result = resolver.getJavaFiles(json);
        assertTrue(result.path().endsWith("runtime/jre-legacy/bin/javaw.exe"));
        assertEquals("runtime/jre-legacy/bin/javaw.exe", result.files().get(0).path());
    }
}
