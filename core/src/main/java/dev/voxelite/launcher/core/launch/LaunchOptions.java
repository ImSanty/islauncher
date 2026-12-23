package dev.voxelite.launcher.core.launch;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.voxelite.launcher.core.auth.AuthUser;
import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;

/**
 * Opciones del Launch engine (T3.11), defaults literales de `Launch.Launch(opt)`
 * en `Launch.js`. Publica campos mutables porque el engine normaliza y setea
 * (`loader.build`, `downloadFileMultiple`, `nativesList`).
 */
public final class LaunchOptions {

    public record LoaderConfig(String path, String type, String build, boolean enable) {}

    public record JavaOptions(String path, String version, String type) {}

    public record ScreenOptions(Integer width, Integer height, boolean fullscreen) {}

    public record MemoryOptions(String min, String max) {}

    public String url = null;
    public AuthUser authenticator = null;
    public long timeout = 10_000;
    public String path = ".Minecraft";
    public String version = "latest_release";
    public String instance = null;
    public boolean detached = false;
    public boolean intelEnabledMac = false;
    public boolean ignoreLog4j = false;
    public int downloadFileMultiple = 5;
    public boolean bypassOffline = false;
    public LoaderConfig loader = new LoaderConfig("./loader", null, "latest", false);
    public String mcp = null;
    public boolean verify = false;
    public List<String> ignored = new ArrayList<>();
    public List<String> jvmArgs = new ArrayList<>();
    public List<String> gameArgs = new ArrayList<>();
    /* Variables de entorno custom del usuario (settings Java): se mergean al
       environment del ProcessBuilder del juego. */
    public Map<String, String> env = new LinkedHashMap<>();
    public JavaOptions java = new JavaOptions(null, null, "jre");
    public ScreenOptions screen = new ScreenOptions(null, null, false);
    public MemoryOptions memory = new MemoryOptions("1G", "2G");

    /**
     * Assets locales de la instancia (PLAN-INSTANCES 2.1/2.2): archivos ya
     * presentes en el disco (mods, config, ...) como DownloadFile con hash null
     * → `Bundle.checkBundle` los saltea (no se descargan ni se hashean). Las
     * rutas son relativas a `path` (igual que el manifest del servidor). Se
     * incluyen en `verifyList` cuando verify=true para que checkFiles no los
     * borre.
     */
    public List<DownloadFile> localAssets = new ArrayList<>();

    /**
     * Normalización de `Launch.Launch()`: `path.resolve()` con slashes, `mcp`
     * relativo a instance, loader a lowercase, clamp `downloadFileMultiple`
     * en `[1,30]`, `loader.path` default `./loader/<type>`, `java.type` 'jre'.
     */
    public LaunchOptions normalize() {
        path = Path.of(path).toAbsolutePath().toString().replace('\\', '/');
        if (mcp != null) {
            mcp = instance != null
                ? path + "/instances/" + instance + "/" + mcp
                : Path.of(path + "/" + mcp).toAbsolutePath().toString().replace('\\', '/');
        }
        if (loader.type() != null) {
            loader = new LoaderConfig(loader.path(), loader.type().toLowerCase(),
                loader.build().toLowerCase(), loader.enable());
        }
        if (downloadFileMultiple < 1) {
            downloadFileMultiple = 1;
        }
        if (downloadFileMultiple > 30) {
            downloadFileMultiple = 30;
        }
        if (loader.path() == null) {
            loader = new LoaderConfig("./loader/" + loader.type(), loader.type(),
                loader.build(), loader.enable());
        }
        if (java.version() != null && java.type() == null) {
            java = new JavaOptions(java.path(), java.version(), "jre");
        }
        return this;
    }

    /** Carpeta de logs/instancia: `path` o `path/instances/<instance>`. */
    public String logsPath() {
        return instance != null ? path + "/instances/" + instance : path;
    }

    /** Prefijo que se recorta en los logs de argumentos (`Launching with arguments`). */
    public String replaceName() {
        return instance != null ? path + "/instances/" + instance + "/" : path + "/";
    }
}
