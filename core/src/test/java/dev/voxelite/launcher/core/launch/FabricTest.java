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

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * T3.7/T3.12: familia fabric — `downloadJson` (literales `FabricMC doesn't
 * support Minecraft <v>` y `Fabric Loader <build> not found, Available builds:
 * ...`, latest → primer build), `downloadLibraries` (un `check` por lib,
 * URL `lib.url + path/name`), `Loader.GetLoader` (json indent 4 + copia del
 * jar + inyección de `loader`) y `GetArguments` (reemplazos `${version_name}`/
 * `${library_directory}/${classpath_separator}`).
 */
class FabricTest {

    private static final String PROFILE = "{\"id\":\"1.20.5-fabric\","
        + "\"mainClass\":\"net.fabricmc.knot\",\"libraries\":[{\"name\":"
        + "\"net.fabricmc:fabric-loader:0.15.11\",\"url\":\"BASE/lib/\"}],\"arguments\":"
        + "{\"game\":[],\"jvm\":[\"-Dfabric.dir=${library_directory}\",\"-Dv=${version_name}\","
        + "\"-Dsep=${classpath_separator}\"]}}";

    private HttpServer server;
    private String base;
    private Map<String, byte[]> routes;

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 10);
        base = "http://127.0.0.1:" + server.getAddress().getPort();

        routes = new HashMap<>();
        routes.put("/meta", ("{\"game\":[{\"version\":\"1.20.5\"}],\"loader\":[{\"version\":"
            + "\"0.15.11\"},{\"version\":\"0.14.0\"}]}").getBytes(StandardCharsets.UTF_8));
        routes.put("/loader/1.20.5/0.15.11/profile/json",
            PROFILE.replace("BASE", base).getBytes(StandardCharsets.UTF_8));
        routes.put("/lib/net/fabricmc/fabric-loader/0.15.11/fabric-loader-0.15.11.jar",
            "lib".getBytes(StandardCharsets.UTF_8));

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

    /** Getter que sirve los fixtures: endpoints reales de meta.fabricmc.net → routes locales. */
    private VersionResolver.Getter getter() {
        return url -> {
            if (url.equals("https://meta.fabricmc.net/v2/versions")) {
                return new String(routes.get("/meta"), StandardCharsets.UTF_8);
            }
            if (url.startsWith("https://meta.fabricmc.net/v2/versions/loader/")
                && url.endsWith("/profile/json")) {
                return new String(routes.get("/loader/1.20.5/0.15.11/profile/json"),
                    StandardCharsets.UTF_8);
            }
            String path = url.startsWith(base) ? url.substring(base.length()) : url;
            byte[] body = routes.get(path);
            if (body == null) {
                throw new java.io.FileNotFoundException(path);
            }
            return new String(body, StandardCharsets.UTF_8);
        };
    }

    private static final class Recorder implements LoaderListener {
        final List<String> extract = new ArrayList<>();
        final List<long[]> check = new ArrayList<>();
        final List<long[]> progress = new ArrayList<>();
        final List<String> errors = new ArrayList<>();

        @Override
        public void check(long progress, long size, String element) {
            check.add(new long[] {progress, size});
        }

        @Override
        public void progress(long p, long size, String element) {
            progress.add(new long[] {p, size});
        }

        @Override
        public void extract(String element) {
            extract.add(element);
        }

        @Override
        public void error(String message) {
            errors.add(message);
        }
    }

    private Map<String, String> loaderData() {
        return Map.of(
            "metaData", base + "/meta",
            "json", base + "/loader/${version}/${build}/profile/json");
    }

    private LoaderContext ctx(Path root, String build) {
        String v = "1.20.5";
        return new LoaderContext(
            fwd(root) + "/loader", 1, "fabric", v, build,
            System.getProperty("java.home") + "/bin/java",
            fwd(root) + "/versions/" + v + "/" + v + ".jar",
            fwd(root) + "/versions/" + v + "/" + v + ".json",
            10_000);
    }

    @Test
    void latestResuelvePrimerBuildYDescargaLibs(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("versions/1.20.5"));
        Files.write(root.resolve("versions/1.20.5/1.20.5.jar"), "vanilla".getBytes());

        Recorder rec = new Recorder();
        Fabric fabric = new Fabric(ctx(root, "latest"), getter(), new Downloader());
        fabric.setListener(rec);

        FabricFamily.JsonRes res = fabric.downloadJson(loaderData());
        assertNull(res.error());
        assertEquals("1.20.5-fabric", res.json().get("id").getAsString());

        List<JsonObject> libs = fabric.downloadLibraries(res.json());
        assertEquals(1, libs.size());

        String libJar = fwd(root) + "/loader/libraries/net/fabricmc/fabric-loader/0.15.11"
            + "/fabric-loader-0.15.11.jar";
        assertTrue(Files.exists(Path.of(libJar)));
        assertEquals("lib", Files.readString(Path.of(libJar)));

        // un check por lib sin rules: (0,1,"libraries")
        assertEquals(1, rec.check.size());
        assertArrayEquals(new long[] {0, 1}, rec.check.get(0));
        assertTrue(rec.progress.size() > 0, "progress element 'libraries'");
        assertEquals(List.of(), rec.errors);
    }

    @Test
    void versionNoSoportadaYBuildInexistente(@TempDir Path root) {
        Map<String, String> data = loaderData();

        Fabric fabric = new Fabric(ctx(root, "9.9.9"), getter(), new Downloader());
        FabricFamily.JsonRes notFound = fabric.downloadJson(data);
        assertEquals("Fabric Loader 9.9.9 not found, Available builds: 0.15.11, 0.14.0",
            notFound.error());

        LoaderContext older = new LoaderContext(
            fwd(root) + "/loader", 1, "fabric", "1.5", "latest", null, null, null, 10_000);
        FabricFamily.JsonRes unsupported = new Fabric(older, getter(), new Downloader())
            .downloadJson(data);
        assertEquals("FabricMC doesn't support Minecraft 1.5", unsupported.error());
    }

    @Test
    void getLoaderEscribeJsonCopiaJarEInyectaLoader(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("versions/1.20.5"));
        Files.write(root.resolve("versions/1.20.5/1.20.5.jar"), "vanilla".getBytes());

        LaunchOptions o = new LaunchOptions();
        o.path = fwd(root);
        o.loader = new LaunchOptions.LoaderConfig("loader", "fabric", "latest", true);
        o.downloadFileMultiple = 1;

        Recorder rec = new Recorder();
        Loader loader = new Loader(o, getter(), new Downloader(), rec);
        LoaderInstaller.InstallRes res = loader.GetLoader("1.20.5",
            System.getProperty("java.home") + "/bin/java");
        assertNull(res.error());

        String written = Files.readString(root.resolve("loader/versions/1.20.5-fabric/1.20.5-fabric.json"));
        assertTrue(written.contains("    \"id\": \"1.20.5-fabric\""),
            "indent 4 (JSON.stringify(x,null,4))");
        assertEquals("vanilla",
            Files.readString(root.resolve("loader/versions/1.20.5-fabric/1.20.5-fabric.jar")));

        JsonObject lib = res.json().getAsJsonArray("libraries").get(0).getAsJsonObject();
        assertEquals(o.path + "/loader", lib.get("loader").getAsString());

        Loader.LoaderArgs args = loader.GetArguments(res.json(), "1.20.5");
        String sep = ForgeFamily.nodePlatform().equals("win32") ? ";" : ":";
        assertEquals(List.of(
            "-Dfabric.dir=" + o.path + "/loader/libraries",
            "-Dv=1.20.5",
            "-Dsep=" + sep), args.jvm());
        assertEquals(List.of(), args.game());
    }

    @Test
    void catchExternoSinMensajeUsaFetchErrorFallback(@TempDir Path root) {
        // L2: el catch externo de downloadJson con excepción sin mensaje
        // (`new RuntimeException()`) usa fetchErrorFallback — nunca (null, null).
        VersionResolver.Getter broken = url -> {
            throw new RuntimeException();
        };
        Fabric fabric = new Fabric(ctx(root, "latest"), broken, new Downloader());
        FabricFamily.JsonRes res = fabric.downloadJson(loaderData());
        assertEquals("An error occurred while fetching Fabric JSON", res.error());
        assertNull(res.json());
    }
}
