package dev.voxelite.launcher.core.instance;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;

import dev.voxelite.launcher.core.launch.Utils;

/** PLAN-INSTANCES 4.1/4.2/4.3: parse de .mrpack, install con sha512 y deteccion MultiMC. */
class ModpackImportTest {

    private HttpServer server;
    private String base;
    private byte[] jarBytes;

    @BeforeEach
    void startServer() throws Exception {
        jarBytes = "mod-jar".getBytes(StandardCharsets.UTF_8);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/a.jar", ex -> {
            ex.sendResponseHeaders(200, jarBytes.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(jarBytes);
            }
        });
        server.createContext("/bad.jar", ex -> {
            byte[] wrong = "otro".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, wrong.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(wrong);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    /** 4.x: copyTree emite progreso por archivo (element "copy") — el flyout
     *  muestra % real durante la copia (antes la copia corría en 0%). */
    @Test
    void copyTreeEmitsProgress(@TempDir Path dir) throws Exception {
        Path src = Files.createDirectories(dir.resolve("src"));
        Path mods = Files.createDirectories(src.resolve("mods"));
        Files.writeString(mods.resolve("a.jar"), "a");
        Files.writeString(mods.resolve("b.jar"), "b");
        Files.writeString(src.resolve("instance.json"), "{}");
        List<int[]> events = new ArrayList<>();
        ModpackImport.copyTree(src, dir.resolve("dst"), List.of("instance.json", "logs"),
            new ModpackImport.Progress() {
                @Override
                public void error(String message) {
                }

                @Override
                public void progress(long downloaded, long total, String element) {
                    assertEquals("copy", element);
                    events.add(new int[] { (int) downloaded, (int) total });
                }
            });
        assertEquals(2, events.size());
        assertEquals(1, events.get(0)[0]); /* primer archivo copiado */
        assertEquals(2, events.get(0)[1]); /* total = archivos copiables */
        assertEquals(2, events.get(1)[0]);
        assertEquals(2, events.get(1)[1]);
        assertTrue(Files.exists(dir.resolve("dst/mods/a.jar")));
        assertTrue(Files.exists(dir.resolve("dst/mods/b.jar")));
    }

    private static void writeZip(Path zip, String... entries) throws Exception {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            for (int i = 0; i < entries.length; i += 2) {
                out.putNextEntry(new ZipEntry(entries[i]));
                out.write(entries[i + 1].getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
    }

    private static String sha512(byte[] bytes) throws Exception {
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-512");
        byte[] hash = digest.digest(bytes);
        StringBuilder out = new StringBuilder();
        for (byte b : hash) {
            out.append(String.format("%02x", b));
        }
        return out.toString();
    }

    private static ModpackImport.Progress recorder(List<String> errors) {
        return new ModpackImport.Progress() {
            @Override
            public void error(String message) {
                errors.add(message);
            }
        };
    }

    private static String index(String files, String dependencies) {
        return """
            {"formatVersion":1,"game":"minecraft","name":"Pack Mr","version":"1.0.0",
             "dependencies":%s,"files":[%s]}
            """.formatted(dependencies, files).replace("\n", "");
    }

    @Test
    void parseMrpackTomaVersionLoaderYFiles(@TempDir Path root) throws Exception {
        Path zip = root.resolve("pack.mrpack");
        String files = """
            {"path":"mods/a.jar","fileSize":7,"downloads":["%s/a.jar"],
             "hashes":{"sha512":"abc"},"env":{"client":"required"}},
            {"path":"mods/unsupported.jar","downloads":["%s/a.jar"],"env":{"client":"unsupported"}},
            {"path":"mods/optional.jar","downloads":["%s/a.jar"],"env":{"client":"optional"}},
            {"path":"../escape.jar","downloads":["%s/a.jar"]},
            {"path":"mods/gh.jar","downloads":["https://github.com/x/y.jar"],"hashes":{"sha1":"def"}}
            """.formatted(base, base, base, base).replace("\n", "");
        writeZip(zip,
            "modrinth.index.json", index(files, """
                {"minecraft":"1.21.4","fabric-loader":"0.16.9"}""".replace("\n", "")),
            "overrides/config/extra.txt", "cfg",
            "mods/preinstalled.jar", "pre");

        ModpackImport.PackInfo info = ModpackImport.fromMrpack(zip);

        assertEquals("Pack Mr", info.name());
        assertEquals("1.21.4", info.minecraftVersion());
        assertEquals("fabric", info.loaderType());
        assertEquals("0.16.9", info.loaderBuild());
        // unsupported se excluye; escape.jar se descarta con warning
        assertEquals(3, info.files().size());
        assertTrue(info.warnings().stream().anyMatch(w -> w.contains("escape.jar")), info.warnings().toString());
        assertTrue(info.warnings().stream().anyMatch(w -> w.contains("github.com")), info.warnings().toString());
        ModpackImport.PackFile optional = info.files().stream()
            .filter(f -> f.path().equals("mods/optional.jar")).findFirst().orElseThrow();
        assertTrue(optional.optional());
    }

    @Test
    void installMrpackDescargaVerificaYCopiaOverrides(@TempDir Path root) throws Exception {
        Path store = root.resolve("instances");
        InstanceStore instances = new InstanceStore(store);
        Path zip = root.resolve("pack.mrpack");
        String sha = sha512(jarBytes);
        String files = """
            {"path":"mods/a.jar","fileSize":%d,"downloads":["%s/a.jar"],"hashes":{"sha512":"%s"}},
            {"path":"mods/optional.jar","fileSize":%d,"downloads":["%s/a.jar"],"hashes":{"sha512":"%s"},"env":{"client":"optional"}}
            """.formatted(jarBytes.length, base, sha, jarBytes.length, base, sha).replace("\n", "");
        writeZip(zip,
            "modrinth.index.json", index(files, """
                {"minecraft":"1.21.4"}""".replace("\n", "")),
            "overrides/config/extra.txt", "cfg",
            "mods/preinstalled.jar", "pre");

        List<String> errors = new ArrayList<>();
        LocalInstance installed = ModpackImport.importMrpack(instances, zip, List.of(),
            recorder(errors), 2, 30_000);

        Path dir = instances.pathOf(installed.name());
        assertEquals("Pack Mr", installed.name());
        assertEquals("1.21.4", installed.minecraftVersion());
        assertTrue(Files.readString(dir.resolve("mods/a.jar")).equals("mod-jar"));
        assertTrue(Files.readString(dir.resolve("config/extra.txt")).equals("cfg"));
        assertTrue(Files.readString(dir.resolve("mods/preinstalled.jar")).equals("pre"));
        assertTrue(Files.exists(dir.resolve("mods/optional.jar.disabled")));
        assertFalse(Files.exists(dir.resolve("mods/optional.jar")));
        // solo quedan los warnings de host (el server de test no es Modrinth)
        assertTrue(errors.stream().noneMatch(e -> e.contains("Hash") || e.contains("descarto")), errors.toString());
    }

    @Test
    void installDescartaArchivoConHashInvalido(@TempDir Path root) throws Exception {
        Path store = root.resolve("instances");
        InstanceStore instances = new InstanceStore(store);
        Path zip = root.resolve("pack.mrpack");
        String files = """
            {"path":"mods/bad.jar","fileSize":4,"downloads":["%s/bad.jar"],"hashes":{"sha512":"deadbeef"}}
            """.formatted(base).replace("\n", "");
        writeZip(zip, "modrinth.index.json", index(files, """
            {"minecraft":"1.21.4"}""".replace("\n", "")));

        List<String> errors = new ArrayList<>();
        ModpackImport.importMrpack(instances, zip, List.of(), recorder(errors), 2, 30_000);

        assertTrue(errors.stream().anyMatch(e -> e.contains("Hash invalido")), errors.toString());
        assertFalse(Files.exists(instances.pathOf("Pack Mr").resolve("mods/bad.jar")));
    }

    @Test
    void detectaMultiMcEnCarpeta(@TempDir Path root) throws Exception {
        Path pack = root.resolve("pack");
        Files.createDirectories(pack);
        Files.writeString(pack.resolve("instance.cfg"), "InterfaceVersion=1.2\nname=Mi MMC\n");
        Files.writeString(pack.resolve("mmc-pack.json"), """
            {"components":[{"uid":"net.minecraft","version":"1.20.1"},{"uid":"net.fabricmc.fabric-loader","version":"0.15.11"}]}
            """);
        Files.createDirectories(pack.resolve("mods"));
        Files.writeString(pack.resolve("mods/mod.jar"), "jar");

        ModpackImport.PackInfo info = ModpackImport.fromFolder(pack);
        assertEquals("Mi MMC", info.name());
        assertEquals("1.20.1", info.minecraftVersion());
        assertEquals("fabric", info.loaderType());
        assertEquals("0.15.11", info.loaderBuild());

        InstanceStore instances = new InstanceStore(root.resolve("instances"));
        ModpackImport.Prepared prepared = ModpackImport.prepare(pack);
        LocalInstance installed = ModpackImport.installPrepared(instances, prepared, info, List.of(),
            recorder(new ArrayList<>()), 1, 0);
        assertTrue(Files.isRegularFile(instances.pathOf(installed.name()).resolve("mods/mod.jar")));
        assertFalse(prepared.temporary());
    }

    @Test
    void detectaMultiMcEnZip(@TempDir Path root) throws Exception {
        Path zip = root.resolve("mmc.zip");
        writeZip(zip,
            "instance.cfg", "name=Zip MMC\n",
            "mmc-pack.json", """
                {"components":[{"uid":"net.minecraft","version":"1.21.1"},{"uid":"net.neoforged","version":"21.1.7"}]}
                """.replace("\n", ""),
            "mods/mod.jar", "jar");

        ModpackImport.Prepared prepared = ModpackImport.prepare(zip);
        ModpackImport.PackInfo info = prepared.info();
        assertEquals("Zip MMC", info.name());
        assertEquals("1.21.1", info.minecraftVersion());
        assertEquals("neoforge", info.loaderType());
        assertTrue(prepared.temporary());
        ModpackImport.discard(prepared);
        assertFalse(Files.exists(prepared.workDir()));
    }

    /** Zip sin metadatos: la UI completa version/loader y se instala. */
    @Test
    void zipSinMetadatosSeCompletaDesdeLaUi(@TempDir Path root) throws Exception {
        Path zip = root.resolve("generico.zip");
        writeZip(zip, "mods/mod.jar", "jar", "config/a.txt", "cfg");
        InstanceStore instances = new InstanceStore(root.resolve("instances"));

        ModpackImport.Prepared prepared = ModpackImport.prepare(zip);
        assertNull(prepared.info().minecraftVersion());
        ModpackImport.PackInfo completo = new ModpackImport.PackInfo(prepared.info().name(),
            "1.21.4", "fabric", "0.16.9", List.of(), List.of());
        LocalInstance installed = ModpackImport.installPrepared(instances, prepared, completo, List.of(),
            recorder(new ArrayList<>()), 1, 0);

        assertTrue(Files.isRegularFile(instances.pathOf(installed.name()).resolve("mods/mod.jar")));
        assertEquals("1.21.4", installed.minecraftVersion());
        assertFalse(Files.exists(prepared.workDir()));
    }

    @Test
    void sinMetadatosDevuelveVersionNull(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("mods"));
        Files.writeString(root.resolve("mods/x.txt"), "x");
        ModpackImport.PackInfo info = ModpackImport.fromFolder(root);
        assertNull(info.minecraftVersion());
        assertNull(info.loaderType());
        assertNotNull(info.name());
    }

    @Test
    void mrpackSinIndexFalla(@TempDir Path root) throws Exception {
        Path zip = root.resolve("no.mrpack");
        writeZip(zip, "README.txt", "hola");
        assertThrows(InstanceException.class, () -> ModpackImport.fromMrpack(zip));
    }
}