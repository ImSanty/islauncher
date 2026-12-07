package dev.voxelite.launcher.core.launch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import com.google.gson.JsonParser;

import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;
import dev.voxelite.launcher.core.launch.MinecraftModels.VersionJson;

/** T3.5/T3.12: asset index → `CFILE` + objects por hash, y `copyAssets` legacy. */
class AssetsTest {

    private static final String INDEX = """
        {"objects":{"minecraft/skins/steve.png":{"hash":"ab12cd","size":100},
         "lang/en_us.json":{"hash":"cd34ef","size":50}}}
        """;

    private static String fwd(Path p) {
        return p.toString().replace('\\', '/');
    }

    private static VersionJson versionJson() {
        return new Gson().fromJson(
            "{\"id\":\"1.20.5\",\"assets\":\"1.19\",\"type\":\"release\","
                + "\"assetIndex\":{\"id\":\"1.19\",\"url\":\"https://assets.example/index.json\","
                + "\"sha1\":\"b\",\"size\":10,\"totalSize\":150}}",
            VersionJson.class);
    }

    @Test
    void getAssetsConIndexYObjects() throws Exception {
        LaunchOptions options = new LaunchOptions();
        Assets assets = new Assets(options, url -> INDEX);

        List<DownloadFile> bundle = assets.getAssets(versionJson());
        assertEquals(3, bundle.size());

        DownloadFile index = bundle.get(0);
        assertEquals("CFILE", index.type());
        assertEquals("assets/indexes/1.19.json", index.path());
        // L11: el CFILE es la re-serialización COMPACTA del index parseado
        // (JSON.stringify(data) del original), no el texto crudo — mismo JSON
        // semántico (lo que parsea el launcher Electron), bytes compactos.
        assertEquals(JsonParser.parseString(INDEX), JsonParser.parseString(index.content()));
        assertFalse(index.content().contains("\n"));

        DownloadFile skin = bundle.get(1);
        assertEquals("Assets", skin.type());
        assertEquals("assets/objects/ab/ab12cd", skin.path());
        assertEquals("https://resources.download.minecraft.net/ab/ab12cd", skin.url());

        assertEquals("assets/objects/cd/cd34ef", bundle.get(2).path());
        assertEquals(50, bundle.get(2).size());
    }

    @Test
    void copyAssetsLegacy(@TempDir Path root) throws Exception {
        LaunchOptions options = new LaunchOptions();
        options.path = fwd(root);

        Files.createDirectories(root.resolve("assets/indexes"));
        Files.write(root.resolve("assets/indexes/1.19.json"), INDEX.getBytes());
        Files.createDirectories(root.resolve("assets/objects/ab"));
        Files.createDirectories(root.resolve("assets/objects/cd"));
        Files.write(root.resolve("assets/objects/ab/ab12cd"), "img".getBytes());
        Files.write(root.resolve("assets/objects/cd/cd34ef"), "lang".getBytes());

        new Assets(options).copyAssets(versionJson());

        assertEquals("img", Files.readString(root.resolve("resources/minecraft/skins/steve.png")));
        assertEquals("lang", Files.readString(root.resolve("resources/lang/en_us.json")));
    }

    @Test
    void copyAssetsSinIndexNoHaceNada(@TempDir Path root) throws Exception {
        LaunchOptions options = new LaunchOptions();
        options.path = fwd(root);
        new Assets(options).copyAssets(versionJson());
        assertFalse(Files.exists(root.resolve("resources")));
    }

    @Test
    void sinAssetIndexVacio() throws Exception {
        VersionJson json = new Gson().fromJson(
            "{\"id\":\"1.8\",\"type\":\"release\"}", VersionJson.class);
        assertTrue(new Assets(new LaunchOptions()).getAssets(json).isEmpty());
    }
}
