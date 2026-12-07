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

    /**
     * Forge usa el default `Library <name> not found` (null → lo arma la
     * familia) y ABORTA el install, igual que el original: el `emit('error')`
     * sin listener de forge.js:291 lanza → reject; el `continue` literal es
     * inalcanzable.
     */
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
