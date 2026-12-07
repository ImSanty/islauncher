package dev.voxelite.launcher.core.launch;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.JsonParser;

import dev.voxelite.launcher.core.launch.MinecraftModels.Artifact;
import dev.voxelite.launcher.core.launch.MinecraftModels.ClientDownload;
import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;
import dev.voxelite.launcher.core.launch.MinecraftModels.Library;
import dev.voxelite.launcher.core.launch.MinecraftModels.VersionJson;
import dev.voxelite.launcher.core.net.Http;

/**
 * `Minecraft-Libraries.js` (T3.4): `Getlibraries()` (artifact + natives con
 * `${arch}`, client jar, CFILE del json), `GetLogging()`, `GetAssetsOthers()`
 * y `natives()` (extracción a `versions/<id>/natives`).
 */
public final class Libraries {

    /** `Arch` de Node → Mojang: x32→'32', x64→'64', arm→'32', arm64→'64'. */
    public static String mojangArch() {
        String arch = System.getProperty("os.arch");
        switch (arch) {
            case "x64":
            case "amd64":
            case "x86_64":
            case "aarch64":
            case "arm64":
                return "64";
            case "x86":
            case "i386":
            case "i686":
            case "arm":
                return "32";
            default:
                return "";
        }
    }

    /** Item de `GetAssetsOthers(url)`: `{path, hash, size, url}`. */
    public record CustomAsset(String path, String hash, Long size, String url) {}

    private final LaunchOptions options;
    private final VersionResolver.Getter getter;
    private VersionJson json;

    public Libraries(LaunchOptions options) {
        this(options, Http::get);
    }

    public Libraries(LaunchOptions options, VersionResolver.Getter getter) {
        this.options = options;
        this.getter = getter;
    }

    /** `Getlibraries(json)`: lista `LibraryDownload` con paths relativos a la instancia. */
    public List<DownloadFile> getLibraries(VersionJson json) {
        this.json = json;
        List<DownloadFile> libraries = new ArrayList<>();
        String platformOs = Utils.mojangOs();
        String platformNode = nodePlatform();
        String arch = mojangArch();

        for (Library lib : json.libraries) {
            Artifact artifact;
            String type = "Libraries";
            if (lib.natives() != null) {
                Map<String, Artifact> classifiers =
                    lib.downloads() != null ? lib.downloads().classifiers() : null;
                String nativeKey = lib.natives().get(platformOs);
                if (nativeKey == null) {
                    nativeKey = lib.natives().get(platformNode);
                }
                type = "Native";
                if (nativeKey == null) {
                    continue; // no hay native para la plataforma actual
                }
                String archReplaced = nativeKey.replace("${arch}", arch);
                artifact = classifiers != null ? classifiers.get(archReplaced) : null;
            } else {
                if (lib.rules() != null && !lib.rules().isEmpty()
                    && lib.rules().get(0).os() != null && lib.rules().get(0).os().name() != null) {
                    if (!lib.rules().get(0).os().name().equals(platformOs)) {
                        continue;
                    }
                }
                artifact = lib.downloads() != null ? lib.downloads().artifact() : null;
            }
            if (artifact == null) {
                continue;
            }
            libraries.add(new DownloadFile(artifact.sha1(), artifact.size(),
                "libraries/" + artifact.path(), type, artifact.url(), null, null, null));
        }

        ClientDownload client = json.downloads.get("client");
        libraries.add(new DownloadFile(client.sha1(), client.size(),
            "versions/" + json.id + "/" + json.id + ".jar", "Libraries", client.url(), null, null, null));
        // L11: el original (Minecraft-Libraries.js:77-82) escribía el CFILE con
        // JSON.stringify(this.json) — re-serialización COMPACTA del json
        // parseado, no el texto crudo descargado. Se parsea el raw (JsonObject
        // preserva campos desconocidos y orden de claves) y se re-serializa
        // compacto sin escape HTML (paridad con JSON.stringify). Fallback al
        // modelo tipado si no hay raw.
        String cfileContent = json.raw != null
            ? Utils.COMPACT.toJson(JsonParser.parseString(json.raw))
            : Utils.COMPACT.toJson(json);
        libraries.add(new DownloadFile(null, null,
            "versions/" + json.id + "/" + json.id + ".json", "CFILE", null,
            cfileContent, null, null));
        return libraries;
    }

    /** `GetLogging()`: el xml de log4j en `assets/log_configs/<id>`. */
    public List<DownloadFile> getLogging() {
        List<DownloadFile> libraries = new ArrayList<>();
        if (json != null && json.logging != null && json.logging.client() != null) {
            var file = json.logging.client().file();
            libraries.add(new DownloadFile(file.sha1(), file.size(),
                "assets/log_configs/" + file.id(), "Log_configs", file.url(), null, null, null));
        }
        return libraries;
    }

    /** `GetAssetsOthers(url)`: items custom del config remoto (`hash`→sha1, type=primer segmento). */
    public List<DownloadFile> getAssetsOthers(String url) throws Exception {
        if (url == null) {
            return List.of();
        }
        String text = getter.get(url);
        CustomAsset[] data = new Gson().fromJson(text, CustomAsset[].class);
        List<DownloadFile> assets = new ArrayList<>();
        for (CustomAsset asset : data) {
            if (asset == null || asset.path() == null) {
                continue;
            }
            String fileType = asset.path().split("/")[0];
            String path = options.instance != null
                ? "instances/" + options.instance + "/" + asset.path()
                : asset.path();
            assets.add(new DownloadFile(asset.hash(), asset.size(), path, fileType, asset.url(),
                null, null, null));
        }
        return assets;
    }

    /** `natives(bundle)`: extrae los jars `Native` a `versions/<id>/natives` (sin `META-INF`). */
    public List<String> natives(List<DownloadFile> bundle) throws IOException {
        List<String> natives = bundle.stream()
            .filter(item -> "Native".equals(item.type()))
            .map(DownloadFile::path)
            .toList();
        if (natives.isEmpty()) {
            return List.of();
        }
        String nativesFolder = (options.path + "/versions/" + json.id + "/natives")
            .replace('\\', '/');
        Path dir = Path.of(nativesFolder);
        if (!Files.exists(dir)) {
            Files.createDirectories(dir);
        }
        for (String nativeJar : natives) {
            ZipUtil.extractArchive(nativeJar, nativesFolder);
        }
        return natives;
    }

    /** `os.platform()` del original. */
    private static String nodePlatform() {
        String os = System.getProperty("os.name").toLowerCase();
        if (os.startsWith("win")) {
            return "win32";
        }
        if (os.startsWith("mac") || os.contains("osx")) {
            return "darwin";
        }
        return "linux";
    }
}
