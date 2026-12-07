package dev.voxelite.launcher.core.launch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import com.google.gson.JsonParser;

import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;
import dev.voxelite.launcher.core.launch.MinecraftModels.VersionJson;

/** T3.4/T3.12: `Getlibraries`, `${arch}`, natives, logging, `GetAssetsOthers`. */
class LibrariesTest {

    private static final String FIXTURE = """
        {"id":"1.20.5","type":"release","mainClass":"M","minecraftArguments":"x",
         "libraries":[
           {"name":"a.b:c:1","downloads":{"artifact":{"sha1":"s1","size":10,"path":"a/b/1/c-1.jar","url":"u1"}},
            "rules":[{"action":"allow","os":{"name":"windows"}}]},
           {"name":"org.lwjgl:lwjgl:3.3.2","natives":{"windows":"natives-windows-${arch}"},
            "downloads":{"classifiers":{"natives-windows-64":{"sha1":"s2","size":20,
              "path":"org/lwjgl/lwjgl/3.3.2/lwjgl-3.3.2-natives-windows-64.jar","url":"u2"}}}},
           {"name":"osx.only:1","rules":[{"action":"allow","os":{"name":"osx"}}],
            "downloads":{"artifact":{"sha1":"s3","size":30,"path":"p","url":"u"}}},
           {"name":"natives.miss:1.0","natives":{"osx":"natives-osx"}}
         ],
         "downloads":{"client":{"sha1":"c","size":200,"url":"clienturl"}},
         "logging":{"client":{"argument":"-Dl=%s","file":{"id":"client-1.12.xml","sha1":"l","size":1,"url":"lurl"},"type":"file"}}}
        """;

    private static String fwd(Path p) {
        return p.toString().replace('\\', '/');
    }

    @Test
    void getLibrariesConNativesArchYClient() {
        VersionJson json = new Gson().fromJson(FIXTURE, VersionJson.class);
        json.raw = FIXTURE;
        LaunchOptions options = new LaunchOptions();
        Libraries libraries = new Libraries(options);

        List<DownloadFile> bundle = libraries.getLibraries(json);
        assertEquals(4, bundle.size());

        DownloadFile first = bundle.get(0);
        assertEquals("libraries/a/b/1/c-1.jar", first.path());
        assertEquals("Libraries", first.type());

        // native: ${arch} → 64 (x64), classifier natives-windows-64
        DownloadFile native1 = bundle.get(1);
        assertEquals("Native", native1.type());
        assertEquals("libraries/org/lwjgl/lwjgl/3.3.2/lwjgl-3.3.2-natives-windows-64.jar",
            native1.path());
        assertEquals("s2", native1.sha1());

        assertEquals("versions/1.20.5/1.20.5.jar", bundle.get(2).path());
        assertEquals("c", bundle.get(2).sha1());
        assertEquals(200, bundle.get(2).size());

        DownloadFile cfile = bundle.get(3);
        assertEquals("CFILE", cfile.type());
        assertEquals("versions/1.20.5/1.20.5.json", cfile.path());
        // L11: el CFILE es la re-serialización COMPACTA del json parseado
        // (JSON.stringify(this.json) del original), no el texto crudo —
        // mismo JSON semántico (lo que parsea el launcher Electron), bytes
        // compactos.
        assertEquals(JsonParser.parseString(FIXTURE), JsonParser.parseString(cfile.content()));
        assertFalse(cfile.content().contains("\n"));

        List<DownloadFile> logging = libraries.getLogging();
        assertEquals(1, logging.size());
        assertEquals("assets/log_configs/client-1.12.xml", logging.get(0).path());
        assertEquals("Log_configs", logging.get(0).type());
    }

    @Test
    void assetsOthersConInstanciaYPrefix() throws Exception {
        LaunchOptions options = new LaunchOptions();
        options.instance = "Inst";
        Libraries libraries = new Libraries(options, url ->
            "[{\"path\":\"options/foo.json\",\"hash\":\"h1\",\"size\":5,\"url\":\"u1\"},"
                + "{\"url\":\"u2\"}]");

        List<DownloadFile> assets = libraries.getAssetsOthers("https://cfg.example/assets.json");
        assertEquals(1, assets.size());
        DownloadFile asset = assets.get(0);
        assertEquals("h1", asset.sha1());
        assertEquals("options", asset.type());
        assertEquals("instances/Inst/options/foo.json", asset.path());
        assertTrue(libraries.getAssetsOthers(null).isEmpty());
    }

    @Test
    void nativesExtraidosSinMetaInf(@TempDir Path root) throws Exception {
        LaunchOptions options = new LaunchOptions();
        options.path = fwd(root);
        VersionJson json = new Gson().fromJson(FIXTURE, VersionJson.class);
        Libraries libraries = new Libraries(options);
        libraries.getLibraries(json); // setea this.json, como en el original

        Path zip = root.resolve("lwjgl-natives.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            zos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zos.write("x".getBytes());
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("a/"));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("a/b.txt"));
            zos.write("dll".getBytes());
            zos.closeEntry();
        }

        List<DownloadFile> bundle = List.of(
            new DownloadFile(null, null, fwd(zip), "Native", null, null, null, null));
        List<String> natives = libraries.natives(bundle);

        assertEquals(1, natives.size());
        assertTrue(Files.exists(root.resolve("versions/1.20.5/natives/a/b.txt")));
        assertFalse(Files.exists(root.resolve("versions/1.20.5/natives/META-INF")));
    }
}
