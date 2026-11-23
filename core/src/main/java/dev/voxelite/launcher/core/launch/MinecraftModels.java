package dev.voxelite.launcher.core.launch;

import java.util.List;
import java.util.Map;

import com.google.gson.JsonElement;
import com.google.gson.annotations.SerializedName;

/**
 * Modelos Gson del motor de lanzamiento (T3.1), espejos de `types.d.ts`:
 * `MinecraftVersionJSON`, `Library`, `LibraryRule`, `LibraryDownloads`,
 * `AssetIndex`, `LoggingConfig`, `MojangVersionManifest`, `DownloadFile`.
 */
public final class MinecraftModels {

    public record Os(String name, String version) {}

    public record Rule(String action, Os os, Map<String, Boolean> features) {}

    public record Artifact(String sha1, long size, String path, String url) {}

    public record Downloads(Artifact artifact, Map<String, Artifact> classifiers) {}

    public record Library(String name, List<Rule> rules, Map<String, String> natives,
        Downloads downloads, String loader) {}

    public record AssetIndex(String id, String url, String sha1, Long size, Long totalSize) {}

    public record JavaVersionInfo(String component, Integer majorVersion) {}

    public record ClientDownload(String sha1, long size, String url) {}

    public record LoggingFile(String id, String sha1, long size, String url) {}

    public record LoggingClient(String argument, LoggingFile file, String type) {}

    public record LoggingConfig(LoggingClient client) {}

    /** `arguments{game,jvm,default-user-jvm}`: entradas string o `{rules, value}`. */
    public record Arguments(List<JsonElement> game, List<JsonElement> jvm,
        @SerializedName("default-user-jvm") List<JsonElement> defaultUserJvm) {}

    public record VersionEntry(String id, String type, String url, String time, String releaseTime) {}

    public record VersionManifest(Latest latest, List<VersionEntry> versions) {
        public record Latest(String release, String snapshot) {}
    }

    /** Archivo a descargar/checkear (`DownloadFile` / `BundleItem` del original). */
    public record DownloadFile(String sha1, Long size, String path, String type, String url,
        String content, String folder, String name, Boolean executable) {

        public DownloadFile(String sha1, Long size, String path, String type, String url,
            String content, String folder, String name) {
            this(sha1, size, path, type, url, content, folder, name, null);
        }

        public DownloadFile withPath(String newPath, String newFolder) {
            return new DownloadFile(sha1, size, newPath, type, url, content, newFolder, name, executable);
        }
    }

    /** JSON de versión de Minecraft; `nativesList` la setea el Launch engine (T3.4). */
    public static final class VersionJson {
        public String id;
        public String type;
        public String assets;
        public AssetIndex assetIndex;
        public String mainClass;
        public String minecraftArguments;
        public JavaVersionInfo javaVersion;
        public Boolean nativesList;
        public LoggingConfig logging;
        public Arguments arguments;
        public List<Library> libraries;
        public Map<String, ClientDownload> downloads;
        /** Texto JSON crudo del manifiesto de versión (`JSON.stringify` del original para el CFILE). */
        public String raw;

        public void setNativesList(boolean natives) {
            nativesList = natives;
        }
    }

    private MinecraftModels() {
    }
}
