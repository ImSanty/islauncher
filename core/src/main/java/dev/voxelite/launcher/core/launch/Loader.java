package dev.voxelite.launcher.core.launch;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * `Minecraft/Minecraft-Loader.js` (T3.7/T3.10): wrapper sobre `LoaderInstaller`
 * con `loaderPath = path + loader.path` como raíz del ctx; `GetLoader` inyecta
 * `loader` en cada lib del json; `GetArguments` reemplaza `${version_name}`,
 * `${library_directory}` y `${classpath_separator}` en los jvm args del loader.
 */
public final class Loader {

    public record LoaderArgs(List<String> game, List<String> jvm) {}

    private final LaunchOptions options;
    private final String loaderPath;
    private final VersionResolver.Getter getter;
    private final Downloader downloader;
    private final LoaderListener listener;

    public Loader(LaunchOptions options, VersionResolver.Getter getter, Downloader downloader,
        LoaderListener listener) {
        this.options = options;
        this.getter = getter;
        this.downloader = downloader;
        this.listener = listener;
        loaderPath = options.path + "/" + options.loader.path();
    }

    /** `GetLoader(version, javaPath)`: install + inyección de `lib.loader`. */
    public LoaderInstaller.InstallRes GetLoader(String version, String javaPath) {
        LoaderContext ctx = new LoaderContext(
            loaderPath,
            options.downloadFileMultiple,
            options.loader.type(),
            version,
            options.loader.build(),
            javaPath,
            options.path + "/versions/" + version + "/" + version + ".jar",
            options.path + "/versions/" + version + "/" + version + ".json",
            options.timeout); // L4: el timeout de los installers sale de options
        LoaderInstaller installer = new LoaderInstaller(ctx, getter, downloader);
        installer.setListener(listener);
        LoaderInstaller.InstallRes res = installer.install();
        if (res.error() != null) {
            return res;
        }
        JsonObject json = res.json();
        if (json != null && json.has("libraries")) {
            for (JsonElement el : json.getAsJsonArray("libraries")) {
                el.getAsJsonObject().addProperty("loader", loaderPath);
            }
        }
        return res;
    }

    /** `GetArguments(json, version)`: game passthrough, jvm con reemplazos. */
    public LoaderArgs GetArguments(JsonObject json, String version) {
        List<String> game = new ArrayList<>();
        List<String> jvm = new ArrayList<>();
        if (json == null) {
            return new LoaderArgs(game, jvm);
        }
        JsonObject moddedArgs = json.has("arguments") ? json.getAsJsonObject("arguments") : null;
        if (moddedArgs == null) {
            return new LoaderArgs(game, jvm);
        }
        if (moddedArgs.has("game")) {
            for (JsonElement el : moddedArgs.getAsJsonArray("game")) {
                if (el.isJsonPrimitive()) {
                    game.add(el.getAsString());
                }
            }
        }
        String cpSep = ForgeFamily.nodePlatform().equals("win32") ? ";" : ":";
        if (moddedArgs.has("jvm")) {
            for (JsonElement el : moddedArgs.getAsJsonArray("jvm")) {
                if (el.isJsonPrimitive()) {
                    String arg = el.getAsString()
                        .replace("${version_name}", version)
                        .replace("${library_directory}", loaderPath + "/libraries")
                        .replace("${classpath_separator}", cpSep);
                    jvm.add(arg);
                }
            }
        }
        return new LoaderArgs(game, jvm);
    }
}
