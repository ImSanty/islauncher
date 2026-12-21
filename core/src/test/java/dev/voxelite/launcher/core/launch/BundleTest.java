package dev.voxelite.launcher.core.launch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;

/** T3.12: `checkBundle` (fast pass + hash), `getTotalSize`, `checkFiles` (borra lo extra). */
class BundleTest {

    private static final String SHA1_ABC = "a9993e364706816aba3e25717850c26c9cd0d89d";

    private static String fwd(Path p) {
        return p.toString().replace('\\', '/');
    }

    @Test
    void checkBundleClassificaArchivos(@TempDir Path root) throws Exception {
        LaunchOptions options = new LaunchOptions();
        options.path = fwd(root);
        options.ignored = new java.util.ArrayList<>(List.of("options/ignored.txt"));

        Files.createDirectories(root.resolve("libraries"));
        Files.write(root.resolve("libraries/b.jar"), "abc".getBytes());
        Files.write(root.resolve("libraries/c.jar"), "abc".getBytes());
        Files.write(root.resolve("libraries/d.jar"), "xyz".getBytes());
        Files.createDirectories(root.resolve("options"));
        Files.write(root.resolve("options/ignored.txt"), "zzz".getBytes());

        List<DownloadFile> bundle = List.of(
            new DownloadFile(SHA1_ABC, 10L, "libraries/a.jar", "libraries", null, null, null, null),
            new DownloadFile(SHA1_ABC, 3L, "libraries/b.jar", "libraries", null, null, null, null),
            new DownloadFile(SHA1_ABC, 5L, "libraries/c.jar", "libraries", null, null, null, null),
            new DownloadFile(SHA1_ABC, 3L, "libraries/d.jar", "libraries", null, null, null, null),
            new DownloadFile("aaa", 3L, "options/ignored.txt", "options", null, null, null, null),
            new DownloadFile(null, null, "version.json", "CFILE", null, "hello", null, null));

        List<String> checkEvents = new ArrayList<>();
        Bundle bundle1 = new Bundle(options);
        bundle1.setListener((checked, total, element) ->
            checkEvents.add(checked + "/" + total + ":" + element));

        List<DownloadFile> toDownload = bundle1.checkBundle(bundle);

        // a: no existe; c: size mismatch; d: hash mismatch. b y ignored NO.
        assertEquals(3, toDownload.size());
        List<String> paths = toDownload.stream().map(f -> f.path().replace(fwd(root) + "/", "")).sorted().toList();
        assertEquals(List.of("libraries/a.jar", "libraries/c.jar", "libraries/d.jar"), paths);

        // CFILE escrito en disco, no va a la lista
        assertEquals("hello", Files.readString(root.resolve("version.json")));

        // check events: b y d se hashean → 2 eventos; workers paralelos → orden no garantizado
        assertEquals(2, checkEvents.size());
        assertTrue(checkEvents.contains("2/2:Checking files"), checkEvents.toString());
        assertTrue(checkEvents.stream().allMatch(e -> e.matches("\\d+/2:Checking files")),
            checkEvents.toString());
    }

    /** PLAN-INSTANCES 2.1/2.5: assets locales (hash null) se saltean, no se descargan. */
    @Test
    void localAssetsSinHashSeSaltean(@TempDir Path root) throws Exception {
        LaunchOptions options = new LaunchOptions();
        options.path = fwd(root);
        options.instance = "Local";

        Files.createDirectories(root.resolve("instances/Local/mods"));
        Files.write(root.resolve("instances/Local/mods/mod.jar"), "jar".getBytes());
        Files.createDirectories(root.resolve("instances/Local/config"));
        Files.write(root.resolve("instances/Local/config/b.txt"), "cfg".getBytes());

        List<DownloadFile> local = List.of(
            new DownloadFile(null, 3L, "instances/Local/mods/mod.jar", null, null, null, null, null),
            new DownloadFile(null, 3L, "instances/Local/config/b.txt", null, null, null, null, null));

        assertEquals(List.of(), new Bundle(options).checkBundle(local));
    }

    /** PLAN-INSTANCES 2.4: con verify, los assets locales quedan en verifyList (no se borran). */
    @Test
    void checkFilesConservaLocalAssets(@TempDir Path root) throws Exception {
        LaunchOptions options = new LaunchOptions();
        options.path = fwd(root);
        options.instance = "Local";

        String base = fwd(root) + "/instances/Local";
        Files.createDirectories(root.resolve("instances/Local/mods"));
        Files.write(root.resolve("instances/Local/mods/mod.jar"), "jar".getBytes());
        Files.createDirectories(root.resolve("instances/Local/saves"));
        Files.write(root.resolve("instances/Local/saves/level.dat"), "x".getBytes());
        Files.write(root.resolve("instances/Local/sin-listar.txt"), "x".getBytes());

        List<DownloadFile> bundle = List.of(
            new DownloadFile(null, 3L, base + "/mods/mod.jar", null, null, null, null, null),
            new DownloadFile(null, 1L, base + "/saves/level.dat", null, null, null, null, null));

        new Bundle(options).checkFiles(bundle);

        assertTrue(Files.exists(root.resolve("instances/Local/mods/mod.jar")));
        assertTrue(Files.exists(root.resolve("instances/Local/saves/level.dat")));
        assertFalse(Files.exists(root.resolve("instances/Local/sin-listar.txt")));
    }

    @Test
    void totalSizeSumaSizes(@TempDir Path root) {
        LaunchOptions options = new LaunchOptions();
        options.path = fwd(root);
        Bundle b = new Bundle(options);
        long total = b.getTotalSize(List.of(
            new DownloadFile(null, 100L, "a.jar", "libraries", null, null, null, null),
            new DownloadFile(null, null, "b.json", "CFILE", null, "x", null, null),
            new DownloadFile(null, 50L, "c.jar", "libraries", null, null, null, null)));
        assertEquals(150, total);
    }

    @Test
    void checkFilesBorraLoQueNoEstaEnElBundle(@TempDir Path root) throws Exception {
        LaunchOptions options = new LaunchOptions();
        options.path = fwd(root);

        String rootPath = fwd(root);
        Files.createDirectories(root.resolve("libraries"));
        Files.write(root.resolve("libraries/a.jar"), "A".getBytes());
        Files.write(root.resolve("extra.txt"), "x".getBytes());
        Files.createDirectories(root.resolve("loader"));
        Files.write(root.resolve("loader/x.jar"), "L".getBytes());
        Files.createDirectories(root.resolve("runtime"));
        Files.write(root.resolve("runtime/y.jar"), "R".getBytes());
        Files.createDirectories(root.resolve("options"));
        Files.write(root.resolve("options/ignored.txt"), "I".getBytes());
        Files.createDirectories(root.resolve("assets")); // vacía → se borra

        List<DownloadFile> bundle = List.of(
            new DownloadFile(null, null, rootPath + "/libraries/a.jar", "libraries", null, null, null, null));
        options.ignored = new java.util.ArrayList<>(List.of("options/ignored.txt"));

        new Bundle(options).checkFiles(bundle);

        assertTrue(Files.exists(root.resolve("libraries/a.jar")));
        assertFalse(Files.exists(root.resolve("extra.txt")));
        assertTrue(Files.exists(root.resolve("loader/x.jar")));
        assertTrue(Files.exists(root.resolve("runtime/y.jar")));
        assertTrue(Files.exists(root.resolve("options/ignored.txt")));
        assertFalse(Files.exists(root.resolve("assets")));
    }
}
