package dev.voxelite.launcher.core.launch;

import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * `loader/quilt/quilt.js`: literales `QuiltMC doesn't support Minecraft <v>` y
 * `QuiltMC Loader <build> not found, Available builds: ...`; `recommended`
 * toma el primer build que no contiene `beta`.
 */
public final class Quilt extends FabricFamily {

    public Quilt(LoaderContext ctx, VersionResolver.Getter getter, Downloader downloader) {
        super(ctx, getter, downloader);
    }

    @Override
    protected String notSupportedMessage(String version) {
        return "QuiltMC doesn't support Minecraft " + version;
    }

    @Override
    protected String notFoundMessage(String build, List<String> available) {
        return "QuiltMC Loader " + build + " not found, Available builds: " + String.join(", ", available);
    }

    @Override
    protected String fetchErrorFallback() {
        return "Failed to fetch or parse Quilt loader JSON";
    }

    @Override
    protected JsonObject pickRecommended(JsonArray loaders) {
        for (JsonElement b : loaders) {
            JsonObject l = b.getAsJsonObject();
            if (!l.get("version").getAsString().contains("beta")) {
                return l;
            }
        }
        return null;
    }
}
