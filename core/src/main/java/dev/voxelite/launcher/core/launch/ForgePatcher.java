package dev.voxelite.launcher.core.launch;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * `Minecraft-Loader/patcher.js` (T3.8): `check` (existencias de `data[finalArg]
 * .client` en `libraries`), `setArgument` (`{SIDE}/{ROOT}/{MINECRAFT_JAR}/
 * {MINECRAFT_VERSION}/{INSTALLER}/{LIBRARY_DIR}` + `{BINPATCH}` →
 * `-clientdata.lzma`), `computePath` (`[coord]` → `libraries/<path>/<name>`) y
 * `patcher` (spawn de java por processor, stdout/stderr → `patch`). Las comillas
 * del shell del original se quitan para `ProcessBuilder`; se devuelve el último
 * error (`Le patcher Forge s'est terminé avec le code <code>` /
 * `Impossible de déterminer la classe principale dans le JAR: <path>`).
 */
final class ForgePatcher {

    private final LoaderContext ctx;
    private LoaderListener listener = new LoaderListener() {
    };

    ForgePatcher(LoaderContext ctx) {
        this.ctx = ctx;
    }

    void setListener(LoaderListener l) {
        listener = l;
    }

    /** `check(profile)`: todos los `data[finalArg].client` existen en `libraries`. */
    boolean check(JsonObject install) {
        JsonArray processors = install.getAsJsonArray("processors");
        if (processors == null) {
            return true;
        }
        JsonObject data = install.getAsJsonObject("data");
        List<String> files = new ArrayList<>();
        for (JsonElement el : processors) {
            JsonObject processor = el.getAsJsonObject();
            JsonArray sides = processor.getAsJsonArray("sides");
            if (sides != null && !containsClient(sides)) {
                continue;
            }
            JsonArray args = processor.getAsJsonArray("args");
            if (args == null) {
                continue;
            }
            for (JsonElement a : args) {
                String finalArg = stripBraces(a.getAsString());
                if (data != null && data.has(finalArg)) {
                    if ("BINPATCH".equals(finalArg)) {
                        continue;
                    }
                    files.add(data.getAsJsonObject(finalArg).get("client").getAsString());
                }
            }
        }
        for (String file : new LinkedHashSet<>(files)) {
            Utils.LibPath lib = Utils.getPathLibraries(stripBrackets(file), null, null);
            Path filePath = Path.of(ctx.path(), "libraries", lib.path(), lib.name());
            if (!Files.exists(filePath)) {
                return false;
            }
        }
        return true;
    }

    /** `patcher(profile, config, neoForgeOld)`: último error emitido, o null. */
    String patcher(JsonObject install, String javaPath, String minecraftJar,
        String minecraftJson, boolean neoForgeOld) {
        String lastError = null;
        JsonArray processors = install.getAsJsonArray("processors");
        if (processors == null) {
            return null;
        }
        for (JsonElement el : processors) {
            JsonObject processor = el.getAsJsonObject();
            JsonArray sides = processor.getAsJsonArray("sides");
            if (sides != null && !containsClient(sides)) {
                continue;
            }
            Utils.LibPath jarInfo = Utils.getPathLibraries(processor.get("jar").getAsString(), null, null);
            String jarPath = Path.of(ctx.path(), "libraries", jarInfo.path(), jarInfo.name())
                .toString().replace('\\', '/');

            List<String> args = new ArrayList<>();
            JsonArray processorArgs = processor.getAsJsonArray("args");
            if (processorArgs != null) {
                for (JsonElement a : processorArgs) {
                    String arg = setArgument(a.getAsString(), install, minecraftJar, minecraftJson, neoForgeOld);
                    args.add(computePath(arg));
                }
            }

            List<String> classPaths = new ArrayList<>();
            JsonArray classpath = processor.getAsJsonArray("classpath");
            if (classpath != null) {
                for (JsonElement cp : classpath) {
                    Utils.LibPath cpInfo = Utils.getPathLibraries(cp.getAsString(), null, null);
                    classPaths.add(Path.of(ctx.path(), "libraries", cpInfo.path(), cpInfo.name())
                        .toString().replace('\\', '/'));
                }
            }

            String mainClass = readJarManifest(jarPath);
            if (mainClass == null) {
                String msg = "Impossible de déterminer la classe principale dans le JAR: " + jarPath;
                listener.error(msg);
                lastError = msg;
                continue;
            }

            List<String> command = new ArrayList<>();
            command.add(javaPath);
            command.add("-classpath");
            List<String> cpEntries = new ArrayList<>();
            cpEntries.add(jarPath);
            cpEntries.addAll(classPaths);
            command.add(String.join(File.pathSeparator, cpEntries));
            command.add(mainClass);
            command.addAll(args);

            try {
                ProcessBuilder pb = new ProcessBuilder(command);
                pb.redirectErrorStream(true);
                Process process = pb.start();
                Thread out = new Thread(() -> {
                    try (BufferedReader in = new BufferedReader(
                        new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = in.readLine()) != null) {
                            listener.patch(line);
                        }
                    } catch (Exception e) {
                        // stream cerrado
                    }
                }, "forge-patcher-output");
                out.setDaemon(true);
                out.start();
                int code = process.waitFor();
                // L3: join del stdout antes de retornar — sin él las últimas
                // líneas del patcher (listener.patch) se perdían o quedaban
                // intercaladas con los eventos posteriores (close/error).
                out.join();
                if (code != 0) {
                    String msg = "Le patcher Forge s'est terminé avec le code " + code;
                    listener.error(msg);
                    lastError = msg;
                }
            } catch (Exception e) {
                String msg = Utils.errMsg(e); // L2: mensaje nunca null
                listener.error(msg);
                lastError = msg;
            }
        }
        return lastError;
    }

    /**
     * `setArgument`: `{BINPATCH}` → `-clientdata.lzma`; data[finalArg].client → raw.
     * Package-private para el test de regresión del `path: null` del installer 1.20.1.
     */
    String setArgument(String arg, JsonObject install, String minecraftJar,
        String minecraftJson, boolean neoForgeOld) {
        String finalArg = stripBraces(arg);
        String universalPrefix = "forge".equals(ctx.type())
            ? "net.minecraftforge:forge"
            : (neoForgeOld ? "net.neoforged:forge" : "net.neoforged:neoforge");
        JsonObject universalLib = null;
        JsonArray libs = install.getAsJsonArray("libraries");
        if (libs != null) {
            for (JsonElement el : libs) {
                JsonObject lib = el.getAsJsonObject();
                if (lib.get("name").getAsString().startsWith(universalPrefix)) {
                    universalLib = lib;
                    break;
                }
            }
        }

        JsonObject data = install.getAsJsonObject("data");
        if (data != null && data.has(finalArg)) {
            if ("BINPATCH".equals(finalArg)) {
                // El install_profile del installer 1.20.1 (formato viejo: el profile
                // entero es `install`) trae `"path": null` → `has()` es true pero
                // `getAsString()` sobre JsonNull revienta con "JsonNull". El original
                // usa truthiness JS: `profile.path || (universalLib?.name ?? '')`.
                String pathValue = ForgeFamily.strOrNull(install, "path");
                String pathForName = pathValue != null
                    ? pathValue
                    : (universalLib != null ? universalLib.get("name").getAsString() : "");
                Utils.LibPath jarInfo = Utils.getPathLibraries(pathForName, null, null);
                String joined = Path.of(ctx.path(), "libraries", jarInfo.path(), jarInfo.name())
                    .toString().replace('\\', '/');
                return joined.replace(".jar", "-clientdata.lzma");
            }
            return data.getAsJsonObject(finalArg).get("client").getAsString();
        }

        String forgeDir = Path.of(ctx.path(), "forge").toString().replace('\\', '/');
        String root = forgeDir.substring(0, forgeDir.lastIndexOf('/'));
        return arg
            .replace("{SIDE}", "client")
            .replace("{ROOT}", root)
            .replace("{MINECRAFT_JAR}", minecraftJar)
            .replace("{MINECRAFT_VERSION}", minecraftJson)
            .replace("{INSTALLER}", ctx.path() + "/libraries")
            .replace("{LIBRARY_DIR}", ctx.path() + "/libraries");
    }

    /** `computePath`: `[coord]` → `libraries/<path>/<name>`; si no, arg raw. */
    private String computePath(String arg) {
        if (arg.startsWith("[")) {
            Utils.LibPath libInfo = Utils.getPathLibraries(stripBrackets(arg), null, null);
            return Path.of(ctx.path(), "libraries", libInfo.path(), libInfo.name())
                .toString().replace('\\', '/');
        }
        return arg;
    }

    /** `readJarManifest`: `Main-Class: ` del `META-INF/MANIFEST.MF`. */
    private static String readJarManifest(String jarPath) {
        byte[] content = ArchiveUtil.getEntry(jarPath, "META-INF/MANIFEST.MF");
        if (content == null) {
            return null;
        }
        String text = new String(content, StandardCharsets.UTF_8);
        int idx = text.indexOf("Main-Class: ");
        if (idx < 0) {
            return null;
        }
        String rest = text.substring(idx + "Main-Class: ".length());
        int end = rest.indexOf("\r\n");
        return end >= 0 ? rest.substring(0, end) : rest;
    }

    private static boolean containsClient(JsonArray sides) {
        for (JsonElement el : sides) {
            if ("client".equals(el.getAsString())) {
                return true;
            }
        }
        return false;
    }

    private static String stripBraces(String arg) {
        return arg.replace("{", "").replace("}", "");
    }

    private static String stripBrackets(String arg) {
        return arg.replace("[", "").replace("]", "");
    }
}
