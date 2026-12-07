package dev.voxelite.launcher.core.launch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import dev.voxelite.launcher.core.launch.MinecraftModels.AssetIndex;
import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;
import dev.voxelite.launcher.core.launch.MinecraftModels.VersionJson;
import dev.voxelite.launcher.core.net.Http;

/**
 * `Minecraft-Assets.js` (T3.5): `getAssets()` — asset index como `CFILE` +
 * objects por hash (`assets/objects/<hash[0..2]>/<hash>`), y `copyAssets()`
 * para los assets legacy (`resources/`).
 */
public final class Assets {

    public record AssetObject(String hash, long size) {}

    public record AssetIndexJson(Map<String, AssetObject> objects) {}

    private final LaunchOptions options;
    private final VersionResolver.Getter getter;
    private AssetIndex assetIndex;

    public Assets(LaunchOptions options) {
        this(options, Http::get);
    }

    public Assets(LaunchOptions options, VersionResolver.Getter getter) {
        this.options = options;
        this.getter = getter;
    }

    public List<DownloadFile> getAssets(VersionJson versionJson) throws Exception {
        assetIndex = versionJson.assetIndex;
        if (assetIndex == null) {
            return List.of();
        }
        String dataText;
        try {
            dataText = getter.get(assetIndex.url());
        } catch (Exception e) {
            throw new RuntimeException("Failed to fetch asset index: " + e.getMessage());
        }
        // L11: el original (Minecraft-Assets.js:38-44) escribía el CFILE con
        // JSON.stringify(data) del index parseado, no el texto crudo. Se parsea
        // UNA vez y se reutiliza: el elemento (campos desconocidos + orden
        // preservados) para el CFILE compacto sin escape HTML, y el modelo
        // tipado desde el mismo elemento (mismas excepciones que antes si el
        // texto no es un object JSON).
        JsonElement indexElement = JsonParser.parseString(dataText);
        AssetIndexJson data = new Gson().fromJson(indexElement, AssetIndexJson.class);

        List<DownloadFile> assetsArray = new ArrayList<>();
        assetsArray.add(new DownloadFile(null, null,
            "assets/indexes/" + assetIndex.id() + ".json", "CFILE", null,
            Utils.COMPACT.toJson(indexElement), null, null));

        if (data != null && data.objects() != null) {
            for (AssetObject obj : data.objects().values()) {
                String sub = obj.hash().substring(0, 2);
                assetsArray.add(new DownloadFile(obj.hash(), obj.size(),
                    "assets/objects/" + sub + "/" + obj.hash(), "Assets",
                    "https://resources.download.minecraft.net/" + sub + "/" + obj.hash(),
                    null, null, null));
            }
        }
        return assetsArray;
    }

    /** `copyAssets`: copies legacy index objects de `assets/objects` a `resources/`. */
    public void copyAssets(VersionJson versionJson) throws Exception {
        String legacyDirectory = options.path + "/resources";
        if (options.instance != null) {
            legacyDirectory = options.path + "/instances/" + options.instance + "/resources";
        }
        String pathAssets = options.path + "/assets/indexes/" + versionJson.assets + ".json";
        Path indexFile = Path.of(pathAssets);
        if (!Files.exists(indexFile)) {
            return;
        }
        AssetIndexJson assetsData = new Gson().fromJson(Files.readString(indexFile), AssetIndexJson.class);
        if (assetsData == null || assetsData.objects() == null) {
            return;
        }
        for (Map.Entry<String, AssetObject> entry : assetsData.objects().entrySet()) {
            String filePath = entry.getKey();
            String fullHash = entry.getValue().hash();
            String subHash = fullHash.substring(0, 2);
            String subAssetDir = options.path + "/assets/objects/" + subHash;

            List<String> pathSegments = new ArrayList<>(Arrays.asList(filePath.split("/")));
            pathSegments.remove(pathSegments.size() - 1);
            String targetDir = legacyDirectory + "/" + String.join("/", pathSegments);
            if (!Files.exists(Path.of(targetDir))) {
                Files.createDirectories(Path.of(targetDir));
            }
            Path targetFile = Path.of(legacyDirectory + "/" + filePath);
            if (!Files.exists(targetFile)) {
                Files.copy(Path.of(subAssetDir + "/" + fullHash), targetFile);
            }
        }
    }
}
