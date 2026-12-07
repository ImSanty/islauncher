package dev.voxelite.launcher.core.launch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

/**
 * `Minecraft-Loader/index.js` (T3.7): dispatch por `loader.type` con el literal
 * `Loader <type> not found`; flujo forge (installer → profile → `versions/<id>`
 * json+jar → universal → libraries → patch), neoforge (idem + `oldAPI`) y
 * fabric/legacyfabric/quilt (json → write → libraries). El json se escribe con
 * indent de 4 (`JSON.stringify(json, null, 4)`) y el vanilla jar se copia.
 */
final class LoaderInstaller {

    public record InstallRes(JsonObject json, String error) {}

    private static final Gson PRETTY = new GsonBuilder().setPrettyPrinting().create();

    private final LoaderContext ctx;
    private final VersionResolver.Getter getter;
    private final Downloader downloader;
    private LoaderListener listener = new LoaderListener() {
    };

    LoaderInstaller(LoaderContext ctx, VersionResolver.Getter getter, Downloader downloader) {
        this.ctx = ctx;
        this.getter = getter;
        this.downloader = downloader;
    }

    void setListener(LoaderListener l) {
        listener = l;
    }

    /** `install()`: delega por tipo y propaga el error del último paso. */
    InstallRes install() {
        Map<String, String> loaderData = Utils.loader(ctx.type());
        if (loaderData == null) {
            return new InstallRes(null, "Loader " + ctx.type() + " not found");
        }
        try {
            switch (ctx.type()) {
                case "forge":
                    return forge(loaderData);
                case "neoforge":
                    return neoForge(loaderData);
                case "fabric":
                case "legacyfabric":
                case "quilt":
                    return fabricFamily(loaderData);
                default:
                    return new InstallRes(null, "Loader " + ctx.type() + " not found");
            }
        } catch (Exception e) {
            return new InstallRes(null, Utils.errMsg(e)); // L2: mensaje nunca null
        }
    }

    private InstallRes forge(Map<String, String> loaderData) throws Exception {
        Forge forge = new Forge(ctx, getter, downloader);
        forge.setListener(listener);

        ForgeFamily.InstallerRes installer = forge.downloadInstaller(loaderData);
        if (installer.error() != null) {
            return new InstallRes(null, installer.error());
        }
        ForgeFamily.ProfileRes profile = forge.extractProfile(installer.filePath());
        if (profile.error() != null) {
            return new InstallRes(null, profile.error());
        }
        JsonObject install = profile.install();
        JsonObject version = profile.version();
        if (version != null && version.has("id")) {
            writeVersionJson(version, version.get("id").getAsString());
        }

        boolean skipFilter = forge.extractUniversalJar(install, installer.filePath(), false);
        ForgeFamily.LibsRes libs = forge.downloadLibraries(install, version, skipFilter);
        if (libs.error() != null) {
            return new InstallRes(null, libs.error());
        }

        String patchError = forge.patch(install, false);
        if (patchError != null) {
            return new InstallRes(null, patchError);
        }
        return new InstallRes(version, null);
    }

    private InstallRes neoForge(Map<String, String> loaderData) throws Exception {
        NeoForge neo = new NeoForge(ctx, getter, downloader);
        neo.setListener(listener);

        ForgeFamily.InstallerRes installer = neo.downloadInstaller(loaderData);
        if (installer.error() != null) {
            return new InstallRes(null, installer.error());
        }
        ForgeFamily.ProfileRes profile = neo.extractProfile(installer.filePath());
        if (profile.error() != null) {
            return new InstallRes(null, profile.error());
        }
        JsonObject install = profile.install();
        JsonObject version = profile.version();
        if (version != null && version.has("id")) {
            writeVersionJson(version, version.get("id").getAsString());
        }

        boolean skipFilter = neo.extractUniversalJar(install, installer.filePath(), installer.oldApi());
        ForgeFamily.LibsRes libs = neo.downloadLibraries(install, version, skipFilter);
        if (libs.error() != null) {
            return new InstallRes(null, libs.error());
        }

        String patchError = neo.patch(install, installer.oldApi());
        if (patchError != null) {
            return new InstallRes(null, patchError);
        }
        return new InstallRes(version, null);
    }

    private InstallRes fabricFamily(Map<String, String> loaderData) throws Exception {
        FabricFamily fabric = switch (ctx.type()) {
            case "fabric" -> new Fabric(ctx, getter, downloader);
            case "legacyfabric" -> new LegacyFabric(ctx, getter, downloader);
            default -> new Quilt(ctx, getter, downloader);
        };
        fabric.setListener(listener);

        FabricFamily.JsonRes json = fabric.downloadJson(loaderData);
        if (json.error() != null) {
            return new InstallRes(null, json.error());
        }
        JsonObject j = json.json();
        if (j == null) {
            // L2: guard defensivo — downloadJson ya no puede devolver
            // (null, null); si lo hiciera, NUNCA se lanza vanilla en su lugar.
            return new InstallRes(null, Utils.UNKNOWN_ERROR);
        }
        if (j.has("id")) {
            writeVersionJson(j, j.get("id").getAsString());
        }
        if (j.has("libraries")) {
            fabric.downloadLibraries(j);
        }
        return new InstallRes(j, null);
    }

    /** `versions/<id>/<id>.json` (indent 4) + copia del jar vanilla de `config.minecraftJar`. */
    private void writeVersionJson(JsonObject json, String id) throws java.io.IOException {
        String destination = ctx.path() + "/versions/" + id;
        // L7: el original SÍ propaga los errores de mkdirSync/cpSync del flujo
        // de instalación (forge.js/index.js) — el catch-all previo los tragaba
        // y la versión modded quedaba sin <id>.jar/json en disco: el launch
        // posterior crasheaba sin causa visible. install() ya captura el
        // Exception y lo convierte en InstallRes(null, errMsg).
        Files.createDirectories(Path.of(destination));
        // JSON.stringify(x, null, 4): indent de 4 espacios (Gson PRETTY usa 2)
        java.io.StringWriter sw = new java.io.StringWriter();
        com.google.gson.stream.JsonWriter writer = new com.google.gson.stream.JsonWriter(sw);
        writer.setIndent("    ");
        PRETTY.toJson(json, writer);
        Files.writeString(Path.of(destination, id + ".json"), sw.toString());
        Files.copy(Path.of(ctx.minecraftJar()), Path.of(destination, id + ".jar"),
            StandardCopyOption.REPLACE_EXISTING);
    }
}
