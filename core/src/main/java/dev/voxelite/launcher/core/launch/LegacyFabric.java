package dev.voxelite.launcher.core.launch;

import java.util.List;

/**
 * `loader/legacyfabric/legacyFabric.js`: misma lógica que Fabric (latest/
 * recommended → primer build) con el fallback de fetch
 * `Failed to fetch or parse Fabric loader JSON` y metadata de
 * `meta.legacyfabric.net`.
 */
public final class LegacyFabric extends FabricFamily {

    public LegacyFabric(LoaderContext ctx, VersionResolver.Getter getter, Downloader downloader) {
        super(ctx, getter, downloader);
    }

    @Override
    protected String notSupportedMessage(String version) {
        return "FabricMC doesn't support Minecraft " + version;
    }

    @Override
    protected String notFoundMessage(String build, List<String> available) {
        return "Fabric Loader " + build + " not found, Available builds: " + String.join(", ", available);
    }

    @Override
    protected String fetchErrorFallback() {
        return "Failed to fetch or parse Fabric loader JSON";
    }
}
