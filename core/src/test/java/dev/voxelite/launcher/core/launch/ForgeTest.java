package dev.voxelite.launcher.core.launch;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * T3.8/T3.12: familia forge — `downloadInstaller` (promotions latest, literales
 * `Forge <v> not supported` / `Build <b> not found, Available builds: ...` /
 * `Invalid forge installer` / `Invalid hash` + delete), `extractProfile`
 * (estilo nuevo install+versionInfo, viejo `json`+extra), `extractUniversalJar`
 * (`filePath` → nombre de la coordenada + `data/client.lzma` con
 * `-clientdata.lzma`), `downloadLibraries` (skip por prefijo sin artifact,
 * artifact como fallback de mirrors, `Library <name> not found` emite y sigue)
 * y `patch` (`check` por existencias + spawn real del patcher →
 * `Le patcher Forge s'est terminé avec le code <code>`). Integración completa
 * de `LoaderInstaller` con `Loader.GetLoader`.
 */
class ForgeTest {

    private static final String BUILD = "1.20.5-49.0.16";
    private static final String OLD_BUILD = "1.20.5-49.0.14";

    private HttpServer server;
    private String base;
    private Map<String, byte[]> routes;
    private byte[] installerZip;
    private String md5Hex;

    private static byte[] zipOf(Map<String, byte[]> entries) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (var zos = new java.util.zip.ZipOutputStream(out)) {
            for (var e : entries.entrySet()) {
                zos.putNextEntry(new java.util.zip.ZipEntry(e.getKey()));
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static String md5(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(data));
    }

    /** install_profile.json nuevo: install(path,filePath,processors,data) + versionInfo. */
    private String installProfile(String artifactUrl) {
        String urlJson = artifactUrl == null ? "null" : "\"" + artifactUrl + "\"";
        return """
            {"install":{
              "path":"net.minecraftforge:forge:%BUILD%",
              "filePath":"forge-%BUILD%-universal.jar",
              "libraries":[{"name":"net.minecraftforge:forge:%BUILD%"}],
              "processors":[{"sides":["client"],"jar":"net.minecraftforge:forge:%BUILD%",
                "type":"BINPATCH","args":["K1"]}],
              "data":{"K1":{"client":"[net.own:missing:1.0]"}}
            },
            "versionInfo":{"id":"1.20.5-forge","mainClass":"cpw.mods.launcher",
              "libraries":[{"name":"org.own:lib:1.0","downloads":{"artifact":{
                "url":ARTIFACT,"size":3}}}]}
            }""".replace("%BUILD%", BUILD).replace("ARTIFACT", urlJson);
    }

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 10);
        base = "http://127.0.0.1:" + server.getAddress().getPort();

        // zip del installer: universal con Main-Class + data/client.lzma
        byte[] universal = zipOf(Map.of("META-INF/MANIFEST.MF",
            "Manifest-Version: 1.0\r\nMain-Class: com.example.PatcherMain\r\n"
                .getBytes(StandardCharsets.UTF_8)));
        installerZip = zipOf(Map.of(
            "install_profile.json",
            installProfile(base + "/lib/org/own/lib/1.0/lib-1.0.jar")
                .getBytes(StandardCharsets.UTF_8),
            "forge-" + BUILD + "-universal.jar", universal,
            "data/client.lzma", "lzma".getBytes(StandardCharsets.UTF_8)));
        md5Hex = md5(installerZip);

        routes = new HashMap<>();
        routes.put("/meta-map", ("{\"1.20.5\":[\"" + OLD_BUILD + "\",\"" + BUILD + "\"]}")
            .getBytes(StandardCharsets.UTF_8));
        routes.put("/promotions", ("{\"promos\":{\"1.20.5-latest\":\"" + BUILD + "\"}}")
            .getBytes(StandardCharsets.UTF_8));
        routes.put("/meta/" + BUILD + "/meta.json",
            ("{\"classifiers\":{\"installer\":{\"jar\":\"" + md5Hex + "\"}}}")
                .getBytes(StandardCharsets.UTF_8));
        routes.put("/meta-empty/" + BUILD + "/meta.json",
            "{\"classifiers\":{}}".getBytes(StandardCharsets.UTF_8));
        // hash deliberadamente mal para OLD_BUILD
        routes.put("/meta-bad/" + OLD_BUILD + "/meta.json",
            "{\"classifiers\":{\"installer\":{\"jar\":\"deadbeef\"}}}"
                .getBytes(StandardCharsets.UTF_8));
        routes.put("/installer/forge-" + BUILD + "-installer.jar", installerZip);
        routes.put("/installer/forge-" + OLD_BUILD + "-installer.jar", installerZip);
        routes.put("/lib/org/own/lib/1.0/lib-1.0.jar", "own".getBytes(StandardCharsets.UTF_8));

        server.createContext("/", ex -> {
            byte[] body = routes.get(ex.getRequestURI().getPath());
            if (body == null) {
                ex.sendResponseHeaders(404, 0);
            } else if ("HEAD".equals(ex.getRequestMethod())) {
                ex.sendResponseHeaders(200, -1);
            } else {
                ex.sendResponseHeaders(200, body.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(body);
                }
            }
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private static String fwd(Path p) {
        return p.toString().replace('\\', '/');
    }

    private VersionResolver.Getter getter() {
        return url -> {
            String path = url.startsWith(base) ? url.substring(base.length()) : url;
            byte[] body = routes.get(path);
            if (body == null) {
                throw new java.io.FileNotFoundException(path);
            }
            return new String(body, StandardCharsets.UTF_8);
        };
    }

    private Map<String, String> loaderData() {
        return Map.of(
            "metaData", base + "/meta-map",
            "meta", base + "/meta/${build}/meta.json",
            "promotions", base + "/promotions",
            "install", base + "/installer/forge-${version}-installer",
            "client", base + "/client/forge-${version}-client",
            "universal", base + "/universal/forge-${version}-universal");
    }

    private LoaderContext ctx(Path root, String version, String build) {
        return new LoaderContext(
            fwd(root) + "/loader", 1, "forge", version, build,
            System.getProperty("java.home") + "/bin/java",
            fwd(root) + "/versions/1.20.5/1.20.5.jar",
            fwd(root) + "/versions/1.20.5/1.20.5.json",
            10_000);
    }

    private static final class Recorder implements LoaderListener {
        final List<String> extract = new ArrayList<>();
        final List<long[]> check = new ArrayList<>();
        final List<String> patch = new ArrayList<>();
        final List<String> errors = new ArrayList<>();

        @Override
        public void check(long progress, long size, String element) {
            check.add(new long[] {progress, size});
        }

        @Override
        public void extract(String element) {
            extract.add(element);
        }

        @Override
        public void patch(String data) {
            patch.add(data);
        }

        @Override
        public void error(String message) {
            errors.add(message);
        }
    }

    @Test
    void installerLatestConHashValida(@TempDir Path root) throws Exception {
        Forge forge = new Forge(ctx(root, "1.20.5", "latest"), getter(), new Downloader());
        ForgeFamily.InstallerRes res = forge.downloadInstaller(loaderData());
        assertNull(res.error());
        assertEquals(BUILD, res.build());
        assertEquals("jar", res.ext());
        assertEquals("forge-" + BUILD, res.id());
        String installerPath = fwd(root) + "/loader/libraries/net/minecraftforge/installer"
            + "/forge-" + BUILD + "-installer.jar";
        assertEquals(installerPath, res.filePath());
        assertTrue(Files.exists(Path.of(installerPath)));
    }

    @Test
    void versionNoSoportadaBuildInexistenteEInvalidInstaller(@TempDir Path root) throws Exception {
        Map<String, String> data = loaderData();

        ForgeFamily.InstallerRes unsupported = new Forge(ctx(root, "1.11", "latest"), getter(),
            new Downloader()).downloadInstaller(data);
        assertEquals("Forge 1.11 not supported", unsupported.error());

        ForgeFamily.InstallerRes notFound = new Forge(ctx(root, "1.20.5", "1.20.5-99.0.0"), getter(),
            new Downloader()).downloadInstaller(data);
        assertEquals("Build 1.20.5-99.0.0 not found, Available builds: 1.20.5-49.0.14, 1.20.5-49.0.16",
            notFound.error());

        Map<String, String> emptyMeta = new HashMap<>(data);
        emptyMeta.put("meta", base + "/meta-empty/${build}/meta.json");
        ForgeFamily.InstallerRes invalid = new Forge(ctx(root, "1.20.5", BUILD), getter(),
            new Downloader()).downloadInstaller(emptyMeta);
        assertEquals("Invalid forge installer", invalid.error());
    }

    @Test
    void hashInvalidoBorraElInstaller(@TempDir Path root) throws Exception {
        Map<String, String> data = new HashMap<>(loaderData());
        data.put("meta", base + "/meta-bad/${build}/meta.json");
        Forge forge = new Forge(ctx(root, "1.20.5", OLD_BUILD), getter(), new Downloader());
        ForgeFamily.InstallerRes res = forge.downloadInstaller(data);
        assertEquals("Invalid hash", res.error());
        String installerPath = fwd(root) + "/loader/libraries/net/minecraftforge/installer"
            + "/forge-" + OLD_BUILD + "-installer.jar";
        assertFalse(Files.exists(Path.of(installerPath)), "delete tras hash inválido");
    }

    @Test
    void extractProfileNuevoUniversalYLzma(@TempDir Path root) throws Exception {
        Forge forge = new Forge(ctx(root, "1.20.5", BUILD), getter(), new Downloader());
        ForgeFamily.InstallerRes installer = forge.downloadInstaller(loaderData());
        Recorder rec = new Recorder();
        forge.setListener(rec);

        ForgeFamily.ProfileRes profile = forge.extractProfile(installer.filePath());
        assertNull(profile.error());
        assertEquals("1.20.5-forge", profile.version().get("id").getAsString());
        assertEquals("K1", profile.install().getAsJsonObject("data").entrySet().iterator().next().getKey());

        boolean skipFilter = forge.extractUniversalJar(profile.install(), installer.filePath(), false);
        assertTrue(skipFilter);
        // filePath → el nombre sale de la coordenada `net.minecraftforge:forge:<build>`
        assertEquals(List.of(
            "Extracting forge-" + BUILD + ".jar...",
            "Extracting forge-" + BUILD + "-clientdata.lzma..."), rec.extract);

        String jarPath = fwd(root) + "/loader/libraries/net/minecraftforge/forge/" + BUILD
            + "/forge-" + BUILD + ".jar";
        String lzmaPath = fwd(root) + "/loader/libraries/net/minecraftforge/forge/" + BUILD
            + "/forge-" + BUILD + "-clientdata.lzma";
        assertTrue(Files.exists(Path.of(jarPath)));
        assertEquals("lzma", Files.readString(Path.of(lzmaPath)));
    }

    @Test
    void extractProfileViejoYEjtaJsonFaltante(@TempDir Path root) throws Exception {
        String profileText = "{\"json\":\"net/minecraftforge/forge/" + BUILD
            + "/forge-" + BUILD + ".json\"}";
        // zip con el entry json pedido
        String zipPath = fwd(root) + "/old-installer.jar";
        Files.write(Path.of(zipPath), zipOf(Map.of(
            "install_profile.json", profileText.getBytes(StandardCharsets.UTF_8),
            "forge-" + BUILD + ".json",
            ("{\"id\":\"1.20.5-forge-old\",\"libraries\":[]}").getBytes(StandardCharsets.UTF_8))));

        Forge forge = new Forge(ctx(root, "1.20.5", BUILD), getter(), new Downloader());
        ForgeFamily.ProfileRes old = forge.extractProfile(zipPath);
        assertNull(old.error());
        assertEquals("1.20.5-forge-old", old.version().get("id").getAsString());
        // install = origin: sin filePath/path ni processors → skipFilter false
        assertFalse(forge.extractUniversalJar(old.install(), zipPath, false));

        String missing = fwd(root) + "/missing-extra.jar";
        Files.write(Path.of(missing), zipOf(Map.of("install_profile.json",
            profileText.getBytes(StandardCharsets.UTF_8))));
        ForgeFamily.ProfileRes bad = forge.extractProfile(missing);
        assertEquals("Invalid additional JSON in forge installer", bad.error());
    }

    @Test
    void extractUniversalJarPathNullComoElInstaller1201(@TempDir Path root) throws Exception {
        // install_profile.json real de Forge 1.20.1-47.4.10: "path": null es el único
        // null del archivo; el original JS lo saltea por truthiness (`else if (profile.path)`)
        String profileText = ("{\"json\":\"forge-%BUILD%.json\",\"path\":null,"
            + "\"processors\":[{\"sides\":[\"client\"],\"jar\":\"net.minecraftforge:forge:%BUILD%\"}],"
            + "\"libraries\":[{\"name\":\"net.minecraftforge:forge:%BUILD%\"}]}")
            .replace("%BUILD%", BUILD);
        String zipPath = fwd(root) + "/old-path-null.jar";
        Files.write(Path.of(zipPath), zipOf(Map.of(
            "install_profile.json", profileText.getBytes(StandardCharsets.UTF_8),
            "forge-" + BUILD + ".json",
            ("{\"id\":\"1.20.5-forge-old\"}").getBytes(StandardCharsets.UTF_8),
            "data/client.lzma", "lzma".getBytes(StandardCharsets.UTF_8))));

        Forge forge = new Forge(ctx(root, "1.20.5", BUILD), getter(), new Downloader());
        ForgeFamily.ProfileRes old = forge.extractProfile(zipPath);
        assertNull(old.error());
        // path null → ninguna rama de extract y skipFilter=false (antes: UnsupportedOperationException("JsonNull"))
        assertFalse(forge.extractUniversalJar(old.install(), zipPath, false));
        // client.lzma usa universalName (`profile.path || universalPath?.name || ''`)
        String lzmaPath = fwd(root) + "/loader/libraries/net/minecraftforge/forge/" + BUILD
            + "/forge-" + BUILD + "-clientdata.lzma";
        assertTrue(Files.exists(Path.of(lzmaPath)));
    }

    @Test
    void setArgumentBinpatchPathNullUsaUniversal(@TempDir Path root) {
        // Segunda copia de la trampa `path: null`, esta vez en ForgePatcher.setArgument:
        // el install_profile real de 1.20.1-47.4.10 (formato viejo: el profile entero
        // es `install`) trae "path": null → `has("path")` era true y `getAsString()`
        // sobre JsonNull lanzaba UnsupportedOperationException("JsonNull") en el
        // processor binarypatcher (`--apply {BINPATCH}`) antes de spawn. El original
        // JS usa truthiness: `profile.path || (universalLib?.name ?? '')` → fallback
        // a la coord universal (4 partes con classifier) → ...-universal-clientdata.lzma.
        JsonObject install = com.google.gson.JsonParser.parseString(
            "{\"path\":null,"
                + "\"libraries\":[{\"name\":\"net.minecraftforge:forge:" + BUILD + ":universal\"}],"
                + "\"data\":{\"BINPATCH\":{\"client\":\"/data/client.lzma\"}}}"
        ).getAsJsonObject();

        LoaderContext c = ctx(root, "1.20.5", BUILD);
        ForgePatcher patcher = new ForgePatcher(c);
        String apply = patcher.setArgument("{BINPATCH}", install,
            c.minecraftJar(), c.minecraftJson(), false);
        assertEquals(fwd(root) + "/loader/libraries/net/minecraftforge/forge/" + BUILD
            + "/forge-" + BUILD + "-universal-clientdata.lzma", apply);
    }

    @Test
    void downloadLibrariesSkipPrefijoArtifactYNotFound(@TempDir Path root) throws Exception {
        Forge forge = new Forge(ctx(root, "1.20.5", BUILD), getter(), new Downloader());
        Recorder rec = new Recorder();
        forge.setListener(rec);

        JsonObject version = com.google.gson.JsonParser.parseString(
            "{\"libraries\":[{\"name\":\"net.minecraftforge:forge:" + BUILD + "\"},"
                + "{\"name\":\"org.own:lib:1.0\",\"downloads\":{\"artifact\":{\"url\":"
                + "\"" + base + "/lib/org/own/lib/1.0/lib-1.0.jar\",\"size\":3}}}]}"
        ).getAsJsonObject();

        ForgeFamily.LibsRes res = forge.downloadLibraries(null, version, true);
        assertNull(res.error());
        assertEquals(2, rec.check.size());
        String libPath = fwd(root) + "/loader/libraries/org/own/lib/1.0/lib-1.0.jar";
        assertTrue(Files.exists(Path.of(libPath)));
        assertEquals("own", Files.readString(Path.of(libPath)));

        // lib sin artifact y sin mirror real → `Library <name> not found` y
        // ABORTA (L1/L2: el original hace emit('error') sin listener → throw →
        // reject → el install falla; el `continue` literal de forge.js:294 es
        // inalcanzable — Forge nunca "siguió" ante una lib faltante).
        Forge forge2 = new Forge(ctx(root, "1.20.5", BUILD), getter(), new Downloader());
        Recorder rec2 = new Recorder();
        forge2.setListener(rec2);
        JsonObject ghost = com.google.gson.JsonParser.parseString(
            "{\"libraries\":[{\"name\":\"org.own2:lib:1.0\"}]}").getAsJsonObject();
        ForgeFamily.LibsRes res2 = forge2.downloadLibraries(null, ghost, true);
        assertEquals("Library lib-1.0.jar not found", res2.error(), "Forge aborta el install");
        assertTrue(rec2.errors.contains("Library lib-1.0.jar not found"));
    }

    @Test
    void patchCheckTrueYSalta(@TempDir Path root) throws Exception {
        Forge forge = new Forge(ctx(root, "1.20.5", BUILD), getter(), new Downloader());
        // install_profile.json con data.K1 apuntando al jar universal que sí existe
        String zipPath = fwd(root) + "/patch-profile.jar";
        Files.write(Path.of(zipPath), zipOf(Map.of("install_profile.json",
            installProfile(null).replace("[net.own:missing:1.0]",
                "[net.minecraftforge:forge:" + BUILD + "]").getBytes(StandardCharsets.UTF_8))));
        ForgeFamily.ProfileRes profile = forge.extractProfile(zipPath);
        assertNull(profile.error());

        String jarPath = fwd(root) + "/loader/libraries/net/minecraftforge/forge/" + BUILD
            + "/forge-" + BUILD + ".jar";
        Files.createDirectories(Path.of(jarPath).getParent());
        Files.write(Path.of(jarPath), "x".getBytes());
        String patchError = forge.patch(profile.install(), false);
        assertNull(patchError, "check true → sin spawn del patcher");
    }

    @Test
    void patcherSpawnRealYUltimoError(@TempDir Path root) throws Exception {
        Forge forge = new Forge(ctx(root, "1.20.5", BUILD), getter(), new Downloader());
        ForgeFamily.InstallerRes installer = forge.downloadInstaller(loaderData());
        Recorder rec = new Recorder();
        forge.setListener(rec);
        ForgeFamily.ProfileRes profile = forge.extractProfile(installer.filePath());
        forge.extractUniversalJar(profile.install(), installer.filePath(), false);

        // data.K1 = [net.own:missing:1.0] no existe → check false → patcher real
        String patchError = forge.patch(profile.install(), false);
        assertEquals("Le patcher Forge s'est terminé avec le code 1", patchError);
        assertTrue(rec.patch.size() > 0, "stdout del patcher → listener.patch");
    }

    @Test
    void integracionLoaderGetLoaderForge(@TempDir Path root) throws Exception {
        String loaderPath = fwd(root) + "/loader";
        Files.createDirectories(root.resolve("versions/1.20.5"));
        Files.write(root.resolve("versions/1.20.5/1.20.5.jar"), "vanilla".getBytes());
        // pre-escribir el installer en la ruta esperada → download se salta
        String installerPath = loaderPath + "/libraries/net/minecraftforge/installer"
            + "/forge-" + BUILD + "-installer.jar";
        Files.createDirectories(Path.of(installerPath).getParent());
        Files.write(Path.of(installerPath), installerZip);

        VersionResolver.Getter forgeGetter = url -> {
            if (url.endsWith("maven-metadata.json")) {
                return new String(routes.get("/meta-map"), StandardCharsets.UTF_8);
            }
            if (url.endsWith("promotions_slim.json")) {
                return new String(routes.get("/promotions"), StandardCharsets.UTF_8);
            }
            if (url.contains("/forge/") && url.endsWith("/meta.json")) {
                return new String(routes.get("/meta/" + BUILD + "/meta.json"),
                    StandardCharsets.UTF_8);
            }
            throw new java.io.FileNotFoundException(url);
        };

        LaunchOptions o = new LaunchOptions();
        o.path = fwd(root);
        o.loader = new LaunchOptions.LoaderConfig("loader", "forge", "latest", true);
        o.downloadFileMultiple = 1;

        Recorder rec = new Recorder();
        Loader loader = new Loader(o, forgeGetter, new Downloader(), rec);
        LoaderInstaller.InstallRes res = loader.GetLoader("1.20.5",
            System.getProperty("java.home") + "/bin/java");

        // el patcher falla al final del flujo (install() propaga el último error)
        assertTrue(res.error().startsWith("Le patcher Forge s'est terminé avec le code 1"), res.error());

        // writeVersionJson ocurre antes del patch: json indent 4 + jar copiado
        String written = Files.readString(root.resolve("loader/versions/1.20.5-forge/1.20.5-forge.json"));
        assertTrue(written.contains("    \"id\": \"1.20.5-forge\""));
        assertEquals("vanilla",
            Files.readString(root.resolve("loader/versions/1.20.5-forge/1.20.5-forge.jar")));

        // libs descargadas con artifact local + 2 checks (forge prefijo salteado)
        assertTrue(Files.exists(Path.of(loaderPath + "/libraries/org/own/lib/1.0/lib-1.0.jar")));
        assertEquals(2, rec.check.size());
        assertEquals(List.of(
            "Extracting forge-" + BUILD + ".jar...",
            "Extracting forge-" + BUILD + "-clientdata.lzma..."), rec.extract);
    }
}
