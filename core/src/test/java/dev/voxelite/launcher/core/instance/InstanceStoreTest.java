package dev.voxelite.launcher.core.instance;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

import dev.voxelite.launcher.core.config.RemoteConfig;
import dev.voxelite.launcher.core.config.RemoteConfig.InstanceEntry;
import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;

/** PLAN-INSTANCES 1.5: slug/dedupe, merge servidor+local, roundtrip de instance.json. */
class InstanceStoreTest {

    private static InstanceStore store(Path root, List<String> warns) {
        return new InstanceStore(root, warns::add);
    }

    private static InstanceStore.CreateSpec spec(String name, String version, String loader, String build) {
        return new InstanceStore.CreateSpec(name, null, null, version, loader, build, null, null, null, null, 2.0, 4.0);
    }

    @Test
    void createEscribeInstanceJsonConIndent4(@TempDir Path root) throws Exception {
        InstanceStore store = store(root, new ArrayList<>());
        LocalInstance created = store.create(spec("Mi Pack", "1.21.4", "fabric", "0.16.9"), List.of());

        assertEquals("Mi Pack", created.name());
        assertEquals(LocalInstance.SOURCE, created.source());
        assertTrue(created.hasLoader());
        assertEquals("fabric", created.loader().normalizedType());

        Path json = root.resolve("Mi Pack").resolve(InstanceStore.FILE);
        assertTrue(Files.isRegularFile(json));
        String text = Files.readString(json);
        String[] lines = text.split("\n");
        assertTrue(lines[1].startsWith("    \""), "indent 4 en la segunda linea: " + lines[1]);
        assertTrue(text.contains("\"minecraft_version\": \"1.21.4\""));
        assertTrue(text.contains("\"source\": \"local\""));

        for (String data : InstanceStore.DATA_DIRS) {
            assertTrue(Files.isDirectory(root.resolve("Mi Pack").resolve(data)));
        }
        // el staging residual no queda
        assertFalse(Files.exists(root.resolve("Mi Pack.tmp")));
    }

    @Test
    void roundtripLeeLosCampos(@TempDir Path root) throws Exception {
        InstanceStore store = store(root, new ArrayList<>());
        store.create(spec("Round", "1.20.1", "forge", "47.2.0"), List.of());

        LocalInstance read = LocalInstance.read(root.resolve("Round").resolve(InstanceStore.FILE));
        assertEquals("Round", read.name());
        assertEquals("1.20.1", read.minecraftVersion());
        assertEquals("forge", read.loader().type());
        assertEquals("47.2.0", read.loader().build());
        assertEquals(2.0, read.memory().min());
        assertEquals(4.0, read.memory().max());
        assertNull(read.java().path());
        assertNull(read.java().args());
        assertNull(read.java().env());
        assertNull(read.lastLaunch());
        assertNotNull(read.created());
    }

    /** Overrides java por instancia (path/version/args/env) roundtrip + duplicate. */
    @Test
    void javaOverridesRoundtripYDuplicate(@TempDir Path root) throws Exception {
        InstanceStore store = store(root, new ArrayList<>());
        InstanceStore.CreateSpec spec = new InstanceStore.CreateSpec("JOverride", null, null, "1.21.4",
            null, null, "C:/java/javaw.exe", "21", "-XX:+UseG1GC", "KEY=VALUE", null, null);
        store.create(spec, List.of());

        LocalInstance read = LocalInstance.read(root.resolve("JOverride").resolve(InstanceStore.FILE));
        assertEquals("C:/java/javaw.exe", read.java().path());
        assertEquals("21", read.java().version());
        assertEquals("-XX:+UseG1GC", read.java().args());
        assertEquals("KEY=VALUE", read.java().env());

        LocalInstance copy = store.duplicate("JOverride");
        LocalInstance copyRead = LocalInstance.read(store.pathOf(copy.name()).resolve(InstanceStore.FILE));
        assertEquals("-XX:+UseG1GC", copyRead.java().args());
        assertEquals("KEY=VALUE", copyRead.java().env());
        assertEquals("C:/java/javaw.exe", copyRead.java().path());
    }

    /** Folder puede diferir del slug (name "Test" con folder "Test (2)"):
     *  pathOf/delete/update deben resolverlo por escaneo, no por sanitize. */
    @Test
    void pathOfResuelveFolderDiferenteDelSlug(@TempDir Path root) throws Exception {
        InstanceStore store = store(root, new ArrayList<>());
        Path folder = root.resolve("Test (2)");
        Files.createDirectories(folder);
        LocalInstance manual = new LocalInstance("Test", null, null, LocalInstance.SOURCE, "1.21.1",
            new LocalInstance.Loader(null, null), new LocalInstance.Java(null, null, null, null),
            new LocalInstance.Memory(null, null), 1L, null);
        manual.write(folder.resolve(InstanceStore.FILE));

        assertEquals(folder, store.pathOf("Test"));
        store.update(new InstanceStore.CreateSpec("Test", null, null, "1.20.1",
            null, null, null, null, null, null, null, null), "Test", List.of());
        assertTrue(Files.isDirectory(folder), "update con mismo nombre no mueve la carpeta");
        store.delete("Test");
        assertFalse(Files.exists(folder));
    }

    /** update: renombra display + carpeta y reescribe version/loader/java/mem. */
    @Test
    void updateRenombraYReescribeCampos(@TempDir Path root) throws Exception {
        InstanceStore store = store(root, new ArrayList<>());
        store.create(spec("Old", "1.21.4", "fabric", "0.16.9"), List.of());

        InstanceStore.CreateSpec edited = new InstanceStore.CreateSpec("New", null, null, "1.20.1",
            "forge", "47.2.0", null, null, "-Xmx4G", null, 4.0, 4.0);
        LocalInstance updated = store.update(edited, "Old", List.of());

        assertEquals("New", updated.name());
        assertEquals("1.20.1", updated.minecraftVersion());
        assertEquals("forge", updated.loader().type());
        assertEquals("-Xmx4G", updated.java().args());
        assertEquals(4.0, updated.memory().max());
        assertFalse(Files.exists(root.resolve("Old")));
        assertTrue(Files.isRegularFile(root.resolve("New").resolve(InstanceStore.FILE)));
    }

    @Test
    void vanillaSinLoader(@TempDir Path root) throws Exception {
        InstanceStore store = store(root, new ArrayList<>());
        LocalInstance created = store.create(spec("Vanilla", "1.21.4", "none", null), List.of());
        assertFalse(created.hasLoader());
        assertNull(created.loader().normalizedType());
        assertNull(created.loader().build());
    }

    @Test
    void dedupeDeNombreEntreLocales(@TempDir Path root) throws Exception {
        InstanceStore store = store(root, new ArrayList<>());
        store.create(spec("Pack", "1.21.4", null, null), List.of());
        LocalInstance second = store.create(spec("Pack", "1.21.4", null, null), List.of());
        LocalInstance third = store.create(spec("Pack", "1.21.4", null, null), List.of());

        assertEquals("Pack (2)", second.name());
        assertEquals("Pack (3)", third.name());
        assertEquals(List.of("Pack", "Pack (2)", "Pack (3)"),
            store.list().stream().map(LocalInstance::name).toList());
    }

    @Test
    void colisionConServidorBloqueada(@TempDir Path root) {
        InstanceStore store = store(root, new ArrayList<>());
        InstanceException e = assertThrows(InstanceException.class,
            () -> store.create(spec("Servidor", "1.21.4", null, null), List.of("servidor")));
        assertTrue(e.getMessage().contains("servidor"));
    }

    @Test
    void slugSanitizaYNombresReservados(@TempDir Path root) throws Exception {
        InstanceStore store = store(root, new ArrayList<>());
        assertEquals("a_b_c_d", InstanceStore.sanitize("a/b\\c:d"));
        assertEquals("_CON", InstanceStore.sanitize("CON"));
        assertEquals("instancia", InstanceStore.sanitize("  "));
        assertEquals("Mi Pack", InstanceStore.sanitize("Mi   Pack."));

        LocalInstance created = store.create(spec("Mod Pack: ¿listo?", "1.21.4", null, null), List.of());
        assertEquals("Mod Pack: ¿listo?", created.name());
        assertTrue(Files.isDirectory(root.resolve(InstanceStore.sanitize(created.name()))));
    }

    @Test
    void unifiedMantieneServidorYAnadeLocales(@TempDir Path root) throws Exception {
        InstanceStore store = store(root, new ArrayList<>());
        store.create(spec("Local", "1.21.4", "quilt", "latest"), List.of());

        InstanceEntry server = new InstanceEntry("Server", "https://files/x", Boolean.TRUE,
            List.of("logs"), Boolean.TRUE, List.of("ana"), "online",
            new RemoteConfig.Loader("1.20.1", "forge", "47.2.0"), null);

        List<InstanceEntry> unified = store.unified(List.of(server));
        assertEquals(2, unified.size());
        assertSame(server, unified.get(0));

        InstanceEntry local = unified.get(1);
        assertEquals("Local", local.name());
        assertTrue(local.isLocal());
        assertEquals(Boolean.FALSE, local.verify());
        assertEquals(Boolean.FALSE, local.whitelistActive());
        assertNull(local.status());
        assertNull(local.url());
        assertEquals("1.21.4", local.loadder().minecraftVersion());
        assertEquals("quilt", local.loadder().loadderType());
        assertEquals("latest", local.loadder().loadderVersion());
    }

    @Test
    void unifiedSinServidorSoloLocales(@TempDir Path root) throws Exception {
        InstanceStore store = store(root, new ArrayList<>());
        store.create(spec("Solo", "1.21.4", null, null), List.of());
        List<InstanceEntry> unified = store.unified(List.of());
        assertEquals(1, unified.size());
        assertEquals("Solo", unified.get(0).name());
        assertTrue(unified.get(0).isLocal());
    }

    @Test
    void duplicateCopiaLosDatos(@TempDir Path root) throws Exception {
        InstanceStore store = store(root, new ArrayList<>());
        LocalInstance base = store.create(spec("Base", "1.21.4", "fabric", "latest"), List.of());
        Path mods = root.resolve("Base").resolve("mods");
        Files.createDirectories(mods);
        Files.writeString(mods.resolve("mod.jar"), "jar");

        LocalInstance copy = store.duplicate("Base");
        assertEquals("Base (copia)", copy.name());
        assertTrue(Files.isRegularFile(root.resolve("Base (copia)").resolve("mods/mod.jar")));
        assertEquals("fabric", copy.loader().type());
    }

    @Test
    void renameActualizaNombreYCarpeta(@TempDir Path root) throws Exception {
        InstanceStore store = store(root, new ArrayList<>());
        store.create(spec("Viejo", "1.21.4", null, null), List.of());
        Files.writeString(root.resolve("Viejo").resolve("mods").resolve("a.txt"), "x");

        LocalInstance renamed = store.rename("Viejo", "Nuevo");
        assertEquals("Nuevo", renamed.name());
        assertTrue(Files.isDirectory(root.resolve("Nuevo")));
        assertFalse(Files.exists(root.resolve("Viejo")));
        assertTrue(Files.isRegularFile(root.resolve("Nuevo").resolve("mods/a.txt")));
        assertEquals("Nuevo", store.find("Nuevo").orElseThrow().name());
    }

    @Test
    void deleteBorraLaCarpeta(@TempDir Path root) throws Exception {
        InstanceStore store = store(root, new ArrayList<>());
        store.create(spec("Borrar", "1.21.4", null, null), List.of());
        store.delete("Borrar");
        assertFalse(Files.exists(root.resolve("Borrar")));
        assertTrue(store.list().isEmpty());
    }

    @Test
    void localAssetsScanConHashNull(@TempDir Path root) throws Exception {
        InstanceStore store = store(root, new ArrayList<>());
        store.create(spec("Assets", "1.21.4", null, null), List.of());
        Path base = root.resolve("Assets");
        Files.writeString(base.resolve("mods").resolve("a.jar"), "12345");
        Files.createDirectories(base.resolve("config"));
        Files.writeString(base.resolve("config").resolve("b.txt"), "ab");
        Files.createDirectories(base.resolve("saves").resolve("mundo"));
        Files.writeString(base.resolve("saves/mundo/level.dat"), "x");

        List<DownloadFile> assets = store.localAssets("Assets");
        assertEquals(3, assets.size());
        for (DownloadFile file : assets) {
            assertNull(file.sha1());
            assertNull(file.url());
            assertTrue(file.path().startsWith("instances/Assets/"), file.path());
        }
        DownloadFile jar = assets.stream().filter(f -> f.path().endsWith("mods/a.jar")).findFirst().orElseThrow();
        assertEquals(5L, jar.size());
    }

    @Test
    void instanceCorruptaSeSalteaConWarn(@TempDir Path root) throws Exception {
        List<String> warns = new ArrayList<>();
        InstanceStore store = store(root, warns);
        Files.createDirectories(root.resolve("Rota"));
        Files.writeString(root.resolve("Rota").resolve(InstanceStore.FILE), "{json roto");
        store.create(spec("Sana", "1.21.4", null, null), List.of());

        assertEquals(1, store.list().size());
        assertEquals("Sana", store.list().get(0).name());
        assertFalse(warns.isEmpty());
    }

    @Test
    void readerFailFastSinName(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("X"));
        Files.writeString(root.resolve("X").resolve(InstanceStore.FILE), "{\"minecraft_version\":\"1.21.4\"}");
        assertThrows(InstanceException.class, () -> LocalInstance.read(root.resolve("X").resolve(InstanceStore.FILE)));
    }

    @Test
    void findAceptaNombreOCarpeta(@TempDir Path root) throws Exception {
        InstanceStore store = store(root, new ArrayList<>());
        store.create(spec("Mi Pack", "1.21.4", null, null), List.of());
        assertEquals("Mi Pack", store.find("mi pack").orElseThrow().name());
        assertEquals("Mi Pack", store.find("Mi Pack").orElseThrow().name());
        assertTrue(store.find("Inexistente").isEmpty());
    }
}