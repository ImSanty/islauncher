package dev.voxelite.launcher.core.launch;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import dev.voxelite.launcher.core.launch.MinecraftModels.Library;
import dev.voxelite.launcher.core.launch.MinecraftModels.Os;
import dev.voxelite.launcher.core.launch.MinecraftModels.Rule;

/** T3.12: helpers de `Index.js` (path libs, hash, isold, loader, skipLibrary). */
class UtilsTest {

    @Test
    void pathLibrariesPlain() {
        Utils.LibPath p = Utils.getPathLibraries("net.minecraftforge:forge:1.19-41.0.63", null, null);
        assertEquals("net/minecraftforge/forge/1.19-41.0.63", p.path());
        assertEquals("forge-1.19-41.0.63.jar", p.name());
        assertEquals("1.19-41.0.63", p.version());
    }

    @Test
    void pathLibrariesClassifier() {
        Utils.LibPath p = Utils.getPathLibraries("a.b:c:1.0:d", null, null);
        assertEquals("a/b/c/1.0", p.path());
        assertEquals("c-1.0-d.jar", p.name());
    }

    @Test
    void pathLibrariesWithAt() {
        // rama `replace('@','.')` del original: sin sufijo ni extensión
        Utils.LibPath p = Utils.getPathLibraries("g.a:art:1.0@beta", "-natives-windows", ".zip");
        assertEquals("g/a/art/1.0", p.path());
        assertEquals("art-1.0.beta", p.name());
        assertEquals("1.0@beta", p.version());
    }

    @Test
    void pathLibrariesNativeSuffix() {
        Utils.LibPath p = Utils.getPathLibraries("org.lwjgl:lwjgl:3.3.2", "-natives-windows", null);
        assertEquals("org/lwjgl/lwjgl/3.3.2", p.path());
        assertEquals("lwjgl-3.3.2-natives-windows.jar", p.name());
    }

    @Test
    void isoldAssets() {
        assertTrue(Utils.isold("legacy"));
        assertTrue(Utils.isold("pre-1.6"));
        assertFalse(Utils.isold("1.19"));
    }

    @Test
    void loaderEndpointsConTemplates() {
        Map<String, String> forge = Utils.loader("forge");
        assertEquals("https://files.minecraftforge.net/net/minecraftforge/forge/maven-metadata.json",
            forge.get("metaData"));
        assertEquals("https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json",
            forge.get("promotions"));
        assertTrue(forge.get("install").contains("${version}"));
        assertEquals(6, forge.size());

        Map<String, String> neo = Utils.loader("neoforge");
        assertEquals("https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/neoforge",
            neo.get("metaData"));
        assertTrue(neo.get("legacyInstall").endsWith("forge-${version}-installer.jar"));

        assertEquals("https://meta.fabricmc.net/v2/versions", Utils.loader("fabric").get("metaData"));
        assertTrue(Utils.loader("fabric").get("json").contains("/loader/${version}/${build}/profile/json"));
        assertEquals("https://meta.legacyfabric.net/v2/versions", Utils.loader("legacyfabric").get("metaData"));
        assertEquals("https://meta.quiltmc.org/v3/versions", Utils.loader("quilt").get("metaData"));
        assertNull(Utils.loader("vanilla"));
        assertEquals(5, Utils.MIRRORS.size());
        assertEquals("windows", Utils.MOJANG_OS_MAP.get("win32"));
        assertEquals("osx", Utils.MOJANG_OS_MAP.get("darwin"));
        assertEquals("linux", Utils.MOJANG_OS_MAP.get("linux"));
    }

    @Test
    void skipLibraryMatrix() {
        Library noRules = new Library("a:b:1", null, null, null, null);
        assertFalse(Utils.skipLibrary(noRules, "windows"));

        Library allowWindows = new Library("a:b:1",
            List.of(new Rule("allow", new Os("windows", null), null)), null, null, null);
        assertFalse(Utils.skipLibrary(allowWindows, "windows"));

        Library allowOsx = new Library("a:b:1",
            List.of(new Rule("allow", new Os("osx", null), null)), null, null, null);
        assertTrue(Utils.skipLibrary(allowOsx, "windows"));

        Library allowNoOs = new Library("a:b:1", List.of(new Rule("allow", null, null)), null, null, null);
        assertFalse(Utils.skipLibrary(allowNoOs, "windows"));

        Library disallowNoOs = new Library("a:b:1", List.of(new Rule("disallow", null, null)), null, null, null);
        assertTrue(Utils.skipLibrary(disallowNoOs, "windows"));

        // features se saltean (continua), shouldSkip queda true
        Library withFeatures = new Library("a:b:1",
            List.of(new Rule("allow", null, Map.of("is-legacy-launcher", true))), null, null, null);
        assertTrue(Utils.skipLibrary(withFeatures, "windows"));

        // última regla gana
        Library lastWins = new Library("a:b:1", List.of(
            new Rule("allow", new Os("windows", null), null),
            new Rule("disallow", new Os("windows", null), null)), null, null, null);
        assertTrue(Utils.skipLibrary(lastWins, "windows"));
    }

    @Test
    void getFileHashSha1() throws Exception {
        Path f = Files.createTempFile("hash", ".bin");
        Files.write(f, "abc".getBytes(StandardCharsets.UTF_8));
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", Utils.getFileHash(f));
        Files.delete(f);
    }

    @Test
    void errMsgNuncaNullNiBlank() {
        // L2: el mensaje de error del launch engine nunca es null
        assertEquals("Error desconocido", Utils.errMsg(new RuntimeException()));
        assertEquals("Error desconocido", Utils.errMsg(new RuntimeException("   ")));
        assertEquals("Error desconocido", Utils.errMsg(null));
        assertEquals("boom", Utils.errMsg(new java.io.IOException("boom")));
    }
}
