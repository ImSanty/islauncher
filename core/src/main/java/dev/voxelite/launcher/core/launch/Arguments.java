package dev.voxelite.launcher.core.launch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import dev.voxelite.launcher.core.auth.AuthUser;
import dev.voxelite.launcher.core.launch.MinecraftModels.VersionJson;

/**
 * `Minecraft/Minecraft-Arguments.js` (T3.10): `GetArguments` → `{game, jvm,
 * classpath, mainClass}`. Game: placeholders (`${auth_*}`, `${user_type}`,
 * `${version_name}`, `${assets_root}`, `${game_directory}`, `${clientid}`…),
 * objetos `{rules,value}` eliminados, `--width/--height`. JVM: core list
 * (`-Xms/-Xmx`, G1, `fml.ignore`, `jna.tmpdir`/`lwjgl`/`netty`), osSpecific,
 * `bypassOffline`, `java.library.path` (nativesList), dock (darwin), log4j,
 * `default-user-jvm` y `user jvmArgs`. Classpath: dedupe semver
 * (`1.14.4 - 1.18.2` + windows), natives/rules, jar final, `-cp` unido.
 */
public final class Arguments {

    public record Result(List<String> game, List<String> jvm, List<String> classpath, String mainClass) {}

    private final LaunchOptions options;
    private final AuthUser authenticator;

    public Arguments(LaunchOptions options) {
        this.options = options;
        this.authenticator = options.authenticator;
    }

    public Result getArguments(VersionJson versionJson, JsonObject loaderJson) {
        List<String> game = getGameArguments(versionJson, loaderJson);
        List<String> jvm = getJvmArguments(versionJson);
        ClassPathData cp = getClassPath(versionJson, loaderJson);
        return new Result(game, jvm, cp.classpath, cp.mainClass);
    }

    /** `GetGameArguments`: placeholders + dedupe + screen + GAME_ARGS. */
    private List<String> getGameArguments(VersionJson versionJson, JsonObject loaderJson) {
        List<String> gameArgs = new ArrayList<>();
        if (versionJson.minecraftArguments != null) {
            gameArgs.addAll(Arrays.asList(versionJson.minecraftArguments.split(" ")));
        } else if (versionJson.arguments != null && versionJson.arguments.game() != null) {
            for (JsonElement el : versionJson.arguments.game()) {
                gameArgs.add(el.isJsonPrimitive() ? el.getAsString() : null);
            }
        }
        if (loaderJson != null) {
            String loaderArguments = loaderJson.has("minecraftArguments")
                ? loaderJson.get("minecraftArguments").getAsString()
                : null;
            if (loaderArguments != null) {
                gameArgs.addAll(Arrays.asList(loaderArguments.split(" ")));
            }
            gameArgs = new ArrayList<>(new LinkedHashSet<>(gameArgs));
        }

        String userType = "msa";
        if (versionJson.id != null && versionJson.id.startsWith("1.16")) {
            userType = "Xbox";
        } else if (authenticator.meta() != null && authenticator.meta().type() != null) {
            userType = "Xbox".equals(authenticator.meta().type())
                ? "msa"
                : authenticator.meta().type();
        }

        String xuid = null;
        if (authenticator.xboxAccount() != null && authenticator.xboxAccount().has("xuid")) {
            xuid = authenticator.xboxAccount().get("xuid").getAsString();
        }

        Map<String, String> placeholders = new LinkedHashMap<>();
        placeholders.put("${auth_access_token}", authenticator.accessToken());
        placeholders.put("${auth_session}", authenticator.accessToken());
        placeholders.put("${auth_player_name}", authenticator.name());
        placeholders.put("${auth_uuid}", authenticator.uuid());
        placeholders.put("${auth_xuid}", xuid != null ? xuid : authenticator.accessToken());
        placeholders.put("${user_properties}", authenticator.userProperties());
        placeholders.put("${user_type}", userType);
        placeholders.put("${version_name}", loaderJson != null
            ? (loaderJson.has("id") ? loaderJson.get("id").getAsString() : versionJson.id)
            : versionJson.id);
        placeholders.put("${assets_index_name}",
            versionJson.assetIndex != null ? versionJson.assetIndex.id() : null);
        String gameDirectory = options.instance != null
            ? options.path + "/instances/" + options.instance
            : options.path;
        placeholders.put("${game_directory}", gameDirectory);
        String assetsRoot = Utils.isold(versionJson.assets)
            ? options.path + "/resources"
            : options.path + "/assets";
        placeholders.put("${assets_root}", assetsRoot);
        placeholders.put("${game_assets}", assetsRoot);
        placeholders.put("${version_type}", versionJson.type);
        placeholders.put("${clientid}", authenticator.clientToken() != null
            ? authenticator.clientToken()
            : authenticator.accessToken());

        for (int i = 0; i < gameArgs.size(); i++) {
            String arg = gameArgs.get(i);
            if (arg == null) {
                gameArgs.remove(i);
                i--;
                continue;
            }
            String value = placeholders.get(arg);
            // L10: el original (Minecraft-Arguments.js:88-99) sustituye solo si
            // el valor es TRUTHY (`if (placeholderMap[arg])`) — un valor vacío
            // dejaba el placeholder literal (`${user_properties}` etc.).
            // `!= null && !isEmpty()` es la paridad exacta en Java.
            if (value != null && !value.isEmpty()) {
                gameArgs.set(i, value);
            }
        }

        if (options.screen != null && options.screen.width() != null && options.screen.height() != null) {
            gameArgs.add("--width");
            gameArgs.add(String.valueOf(options.screen.width()));
            gameArgs.add("--height");
            gameArgs.add(String.valueOf(options.screen.height()));
        }
        gameArgs.addAll(options.gameArgs);
        gameArgs.removeIf(java.util.Objects::isNull);
        return gameArgs;
    }

    /** `GetJVMArguments`: core list + osSpecific + bypassOffline + natives + dock + log4j + default-user-jvm. */
    private List<String> getJvmArguments(VersionJson versionJson) {
        List<String> jvmArgs = new ArrayList<>();
        jvmArgs.add("-Xms" + options.memory.min());
        jvmArgs.add("-Xmx" + options.memory.max());
        jvmArgs.add("-XX:+UnlockExperimentalVMOptions");
        jvmArgs.add("-XX:G1NewSizePercent=20");
        jvmArgs.add("-XX:G1ReservePercent=20");
        jvmArgs.add("-XX:MaxGCPauseMillis=50");
        jvmArgs.add("-XX:G1HeapRegionSize=32M");
        jvmArgs.add("-Dfml.ignoreInvalidMinecraftCertificates=true");

        String nativesDir = options.path + "/versions/" + versionJson.id + "/natives";
        jvmArgs.add("-Djna.tmpdir=" + nativesDir);
        jvmArgs.add("-Dorg.lwjgl.system.SharedLibraryExtractPath=" + nativesDir);
        jvmArgs.add("-Dio.netty.native.workdir=" + nativesDir);

        if (versionJson.minecraftArguments == null) {
            String platform = ForgeFamily.nodePlatform();
            if ("win32".equals(platform)) {
                jvmArgs.add("-XX:HeapDumpPath=MojangTricksIntelDriversForPerformance_javaw.exe_minecraft.exe.heapdump");
            } else if ("darwin".equals(platform)) {
                jvmArgs.add("-XstartOnFirstThread");
            } else {
                jvmArgs.add("-Xss1M");
            }
        }

        if (options.bypassOffline) {
            jvmArgs.add("-Dminecraft.api.auth.host=https://nope.invalid/");
            jvmArgs.add("-Dminecraft.api.account.host=https://nope.invalid/");
            jvmArgs.add("-Dminecraft.api.session.host=https://nope.invalid/");
            jvmArgs.add("-Dminecraft.api.services.host=https://nope.invalid/");
        }

        if (Boolean.TRUE.equals(versionJson.nativesList)) {
            jvmArgs.add("-Djava.library.path=" + nativesDir);
        }

        if ("darwin".equals(ForgeFamily.nodePlatform())) {
            try {
                Path assetsPath = Path.of(options.path, "assets/indexes/" + versionJson.assets + ".json");
                JsonObject assetsJson = JsonParser.parseString(Files.readString(assetsPath)).getAsJsonObject();
                JsonObject objects = assetsJson.getAsJsonObject("objects");
                if (objects != null && objects.has("icons/minecraft.icns")) {
                    String iconHash = objects.getAsJsonObject("icons/minecraft.icns").get("hash").getAsString();
                    jvmArgs.add("-Xdock:name=Minecraft");
                    jvmArgs.add("-Xdock:icon=" + options.path + "/assets/objects/"
                        + iconHash.substring(0, 2) + "/" + iconHash);
                }
            } catch (Exception e) {
                // L12: divergencia benigna INTENCIONAL (plan): el original
                // aborta el launch si falta/corrompe el index de assets; el
                // port lo traga y sigue — -Xdock:name/-Xdock:icon son
                // cosméticos (dock de macOS) y abortar por eso empeoraría el
                // port en vez de alinearlo.
            }
        }

        if (versionJson.logging != null && versionJson.logging.client() != null
            && !options.ignoreLog4j) {
            String logConfigPath = options.path + "/assets/log_configs/"
                + versionJson.logging.client().file().id();
            jvmArgs.add(versionJson.logging.client().argument().replace("${path}", logConfigPath));
        }

        jvmArgs.addAll(processDefaultUserJvm(versionJson, jvmArgs));
        jvmArgs.addAll(options.jvmArgs);
        return jvmArgs;
    }

    /** `processDefaultUserJVMArgs`: entradas `{rules, value}` que no duplican key. */
    private List<String> processDefaultUserJvm(VersionJson versionJson, List<String> existingArgs) {
        List<JsonElement> defaultUserJvm = versionJson.arguments != null
            ? versionJson.arguments.defaultUserJvm()
            : null;
        if (defaultUserJvm == null) {
            return List.of();
        }
        Set<String> keys = new HashSet<>();
        for (String a : existingArgs) {
            keys.add(getArgKey(a));
        }
        for (String a : options.jvmArgs) {
            keys.add(getArgKey(a));
        }
        List<String> out = new ArrayList<>();
        for (JsonElement entry : defaultUserJvm) {
            JsonObject e = entry.getAsJsonObject();
            JsonArray rules = e.has("rules") ? e.getAsJsonArray("rules") : null;
            if (rules != null && !evaluateRules(rules)) {
                continue;
            }
            List<String> values = new ArrayList<>();
            JsonElement value = e.get("value");
            if (value.isJsonPrimitive()) {
                values.add(value.getAsString());
            } else if (value.isJsonArray()) {
                for (JsonElement v : value.getAsJsonArray()) {
                    if (v.isJsonPrimitive()) {
                        values.add(v.getAsString());
                    }
                }
            }
            for (String v : values) {
                String key = getArgKey(v);
                if (!keys.contains(key)) {
                    out.add(v);
                    keys.add(key);
                }
            }
        }
        return out;
    }

    /** `getArgKey`: `k=v`→`k`, `-XX:[+-]`→todo, `name[units]`→nombre. */
    private static String getArgKey(String arg) {
        if (arg.contains("=")) {
            return arg.split("=")[0];
        }
        if (arg.startsWith("-XX:+") || arg.startsWith("-XX:-")) {
            return arg;
        }
        Matcher m = Pattern.compile("^(.+?)(\\d+[GMKgmkBb]?)?$").matcher(arg);
        if (m.matches()) {
            return m.group(1);
        }
        return arg;
    }

    /** `EvaluateRules`: action allow/disallow por OS; `versionRange` ≈ plataforma. */
    private boolean evaluateRules(JsonArray rules) {
        if (rules == null || rules.size() == 0) {
            return true;
        }
        String osName = Utils.MOJANG_OS_MAP.get(ForgeFamily.nodePlatform());
        for (JsonElement el : rules) {
            JsonObject rule = el.getAsJsonObject();
            String action = rule.has("action") ? rule.get("action").getAsString() : "allow";
            boolean matches = true;
            if (rule.has("os")) {
                JsonObject os = rule.getAsJsonObject("os");
                if (os.has("name") && !osName.equals(os.get("name").getAsString())) {
                    matches = false;
                }
                if (matches && os.has("versionRange")) {
                    JsonObject vr = os.getAsJsonObject("versionRange");
                    if (vr.has("min")) {
                        matches = "win32".equals(ForgeFamily.nodePlatform());
                    }
                    if (vr.has("max")) {
                        matches = "win32".equals(ForgeFamily.nodePlatform());
                    }
                }
            }
            if (("allow".equals(action) && !matches) || ("disallow".equals(action) && matches)) {
                return false;
            }
        }
        return true;
    }

    private record ClassPathData(List<String> classpath, String mainClass) {}

    private record MapEntry(JsonObject lib, Semver.Version version) {}

    /** `GetClassPath`: merge loader+version libs, dedupe semver, jar final, `-cp`. */
    private ClassPathData getClassPath(VersionJson versionJson, JsonObject loaderJson) {
        List<JsonObject> combined = new ArrayList<>();
        if (loaderJson != null && loaderJson.has("libraries")) {
            for (JsonElement el : loaderJson.getAsJsonArray("libraries")) {
                combined.add(el.getAsJsonObject());
            }
        }
        if (versionJson.libraries != null) {
            JsonArray arr = new Gson().toJsonTree(versionJson.libraries).getAsJsonArray();
            for (JsonElement el : arr) {
                combined.add(el.getAsJsonObject());
            }
        }

        Map<String, MapEntry> map = new LinkedHashMap<>();
        String platform = ForgeFamily.nodePlatform();
        Semver.Version userVersion = Semver.coerce(options.version);
        boolean isSupportedVersion = userVersion != null
            && Semver.satisfiesRange(userVersion, "1.14.4", "1.18.2");
        boolean isWindows = "win32".equals(platform);

        for (JsonObject dep : combined) {
            String name = dep.get("name").getAsString();
            Utils.LibPath parts = Utils.getPathLibraries(name, null, null);
            Semver.Version version = Semver.coerce(parts.version());
            if (version == null) {
                continue;
            }
            String[] pathParts = parts.path().split("/");
            String basePath = String.join("/", Arrays.copyOf(pathParts, pathParts.length - 1));
            String key = basePath + "/" + parts.name().replace("-" + parts.version(), "");
            MapEntry current = map.get(key);
            if (current == null
                || (Semver.gt(version, current.version()) && isSupportedVersion && isWindows)) {
                map.put(key, new MapEntry(dep, version));
            }
        }

        String mojangOs = Utils.mojangOs();
        List<String> librariesList = new ArrayList<>();
        for (MapEntry entry : map.values()) {
            JsonObject lib = entry.lib();
            String name = lib.get("name").getAsString();
            if (lib.has("loader") && name.startsWith("org.apache.logging.log4j:log4j-slf4j2-impl")) {
                continue;
            }
            if (lib.has("natives")) {
                JsonObject natives = lib.getAsJsonObject("natives");
                String nativeName = natives.has(mojangOs)
                    ? natives.get(mojangOs).getAsString()
                    : (natives.has(platform) ? natives.get(platform).getAsString() : null);
                if (nativeName == null) {
                    continue;
                }
            } else if (lib.has("rules")) {
                JsonArray rules = lib.getAsJsonArray("rules");
                if (rules.size() > 0 && rules.get(0).getAsJsonObject().has("os")) {
                    String ruleOs = rules.get(0).getAsJsonObject()
                        .getAsJsonObject("os").get("name").getAsString();
                    if (!ruleOs.equals(mojangOs)) {
                        continue;
                    }
                }
            }
            Utils.LibPath libPath = Utils.getPathLibraries(name, null, null);
            if (lib.has("loader")) {
                librariesList.add(lib.get("loader").getAsString() + "/libraries/"
                    + libPath.path() + "/" + libPath.name());
            } else {
                librariesList.add(options.path + "/libraries/" + libPath.path() + "/" + libPath.name());
            }
        }

        if (loaderJson != null && loaderJson.has("isOldForge")
            && loaderJson.get("isOldForge").getAsBoolean() && loaderJson.has("jarPath")) {
            librariesList.add(loaderJson.get("jarPath").getAsString());
        } else if (options.mcp != null) {
            librariesList.add(options.mcp);
        } else {
            librariesList.add(options.path + "/versions/" + versionJson.id + "/" + versionJson.id + ".jar");
        }

        // L9: el original (Minecraft-Arguments.js:345-352) checaba el basename
        // (`fileName`) contra un array de rutas COMPLETAS (`uniquePaths`) →
        // el `includes` nunca matchea → el dedupe era un no-op. Se conserva la
        // intención ("filter out duplicates") con la comparación corregida a
        // rutas COMPLETAS: solo se descartan paths idénticos (misma lib dos
        // veces) y los de basename vacío; dos libs con mismo basename de
        // distintos grupos (rutas distintas) sobreviven ambas en el classpath.
        List<String> unique = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String libPath : librariesList) {
            String fileName = libPath.substring(libPath.lastIndexOf('/') + 1);
            if (!fileName.isEmpty() && seen.add(libPath)) {
                unique.add(libPath);
            }
        }

        String cpSeparator = "win32".equals(platform) ? ";" : ":";
        String cpArgument = unique.isEmpty() ? "" : String.join(cpSeparator, unique);
        // L13: divergencia benigna INTENCIONAL (plan): el original
        // (Minecraft-Arguments.js:358) hacía `loaderJson ? loaderJson.mainClass :
        // versionJson.mainClass` — un loaderJson sin mainClass daba `undefined`
        // y el launch fallaba sin causa; el port hace fallback al mainClass de
        // la versión vanilla (más robusto en el edge raro).
        String mainClass = loaderJson != null && loaderJson.has("mainClass")
            ? loaderJson.get("mainClass").getAsString()
            : versionJson.mainClass;
        return new ClassPathData(List.of("-cp", cpArgument), mainClass);
    }
}
