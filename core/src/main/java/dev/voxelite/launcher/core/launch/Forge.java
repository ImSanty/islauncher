package dev.voxelite.launcher.core.launch;

import java.util.List;

/**
 * `loader/forge/forge.js`: installer por metadata + promotions (`latest`/
 * `recommended`), md5 del classifier `installer/client/universal`, literales
 * `Forge <v> not supported`, `Build <build> not found, Available builds: ...`,
 * `Invalid forge installer`, `Invalid additional JSON in forge installer` y
 * `Library <name> not found` (emite y sigue).
 */
public final class Forge extends ForgeFamily {

    public Forge(LoaderContext ctx, VersionResolver.Getter getter, Downloader downloader) {
        super(ctx, getter, downloader);
    }

    @Override
    protected List<String> skipPrefixes() {
        return List.of("net.minecraftforge:forge:", "net.minecraftforge:minecraftforge:");
    }

    @Override
    protected String universalPrefix(boolean oldApi) {
        return "net.minecraftforge:forge";
    }

    @Override
    protected boolean usesNatives() {
        return true;
    }

    @Override
    protected boolean rulesStrict() {
        return false;
    }

    /** Forge emite `Library <name> not found` y continúa (no aborta). */
    @Override
    protected String notFoundMessage(String name) {
        return null;
    }

    @Override
    protected String invalidInstallerMessage() {
        return "Invalid forge installer";
    }

    @Override
    protected String missingExtraJsonMessage() {
        return "Invalid additional JSON in forge installer";
    }
}
