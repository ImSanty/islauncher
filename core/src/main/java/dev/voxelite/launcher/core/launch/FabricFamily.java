package dev.voxelite.launcher.core.launch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;

/**
 * Base de `fabric.js`/`legacyFabric.js`/`quilt.js`: `downloadJson` (metadata →
 * build → json del loader) y `downloadLibraries` (skip por `rules`, path
 * `libraries/<path>/<name>`, `checkURL` para el size, `check` por lib y
 * `progress` 'libraries').
 */
abstract class FabricFamily {

    /** Resultado de `downloadJson`: json o error literal. */
    public record JsonRes(JsonObject json, String error) {}

    protected final LoaderContext ctx;
    protected final VersionResolver.Getter getter;
    protected final Downloader downloader;
    protected LoaderListener listener = new LoaderListener() {
    };

    protected FabricFamily(LoaderContext ctx, VersionResolver.Getter getter, Downloader downloader) {
        this.ctx = ctx;
        this.getter = getter;
        this.downloader = downloader;
    }

    public void setListener(LoaderListener l) {
        listener = l;
    }

    /** Mensaje `FabricMC/QuiltMC doesn't support Minecraft <v>`. */
    protected abstract String notSupportedMessage(String version);

    /** Mensaje `<Loader> <build> not found, Available builds: <join>`. */
    protected abstract String notFoundMessage(String build, List<String> available);

    /** Fallback del catch cuando la excepción no tiene mensaje. */
    protected abstract String fetchErrorFallback();

    /** `latest`/`recommended`: por default el primer build (fabric/legacyfabric). */
    protected JsonObject pickRecommended(JsonArray loaders) {
        return loaders.size() > 0 ? loaders.get(0).getAsJsonObject() : null;
    }

    public JsonRes downloadJson(Map<String, String> loaderData) {
        try {
            JsonObject meta = JsonParser.parseString(getter.get(loaderData.get("metaData"))).getAsJsonObject();
            String mcVersion = ctx.version();

            JsonArray games = meta.getAsJsonArray("game");
            boolean supported = false;
            for (JsonElement g : games) {
                JsonObject v = g.getAsJsonObject();
                if (v.has("version") && mcVersion.equals(v.get("version").getAsString())) {
                    supported = true;
                    break;
                }
            }
            if (!supported) {
                return new JsonRes(null, notSupportedMessage(mcVersion));
            }

            JsonArray loaders = meta.getAsJsonArray("loader");
            List<String> availableBuilds = new ArrayList<>();
            for (JsonElement b : loaders) {
                availableBuilds.add(b.getAsJsonObject().get("version").getAsString());
            }

            JsonObject buildInfo;
            if ("latest".equals(ctx.build()) || "recommended".equals(ctx.build())) {
                buildInfo = pickRecommended(loaders);
            } else {
                buildInfo = null;
                for (JsonElement b : loaders) {
                    JsonObject l = b.getAsJsonObject();
                    if (ctx.build().equals(l.get("version").getAsString())) {
                        buildInfo = l;
                        break;
                    }
                }
            }
            if (buildInfo == null) {
                return new JsonRes(null, notFoundMessage(ctx.build(), availableBuilds));
            }

            String url = loaderData.get("json")
                .replace("${build}", buildInfo.get("version").getAsString())
                .replace("${version}", mcVersion);
            try {
                return new JsonRes(JsonParser.parseString(getter.get(url)).getAsJsonObject(), null);
            } catch (Exception e) {
                String msg = e.getMessage();
                return new JsonRes(null, msg != null ? msg : fetchErrorFallback());
            }
        } catch (Exception e) {
            String msg = e.getMessage();
            return new JsonRes(null, msg != null && !msg.isBlank() ? msg : fetchErrorFallback());
        }
    }

    /** `downloadLibraries(json)`: cola de descargas para libs locales ausentes. */
    public List<JsonObject> downloadLibraries(JsonObject json) throws Exception {
        JsonArray libraries = json.getAsJsonArray("libraries");
        List<DownloadFile> downloadQueue = new ArrayList<>();
        int checkedLibraries = 0;
        long totalSize = 0;

        for (JsonElement el : libraries) {
            JsonObject lib = el.getAsJsonObject();
            if (lib.has("rules")) {
                listener.check(checkedLibraries++, libraries.size(), "libraries");
                continue;
            }
            Utils.LibPath libInfo = Utils.getPathLibraries(lib.get("name").getAsString(), null, null);
            String libFolderPath = ctx.path() + "/libraries/" + libInfo.path();
            String libFilePath = libFolderPath + "/" + libInfo.name();
            if (!Files.exists(Path.of(libFilePath))) {
                String libUrl = lib.get("url").getAsString() + libInfo.path() + "/" + libInfo.name();
                long sizeFile = 0;
                Downloader.CheckResult res = downloader.checkURL(libUrl);
                if (res != null && res.status() == 200) {
                    sizeFile = res.size();
                    totalSize += res.size();
                }
                downloadQueue.add(new DownloadFile(null, sizeFile, libFilePath, null, libUrl,
                    null, libFolderPath, libInfo.name()));
            }
            listener.check(checkedLibraries++, libraries.size(), "libraries");
        }

        if (!downloadQueue.isEmpty()) {
            // L1/L2: el original aborta — el downloader emite 'error' sin
            // listener → throw → Promise.all(workers) rechaza → el install
            // falla. Se captura el primer error y se relanza tras la cola.
            String[] firstError = new String[1];
            downloader.setListener(new Downloader.Listener() {
                @Override
                public void progress(long downloaded, long size, String element) {
                    listener.progress(downloaded, size, "libraries");
                }

                @Override
                public void speed(double bytesPerSecond) {
                }

                @Override
                public void estimated(double seconds) {
                }

                @Override
                public void error(String message) {
                    if (firstError[0] == null) {
                        firstError[0] = message;
                    }
                }
            });
            downloader.downloadFileMultiple(downloadQueue, totalSize, ctx.downloadFileMultiple(), 10_000);
            if (firstError[0] != null) {
                throw new RuntimeException(firstError[0]);
            }
        }

        List<JsonObject> result = new ArrayList<>();
        for (JsonElement el : libraries) {
            result.add(el.getAsJsonObject());
        }
        return result;
    }
}
