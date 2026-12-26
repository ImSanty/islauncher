package dev.voxelite.launcher.core.instance;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** PLAN-INSTANCES 5.1/5.2: zip simple y .mrpack con exclusiones. */
class ModpackExportTest {

    private static InstanceStore storeWith(Path root, String name, String loader, String build) throws Exception {
        InstanceStore store = new InstanceStore(root.resolve("instances"));
        store.create(new InstanceStore.CreateSpec(name, null, null, "1.21.4", loader, build,
            null, null, null, null, 2.0, 4.0), List.of());
        Path dir = store.pathOf(name);
        Files.createDirectories(dir.resolve("mods"));
        Files.writeString(dir.resolve("mods/mod.jar"), "jar");
        Files.createDirectories(dir.resolve("saves/mundo"));
        Files.writeString(dir.resolve("saves/mundo/level.dat"), "save");
        Files.createDirectories(dir.resolve("logs"));
        Files.writeString(dir.resolve("logs/latest.log"), "log");
        Files.createDirectories(dir.resolve("crash-reports"));
        Files.writeString(dir.resolve("crash-reports/crash.txt"), "boom");
        return store;
    }

    private static List<String> entries(Path zip) throws Exception {
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
            List<String> out = new java.util.ArrayList<>();
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                out.add(entry.getName());
            }
            return out;
        }
    }

    @Test
    void zipExcluyeLogsYCrasheReports(@TempDir Path root) throws Exception {
        InstanceStore store = storeWith(root, "Backup", null, null);
        Path zip = root.resolve("out.zip");
        ModpackExport.exportZip(store, "Backup", zip);

        List<String> names = entries(zip);
        assertTrue(names.contains("mods/mod.jar"), names.toString());
        assertTrue(names.contains("saves/mundo/level.dat"), names.toString());
        assertTrue(names.contains(InstanceStore.FILE), names.toString());
        assertTrue(names.stream().noneMatch(n -> n.startsWith("logs/")), names.toString());
        assertTrue(names.stream().noneMatch(n -> n.startsWith("crash-reports/")), names.toString());
    }

    @Test
    void mrpackLlevaIndexYOverrides(@TempDir Path root) throws Exception {
        InstanceStore store = storeWith(root, "Mr", "fabric", "0.16.9");
        Path pack = root.resolve("out.mrpack");
        ModpackExport.exportMrpack(store, "Mr", pack);

        List<String> names = entries(pack);
        assertTrue(names.contains("modrinth.index.json"), names.toString());
        assertTrue(names.contains("overrides/mods/mod.jar"), names.toString());
        assertTrue(names.stream().noneMatch(n -> n.startsWith("logs/")), names.toString());
        assertTrue(names.stream().noneMatch(n -> n.endsWith(InstanceStore.FILE)), names.toString());

        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(pack))) {
            ZipEntry entry = in.getNextEntry();
            JsonObject index = JsonParser
                .parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals(1, index.get("formatVersion").getAsInt());
            assertEquals("minecraft", index.get("game").getAsString());
            assertEquals("Mr", index.get("name").getAsString());
            JsonObject dependencies = index.getAsJsonObject("dependencies");
            assertEquals("1.21.4", dependencies.get("minecraft").getAsString());
            assertEquals("0.16.9", dependencies.get("fabric-loader").getAsString());
            assertEquals(0, index.getAsJsonArray("files").size());
            assertNotNull(entry);
        }
    }

    @Test
    void instanciaInexistenteFalla(@TempDir Path root) throws Exception {
        InstanceStore store = new InstanceStore(root.resolve("instances"));
        assertThrows(InstanceException.class, () -> ModpackExport.exportZip(store, "Fantasma", root.resolve("x.zip")));
    }
}