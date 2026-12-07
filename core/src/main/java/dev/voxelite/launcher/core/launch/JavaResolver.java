package dev.voxelite.launcher.core.launch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;

import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;
import dev.voxelite.launcher.core.launch.MinecraftModels.VersionJson;
import dev.voxelite.launcher.core.net.Http;

/**
 * `Minecraft-Java.js` (T3.6): `getJavaFiles()` — Mojang java-runtime (all.json
 * con mapping OS/arch, manifest con `bin/javaw.exe`) y fallback Celestia/Zulu
 * (`api.azul.com`) con extracción del zip en `runtime/`.
 */
public final class JavaResolver {

    /** Resultado de `getJavaFiles`/`getJavaOther`: files + path del ejecutable. */
    public record JavaFiles(List<DownloadFile> files, String path, boolean error, String message) {}

    private static final String RUNTIME_META_URL =
        "https://launchermeta.mojang.com/v1/products/java-runtime/2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json";

    private final LaunchOptions options;
    private final VersionResolver.Getter getter;
    private final Downloader downloader;

    public JavaResolver(LaunchOptions options) {
        this(options, Http::get, new Downloader());
    }

    public JavaResolver(LaunchOptions options, VersionResolver.Getter getter, Downloader downloader) {
        this.options = options;
        this.getter = getter;
        this.downloader = downloader;
    }

    /** Entrada de `all.json`: `javaVersionsJson[archOs][javaVersionName][0]`. */
    private record RuntimeEntry(RuntimeVersion version, RuntimeManifest manifest) {}

    private record RuntimeVersion(String name) {}

    private record RuntimeManifest(String url) {}

    private record ManifestFile(String type, boolean executable, RawDownload downloads) {}

    private record RawDownload(String url, String sha1, long size) {}

    private record ZuluPackage(String name, String download_url) {}

    /** `getJavaFiles(jsonversion)`. */
    public JavaFiles getJavaFiles(VersionJson jsonversion) throws Exception {
        if (options.java.version() != null) {
            return getJavaOther(jsonversion, options.java.version());
        }
        String osPlatform = nodePlatform();
        String arch = nodeArch();
        String javaVersionName = jsonversion.javaVersion != null && jsonversion.javaVersion.component() != null
            ? jsonversion.javaVersion.component()
            : "jre-legacy";

        Map<String, Map<String, String>> archMapping = Map.of(
            "win32", Map.of("x64", "windows-x64", "ia32", "windows-x86", "arm64", "windows-arm64"),
            "darwin", Map.of("x64", "mac-os", "arm64", options.intelEnabledMac ? "mac-os" : "mac-os-arm64"),
            "linux", Map.of("x64", "linux", "ia32", "linux-i386"));

        List<DownloadFile> files = new ArrayList<>();
        Map<String, String> osArchMapping = archMapping.get(osPlatform);
        if (osArchMapping == null) {
            return getJavaOther(jsonversion, null);
        }
        String archOs = osArchMapping.get(arch);
        if (archOs == null) {
            return getJavaOther(jsonversion, null);
        }

        String allJson = getter.get(RUNTIME_META_URL);
        Map<String, Map<String, List<RuntimeEntry>>> runtimeRoot = new Gson().fromJson(
            allJson, new TypeToken<Map<String, Map<String, List<RuntimeEntry>>>>() {}.getType());
        Map<String, List<RuntimeEntry>> byName = runtimeRoot != null ? runtimeRoot.get(archOs) : null;
        List<RuntimeEntry> entries = byName != null ? byName.get(javaVersionName) : null;
        String versionName = entries != null && !entries.isEmpty() && entries.get(0).version() != null
            ? entries.get(0).version().name()
            : null;
        if (versionName == null) {
            return getJavaOther(jsonversion, null);
        }
        String manifestUrl = entries.get(0).manifest() != null ? entries.get(0).manifest().url() : null;
        if (manifestUrl == null) {
            return getJavaOther(jsonversion, null);
        }
        JsonObject manifest = JsonParser.parseString(getter.get(manifestUrl)).getAsJsonObject();
        JsonObject manifestFiles = manifest.getAsJsonObject("files");

        String javaExeKey = nodePlatform().equals("win32") ? "bin/javaw.exe" : "bin/java";
        String javaEntryKey = null;
        for (String relPath : manifestFiles.keySet()) {
            if (relPath.endsWith(javaExeKey)) {
                javaEntryKey = relPath;
                break;
            }
        }
        if (javaEntryKey == null) {
            return getJavaOther(jsonversion, null);
        }
        String toDelete = javaEntryKey.replace(javaExeKey, "");
        for (Map.Entry<String, com.google.gson.JsonElement> e : manifestFiles.entrySet()) {
            String relPath = e.getKey();
            JsonObject info = e.getValue().getAsJsonObject();
            if ("directory".equals(info.has("type") ? info.get("type").getAsString() : null)) {
                continue;
            }
            if (!info.has("downloads")) {
                continue;
            }
            JsonObject raw = info.getAsJsonObject("downloads").getAsJsonObject("raw");
            files.add(new DownloadFile(raw.get("sha1").getAsString(), raw.get("size").getAsLong(),
                "runtime/" + javaVersionName + "/" + relPath.replace(toDelete, ""),
                "Java", raw.get("url").getAsString(), null, null, null,
                info.has("executable") ? info.get("executable").getAsBoolean() : false));
        }
        String exeName = nodePlatform().equals("win32") ? "javaw.exe" : "java";
        return new JavaFiles(files,
            Path.of(options.path, "runtime/" + javaVersionName, "bin", exeName).toString()
                .replace('\\', '/'),
            false, null);
    }

    /** `getJavaOther(jsonversion, versionDownload)`: fallback Celestia/Zulu. */
    public JavaFiles getJavaOther(VersionJson jsonversion, String versionDownload) throws Exception {
        String[] pa = getPlatformArch();
        String platform = pa[0];
        String arch = pa[1];
        String majorVersion = versionDownload != null
            ? versionDownload
            : (jsonversion.javaVersion != null && jsonversion.javaVersion.majorVersion() != null
                ? String.valueOf(jsonversion.javaVersion.majorVersion())
                : "8");
        String pathFolder = Path.of(options.path, "runtime/jre-" + majorVersion).toString()
            .replace('\\', '/');

        String query = "java_version=" + majorVersion + "&os=" + platform + "&arch=" + arch
            + "&archive_type=zip&java_package_type=" + options.java.type();
        String javaVersionURL = "https://api.azul.com/metadata/v1/zulu/packages/?" + query;
        String text = getter.get(javaVersionURL);
        List<ZuluPackage> javaVersions = new Gson().fromJson(text,
            new TypeToken<List<ZuluPackage>>() {}.getType());
        if (javaVersions == null || javaVersions.isEmpty()) {
            return new JavaFiles(List.of(), "", true,
                "No Java versions found for the specified parameters.");
        }
        ZuluPackage pkg = javaVersions.get(0);
        String rootName = pkg.name().replace(".zip", "");
        String javaExePath = pathFolder + "/" + rootName + "/bin/java";
        if (platform.equals("macos")) {
            try {
                String pathBin = Files.readString(Path.of(pathFolder + "/" + rootName + "/bin"));
                javaExePath = pathFolder + "/" + rootName + "/" + pathBin + "/java";
            } catch (Exception e) {
                // noop, como el catch original
            }
        }
        Path exe = Path.of(javaExePath);
        if (!Files.exists(exe)) {
            String zipPath = pathFolder + "/" + pkg.name();
            if (!Files.exists(Path.of(zipPath))) {
                Files.createDirectories(Path.of(pathFolder));
                downloader.downloadFile(pkg.download_url(), pathFolder, pkg.name(), options.timeout); // L4
            }
            ZipUtil.extractArchive(zipPath, pathFolder);
            if (platform.equals("macos")) {
                try {
                    String pathBin = Files.readString(Path.of(pathFolder + "/" + rootName + "/bin"));
                    javaExePath = pathFolder + "/" + rootName + "/" + pathBin + "/java";
                } catch (Exception e) {
                    // noop
                }
            }
        }
        return new JavaFiles(List.of(), javaExePath, false, null);
    }

    /** `getPlatformArch()`: Node platform/arch → formato Celestia. */
    private String[] getPlatformArch() {
        String platformMap = switch (nodePlatform()) {
            case "win32" -> "windows";
            case "darwin" -> "macos";
            default -> "linux";
        };
        String archMap = switch (nodeArch()) {
            case "x64" -> "x64";
            case "ia32" -> "x32";
            case "arm64" -> "aarch64";
            case "arm" -> "arm";
            default -> nodeArch();
        };
        String mappedArch = archMap;
        String platform = platformMap;
        String nodePlatform = nodePlatform();
        String nodeArch = nodeArch();
        if (nodePlatform.equals("darwin") && nodeArch.equals("arm64") && options.intelEnabledMac) {
            mappedArch = "x64";
        }
        return new String[] { platform, mappedArch };
    }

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

    private static String nodeArch() {
        String arch = System.getProperty("os.arch");
        switch (arch) {
            case "x64":
            case "amd64":
            case "x86_64":
                return "x64";
            case "x86":
            case "i386":
            case "i686":
                return "ia32";
            case "aarch64":
            case "arm64":
                return "arm64";
            case "arm":
                return "arm";
            default:
                return arch;
        }
    }
}
