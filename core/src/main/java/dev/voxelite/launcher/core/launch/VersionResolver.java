package dev.voxelite.launcher.core.launch;

import java.time.Instant;

import com.google.gson.Gson;

import dev.voxelite.launcher.core.launch.MinecraftModels.VersionEntry;
import dev.voxelite.launcher.core.launch.MinecraftModels.VersionJson;
import dev.voxelite.launcher.core.launch.MinecraftModels.VersionManifest;
import dev.voxelite.launcher.core.net.Http;

/**
 * `Minecraft-Json.js` (T3.2): `GetInfoVersion()` — manifiesto de Mojang con
 * cache-buster `?_t=`, shorthands `latest_release`/`r`/`lr` y
 * `latest_snapshot`/`s`/`ls`, y el JSON de la versión.
 */
public final class VersionResolver {

    /** Sealed para el caller: `if (r instanceof Ok ok) ... else Err`. */
    public sealed interface Result permits Ok, Err {}

    /** Resultado de `GetInfoVersion`. */
    public record Ok(VersionEntry infoVersion, VersionJson json, String version) implements Result {}

    /** `{error:true, message}` del original. */
    public record Err(String message) implements Result {}

    /** Getter inyectable (tests sin red; default usa `Http`). */
    public interface Getter {
        String get(String url) throws Exception;
    }

    private final LaunchOptions options;
    private final Getter getter;

    public VersionResolver(LaunchOptions options) {
        this(options, Http::get);
    }

    public VersionResolver(LaunchOptions options, Getter getter) {
        this.options = options;
        this.getter = getter;
    }

    public Result get() {
        String version = options.version;
        try {
            String manifestJson = getter.get(
                "https://launchermeta.mojang.com/mc/game/version_manifest_v2.json?_t="
                    + Instant.now());
            VersionManifest manifest = new Gson().fromJson(manifestJson, VersionManifest.class);
            if ("latest_release".equals(version) || "r".equals(version) || "lr".equals(version)) {
                version = manifest.latest().release();
            } else if ("latest_snapshot".equals(version) || "s".equals(version) || "ls".equals(version)) {
                version = manifest.latest().snapshot();
            }
            VersionEntry matched = null;
            for (VersionEntry v : manifest.versions()) {
                if (v.id().equals(version)) {
                    matched = v;
                    break;
                }
            }
            if (matched == null) {
                return new Err("Minecraft " + version + " is not found.");
            }
            String jsonText = getter.get(matched.url());
            VersionJson json = new Gson().fromJson(jsonText, VersionJson.class);
            json.raw = jsonText;
            // linux-arm: Minecraft-Lwjgl-Native.ProcessJson (T3.4) — noop en windows
            return new Ok(matched, json, version);
        } catch (Exception e) {
            return new Err(Utils.errMsg(e)); // L2: mensaje nunca null
        }
    }
}
