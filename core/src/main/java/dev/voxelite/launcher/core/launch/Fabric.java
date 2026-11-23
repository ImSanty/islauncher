package dev.voxelite.launcher.core.launch;

import java.util.List;

/**
 * `loader/fabric/fabric.js`: literales `FabricMC doesn't support Minecraft <v>`
 * y `Fabric Loader <build> not found, Available builds: ...`; `latest`/
 * `recommended` → primer build.
 */
public final class Fabric extends FabricFamily {

    public Fabric(LoaderContext ctx, VersionResolver.Getter getter, Downloader downloader) {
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
        return "An error occurred while fetching Fabric JSON";
    }
}
