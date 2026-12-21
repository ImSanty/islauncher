package dev.voxelite.launcher.core.launch;

import java.util.List;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import dev.voxelite.launcher.core.launch.MinecraftModels.VersionEntry;

/** PLAN-INSTANCES 3.1/3.2: manifest de Mojang + builds de loader por endpoint. */
class LoaderCatalogTest {

    private static LoaderCatalog.Getter getter(String body) {
        return url -> body;
    }

    @Test
    void minecraftFiltraPorTipo() throws Exception {
        String manifest = """
            {"latest":{"release":"1.21.4","snapshot":"24w03a"},
             "versions":[
               {"id":"1.21.4","type":"release","url":"https://x/1"},
               {"id":"24w03a","type":"snapshot","url":"https://x/2"},
               {"id":"1.21.4-rc1","type":"old_beta","url":"https://x/3"}]}
            """;
        List<VersionEntry> all = LoaderCatalog.minecraft(getter(manifest), "all");
        assertEquals(List.of("1.21.4", "24w03a"), all.stream().map(VersionEntry::id).toList());

        List<VersionEntry> release = LoaderCatalog.minecraft(getter(manifest), "release");
        assertEquals(List.of("1.21.4"), release.stream().map(VersionEntry::id).toList());

        List<VersionEntry> snapshot = LoaderCatalog.minecraft(getter(manifest), "snapshot");
        assertEquals(List.of("24w03a"), snapshot.stream().map(VersionEntry::id).toList());
    }

    @Test
    void forgeBuildsPorVersionDeMc() throws Exception {
        String meta = """
            {"1.20.5":["1.20.5-20.5.0-beta","1.20.5-20.5.1"],"1.21.4":["1.21.4-21.4.3"]}
            """;
        assertEquals(List.of("1.21.4-21.4.3"), LoaderCatalog.loaderBuilds(getter(meta), "forge", "1.21.4"));
        assertEquals(List.of(), LoaderCatalog.loaderBuilds(getter(meta), "forge", "1.16.5"));
    }

    @Test
    void neoforgeMapeaVersionAMinecraft() throws Exception {
        String meta = """
            {"isSnapshot":false,"versions":["21.4.4","21.4.4-beta","20.6.130","0.25w14craftmine.3-beta"]}
            """;
        List<String> builds = LoaderCatalog.loaderBuilds(getter(meta), "neoforge", "1.21.4");
        assertTrue(builds.contains("21.4.4"), builds.toString());
        assertTrue(builds.contains("21.4.4-beta"), builds.toString());
        assertFalse(builds.contains("20.6.130"), builds.toString());
    }

    @Test
    void fabricLeeElArrayPerVersion() throws Exception {
        String meta = """
            [{"loader":{"version":"0.16.9","stable":true},"intermediary":{"version":"1.21.4"}},
             {"loader":{"version":"0.16.8","stable":false}}]
            """;
        assertEquals(List.of("0.16.9", "0.16.8"), LoaderCatalog.loaderBuilds(getter(meta), "fabric", "1.21.4"));
        assertEquals(List.of("0.20.0"), LoaderCatalog.loaderBuilds(getter("[{\"loader\":{\"version\":\"0.20.0\"}}]"),
            "quilt", "1.21.4"));
    }

    @Test
    void tipoDesconocidoDevuelveVacio() throws Exception {
        assertEquals(List.of(), LoaderCatalog.loaderBuilds(getter("{}"), "none", "1.21.4"));
    }
}