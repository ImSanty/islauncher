package dev.voxelite.launcher.core.launch;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import dev.voxelite.launcher.core.launch.MinecraftModels.Library;
import dev.voxelite.launcher.core.launch.MinecraftModels.Rule;

/**
 * Helpers de `minecraft-core/utils/Index.js` (T3.1/T3.4): `getPathLibraries`,
 * `getFileHash`, `isold`, `loader` (endpoints de loaders), `mirrors` y
 * `skipLibrary` (reglas OS/arch con `MOJANG_OS_MAP`).
 */
public final class Utils {

    /** `mirrors` del original, en orden de intento. */
    public static final List<String> MIRRORS = List.of(
        "https://maven.minecraftforge.net",
        "https://maven.neoforged.net/releases",
        "https://maven.creeperhost.net",
        "https://libraries.minecraft.net",
        "https://repo1.maven.org/maven2");

    /** `MOJANG_OS_MAP` de Node platform → Mojang naming. */
    public static final Map<String, String> MOJANG_OS_MAP = Map.of(
        "win32", "windows", "darwin", "osx", "linux", "linux");

    /**
     * L2 (plan de reparación): el mensaje de error NUNCA es null — fallback
     * final cuando la excepción no trae mensaje (p.ej. `new RuntimeException()`).
     */
    public static final String UNKNOWN_ERROR = "Error desconocido";

    /**
     * L11: serialización compacta SIN escape HTML — paridad con
     * `JSON.stringify(x)` del original para los CFILE (version json y asset
     * index) que también lee el launcher Electron. Gson por default escapa
     * `<>&'` como `<` etc. (semánticamente idéntico para cualquier parser
     * JSON, pero no byte-idéntico); `disableHtmlEscaping()` alinea los bytes.
     */
    static final Gson COMPACT = new GsonBuilder().disableHtmlEscaping().create();

    /** Mensaje de la excepción garantizado no-null/no-blank; si no, {@link #UNKNOWN_ERROR}. */
    public static String errMsg(Throwable t) {
        String m = t != null ? t.getMessage() : null;
        return m != null && !m.isBlank() ? m : UNKNOWN_ERROR;
    }

    public record LibPath(String path, String name, String version) {}

    /**
     * Coordinate Maven `group:artifact:version[:classifier]` →
     * `{path, name, version}` literal de `getPathLibraries`.
     */
    public static LibPath getPathLibraries(String main, String nativeString, String forceExt) {
        String[] libSplit = main.split(":");
        String fileName = libSplit.length > 3 ? libSplit[2] + "-" + libSplit[3] : libSplit[2];
        String finalFileName = fileName.contains("@")
            ? fileName.replace("@", ".")
            : fileName + (nativeString != null ? nativeString : "") + (forceExt != null ? forceExt : ".jar");
        String pathLib = libSplit[0].replace(".", "/") + "/" + libSplit[1] + "/" + libSplit[2].split("@")[0];
        return new LibPath(pathLib, libSplit[1] + "-" + finalFileName, libSplit[2]);
    }

    /** `getFileHash`: ≤512KB → read all; si no, stream (default sha1). */
    public static String getFileHash(Path file, String algorithm) throws Exception {
        MessageDigest digest = MessageDigest.getInstance(algorithm);
        if (Files.size(file) <= 512 * 1024) {
            digest.update(Files.readAllBytes(file));
        } else {
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    digest.update(buf, 0, n);
                }
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    public static String getFileHash(Path file) throws Exception {
        return getFileHash(file, "sha1");
    }

    /** `isold(json)`: assets `legacy` o `pre-1.6`. */
    public static boolean isold(String assets) {
        return "legacy".equals(assets) || "pre-1.6".equals(assets);
    }

    /** Endpoints de `loader(type)` del original; templates `${version}`/`${build}`. */
    public static Map<String, String> loader(String type) {
        switch (type) {
            case "forge":
                return Map.of(
                    "metaData", "https://files.minecraftforge.net/net/minecraftforge/forge/maven-metadata.json",
                    "meta", "https://files.minecraftforge.net/net/minecraftforge/forge/${build}/meta.json",
                    "promotions", "https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json",
                    "install", "https://maven.minecraftforge.net/net/minecraftforge/forge/${version}/forge-${version}-installer",
                    "universal", "https://maven.minecraftforge.net/net/minecraftforge/forge/${version}/forge-${version}-universal",
                    "client", "https://maven.minecraftforge.net/net/minecraftforge/forge/${version}/forge-${version}-client");
            case "neoforge":
                return Map.of(
                    "legacyMetaData", "https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/forge",
                    "metaData", "https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/neoforge",
                    "legacyInstall", "https://maven.neoforged.net/releases/net/neoforged/forge/${version}/forge-${version}-installer.jar",
                    "install", "https://maven.neoforged.net/releases/net/neoforged/neoforge/${version}/neoforge-${version}-installer.jar");
            case "fabric":
                return Map.of(
                    "metaData", "https://meta.fabricmc.net/v2/versions",
                    "json", "https://meta.fabricmc.net/v2/versions/loader/${version}/${build}/profile/json");
            case "legacyfabric":
                return Map.of(
                    "metaData", "https://meta.legacyfabric.net/v2/versions",
                    "json", "https://meta.legacyfabric.net/v2/versions/loader/${version}/${build}/profile/json");
            case "quilt":
                return Map.of(
                    "metaData", "https://meta.quiltmc.org/v3/versions",
                    "json", "https://meta.quiltmc.org/v3/versions/loader/${version}/${build}/profile/json");
            default:
                return null;
        }
    }

    /** OS actual en naming Mojang (`windows`/`osx`/`linux`). */
    public static String mojangOs() {
        String os = System.getProperty("os.name").toLowerCase();
        if (os.startsWith("win")) {
            return "windows";
        }
        if (os.startsWith("mac") || os.contains("osx")) {
            return "osx";
        }
        return "linux";
    }

    /** `skipLibrary` con la plataforma actual. */
    public static boolean skipLibrary(Library lib) {
        return skipLibrary(lib, mojangOs());
    }

    /** `skipLibrary` del original: `features` se saltea; allow/disallow por OS. */
    public static boolean skipLibrary(Library lib, String platform) {
        if (lib.rules() == null) {
            return false;
        }
        boolean shouldSkip = true;
        for (Rule rule : lib.rules()) {
            if (rule.features() != null) {
                continue;
            }
            boolean osMatch = rule.os() == null || platform.equals(rule.os().name());
            if ("allow".equals(rule.action()) && osMatch) {
                shouldSkip = false;
            } else if ("disallow".equals(rule.action()) && osMatch) {
                shouldSkip = true;
            }
        }
        return shouldSkip;
    }

    private Utils() {
    }
}
