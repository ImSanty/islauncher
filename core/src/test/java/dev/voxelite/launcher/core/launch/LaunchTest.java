package dev.voxelite.launcher.core.launch;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

import dev.voxelite.launcher.core.auth.AuthUser;
import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;

/**
 * T3.11: `Launch.launch` pipeline completa sobre servidor local — manifest →
 * version json → libraries/logging/assetsOthers/assets (CFILE escritos inline,
 * solo lo ausente se descarga) → JavaResolver saltado por `java.path` →
 * `download{start,end}` por archivo → loader off → natives vacíos → spawn real
 * de java con jar inválido (`close(1)`), enmask de tokens en
 * `Launching with arguments` y stdout/err vía `data`.
 */
class LaunchTest {

    private HttpServer server;
    private String base;
    private Map<String, byte[]> routes;

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 10);
        base = "http://127.0.0.1:" + server.getAddress().getPort();

        String versionJson = """
            {"id":"1.20.5","type":"release","mainClass":"com.example.FakeMain","assets":"1.13",
             "assetIndex":{"id":"idx1","url":"BASE/assetindex.json","sha1":"aaa","size":0,
               "totalSize":0},
             "downloads":{"client":{"type":"client","url":"BASE/client.jar","sha1":"clientsha",
               "size":1000,"path":"client.jar"}},
             "libraries":[],
             "minecraftArguments":"--auth ${auth_access_token} --client ${clientid} \\
             --name ${auth_player_name}",
             "logging":{"client":{"argument":"-Dlog4j.configurationFile=${path}",
               "file":{"id":"client-1.12.xml","sha1":"l","size":9,"url":"BASE/logconfig.xml"}}}}
            """.replace("BASE", base);
        String manifest = """
            {"latest":{"release":"1.20.5","snapshot":"1.20.5"},
             "versions":[{"id":"1.20.5","url":"BASE/version.json","type":"release"}]}
            """.replace("BASE", base);

        routes = new HashMap<>();
        routes.put("/version.json", versionJson.getBytes(StandardCharsets.UTF_8));
        routes.put("/manifest", manifest.getBytes(StandardCharsets.UTF_8));
        routes.put("/assetindex.json", "{\"objects\":{}}".getBytes(StandardCharsets.UTF_8));
        routes.put("/assets.json", ("[{\"path\":\"options/other.json\",\"hash\":\"h1\",\"size\":5,"
            + "\"url\":\"" + base + "/other\"}]").getBytes(StandardCharsets.UTF_8));
        routes.put("/client.jar", new byte[1000]);
        routes.put("/other", "other".getBytes(StandardCharsets.UTF_8));
        routes.put("/logconfig.xml", "logconfig".getBytes(StandardCharsets.UTF_8));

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
            if (url.contains("launchermeta.mojang.com")) {
                return new String(routes.get("/manifest"), StandardCharsets.UTF_8);
            }
            byte[] body = routes.get(url.startsWith(base) ? url.substring(base.length()) : url);
            if (body == null) {
                throw new java.io.FileNotFoundException(url);
            }
            return new String(body, StandardCharsets.UTF_8);
        };
    }

    private static final AuthUser AUTH
        = new AuthUser("tok", "ctok", "uuid1", "Steve", "{}", null, null, null, null, null);

    private static final class Recorder implements LaunchListener {
        final List<String> downloadStart = new ArrayList<>();
        final List<String> downloadEnd = new ArrayList<>();
        final List<long[]> progress = new ArrayList<>();
        final List<long[]> check = new ArrayList<>();
        final List<String> data = new ArrayList<>();
        final List<String> errors = new ArrayList<>();
        int closeCode = -2;

        @Override
        public void download(String status, DownloadFile file) {
            if ("start".equals(status)) {
                downloadStart.add(file.path());
            } else {
                downloadEnd.add(file.path());
            }
        }

        @Override
        public void progress(long p, long size, String element) {
            progress.add(new long[] {p, size});
        }

        @Override
        public void check(long progress, long size, String element) {
            check.add(new long[] {progress, size});
        }

        @Override
        public void data(String line) {
            data.add(line);
        }

        @Override
        public void close(int exitCode) {
            closeCode = exitCode;
        }

        @Override
        public void error(String message) {
            errors.add(message);
        }
    }

    @Test
    void pipelineCompletaDescargaLanzaYCierraCon1(@TempDir Path root) throws Exception {
        LaunchOptions o = new LaunchOptions();
        o.path = fwd(root);
        o.version = "1.20.5";
        o.authenticator = AUTH;
        o.url = base + "/assets.json";
        o.downloadFileMultiple = 1;
        o.java = new LaunchOptions.JavaOptions(
            System.getProperty("java.home") + "/bin/java", null, "jre");
        o.loader = new LaunchOptions.LoaderConfig("loader", null, "latest", false);

        Recorder rec = new Recorder();
        new Launch(getter(), rec).launch(o);

        assertTrue(rec.errors.isEmpty(), rec.errors.toString());
        assertEquals(3, rec.downloadStart.size(), "client jar, assetsOthers y log config");
        assertEquals(3, rec.downloadEnd.size());
        // el progress final de cada archivo llega al total
        assertEquals(1014, rec.progress.stream().mapToLong(a -> a[1]).max().orElse(0));

        // CFILE: asset index y version json escritos inline, no descargados
        String index = Files.readString(root.resolve("assets/indexes/idx1.json"));
        assertEquals("{\"objects\":{}}", index);
        String writtenVersion = Files.readString(root.resolve("versions/1.20.5/1.20.5.json"));
        assertTrue(writtenVersion.contains("com.example.FakeMain"));

        // descargas reales: 1000 bytes de client.jar y assetsOthers
        assertEquals(1000, Files.size(root.resolve("versions/1.20.5/1.20.5.jar")));
        assertEquals("other", Files.readString(root.resolve("options/other.json")));
        assertEquals("logconfig", Files.readString(root.resolve("assets/log_configs/client-1.12.xml")));

        // directorio nuevo → phase 2 vacía → sin check
        assertEquals(0, rec.check.size());

        // spawn: jar inválido → JVM no encuentra la main class → exit 1
        assertEquals(1, rec.closeCode);
        String launching = rec.data.stream()
            .filter(l -> l.startsWith("Launching with arguments"))
            .findFirst().orElse(null);
        assertNotNull(launching);
        assertTrue(launching.contains("com.example.FakeMain"));
        assertTrue(launching.contains("????????"), "tokens enmascarados");
        assertFalse(launching.contains("tok"), "accessToken/ctok no en claro");
        assertFalse(launching.contains(o.path + "/"), "prefijo recortado en el log");
        assertTrue(launching.contains("versions/1.20.5/1.20.5.jar"), "classpath sin prefijo");
        assertTrue(rec.data.stream().anyMatch(l -> l.contains("main class")),
            "stderr del java → data");
    }

    @Test
    void authenticatorFaltanteEmiteError(@TempDir Path root) {
        LaunchOptions o = new LaunchOptions();
        o.path = fwd(root);
        Recorder rec = new Recorder();
        new Launch(getter(), rec).launch(o);
        assertEquals(List.of("Authenticator not found"), rec.errors);
        assertEquals(-2, rec.closeCode, "sin spawn");
    }

    @Test
    void loaderRotoNoLanzaVanillaEmiteMensaje(@TempDir Path root) {
        // L1/L2 verify del plan: loader roto a propósito (meta.fabricmc.net
        // lanza RuntimeException SIN mensaje) → el install falla con el
        // fallback `fetchErrorFallback` y el juego NO lanza vanilla en su
        // lugar (antes: (null, null) colaba → spawn vanilla → close(1)).
        LaunchOptions o = new LaunchOptions();
        o.path = fwd(root);
        o.version = "1.20.5";
        o.authenticator = AUTH;
        o.url = base + "/assets.json";
        o.downloadFileMultiple = 1;
        o.java = new LaunchOptions.JavaOptions(
            System.getProperty("java.home") + "/bin/java", null, "jre");
        o.loader = new LaunchOptions.LoaderConfig("loader", "fabric", "latest", true);

        VersionResolver.Getter broken = url -> {
            if (url.contains("meta.fabricmc.net")) {
                throw new RuntimeException(); // getMessage() == null
            }
            return getter().get(url);
        };

        Recorder rec = new Recorder();
        new Launch(broken, rec).launch(o);

        assertEquals(1, rec.errors.size(), rec.errors.toString());
        assertNotNull(rec.errors.get(0), "el mensaje de error nunca es null");
        assertEquals("An error occurred while fetching Fabric JSON", rec.errors.get(0));
        assertEquals(-2, rec.closeCode, "un loader roto nunca lanza vanilla en su lugar");
        assertTrue(rec.data.stream().noneMatch(l -> l.startsWith("Launching with arguments")),
            "sin spawn del juego");
    }

    @Test
    void fallbackZuluDescargaRuntimeRelayendoProgress(@TempDir Path root) throws Exception {
        // L5 verify del plan: sin java.path, options.java.version fuerza el
        // fallback Zulu (JavaResolver.getJavaOther); el download del zip debe
        // relayear progress al listener real (original: Minecraft-Java.js
        // :198-200 → Launch.js:137-139). Antes el Downloader del JavaResolver
        // tenía listener no-op → 0 eventos de su descarga (~200 MB sin feedback).
        byte[] zip;
        try (java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
             java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(bos)) {
            zos.putNextEntry(new java.util.zip.ZipEntry("hello.txt"));
            zos.write("zulu".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zip = bos.toByteArray();
        }
        routes.put("/zulu.zip", zip);

        LaunchOptions o = new LaunchOptions();
        o.path = fwd(root);
        o.version = "1.20.5";
        o.authenticator = AUTH;
        o.url = base + "/assets.json";
        o.downloadFileMultiple = 1;
        o.java = new LaunchOptions.JavaOptions(null, "17", "jre"); // path null → JavaResolver
        o.loader = new LaunchOptions.LoaderConfig("loader", null, "latest", false);

        VersionResolver.Getter zuluGetter = url -> {
            if (url.contains("api.azul.com")) {
                return "[{\"name\":\"zulu.zip\",\"download_url\":\"" + base + "/zulu.zip\"}]";
            }
            return getter().get(url);
        };

        Recorder rec = new Recorder();
        new Launch(zuluGetter, rec).launch(o);

        // el progress del zip Zulu (size == content-length del zip) llega al
        // listener; el downloader principal solo emite size == totsize (1014)
        assertTrue(rec.progress.stream().anyMatch(a -> a[1] == zip.length),
            "el progress del zip Zulu llega al listener (relay L5)");
        // el exe del runtime fake no existe → el spawn falla con error (sin close)
        assertEquals(1, rec.errors.size(), rec.errors.toString());
        assertNotNull(rec.errors.get(0), "el mensaje de error nunca es null");
        assertEquals(-2, rec.closeCode, "spawn imposible → sin close");
    }
}
