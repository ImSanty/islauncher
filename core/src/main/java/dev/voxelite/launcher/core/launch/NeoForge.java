package dev.voxelite.launcher.core.launch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;

/**
 * `loader/neoForge/neoForge.js`: `neoforgeVersionToMinecraft` (snapshot `0.x`,
 * 4-parts 2026+, 3-parts clásico), installer por legacy API (filter
 * `<mc>-`) o moderna (mapped == mc), literales `NeoForge doesn't support
 * Minecraft <v>`, `NeoForge Loader <build> not found, Available builds: ...`
 * e `Impossible to download <name>` (aborta).
 */
public final class NeoForge extends ForgeFamily {

    private static final Pattern SNAPSHOT = Pattern.compile("^0\\.([^.]+)\\.");
    private static final Pattern SUFFIX = Pattern.compile("\\+(snapshot-\\d+|pre-\\d+)");

    public NeoForge(LoaderContext ctx, VersionResolver.Getter getter, Downloader downloader) {
        super(ctx, getter, downloader);
    }

    /** `neoforgeVersionToMinecraft(version)` del original. */
    public static String neoforgeVersionToMinecraft(String version) {
        Matcher m = SNAPSHOT.matcher(version);
        if (m.find()) {
            return m.group(1);
        }
        String numericPart = version.split("[-+]")[0];
        String[] parts = numericPart.split("\\.");
        if (parts.length >= 4) {
            String mc = parts[0] + "." + parts[1];
            if (!"0".equals(parts[2])) {
                mc += "." + parts[2];
            }
            Matcher sm = SUFFIX.matcher(version);
            if (sm.find()) {
                mc += "-" + sm.group(1);
            }
            return mc;
        }
        if (parts.length == 3) {
            if ("0".equals(parts[1])) {
                return "1." + parts[0];
            }
            return "1." + parts[0] + "." + parts[1];
        }
        return null;
    }

    @Override
    public InstallerRes downloadInstaller(Map<String, String> loaderData) {
        String minecraftVersion = ctx.version();
        List<String> versions;
        boolean oldAPI = true;
        try {
            JsonObject legacyMetaData = JsonParser.parseString(getter.get(loaderData.get("legacyMetaData")))
                .getAsJsonObject();
            JsonObject metaData = JsonParser.parseString(getter.get(loaderData.get("metaData")))
                .getAsJsonObject();
            List<String> legacyVersions = GSON.fromJson(legacyMetaData.getAsJsonArray("versions"),
                new TypeToken<List<String>>() {
                }.getType());
            versions = new ArrayList<>();
            for (String v : legacyVersions) {
                if (v.contains(minecraftVersion + "-")) {
                    versions.add(v);
                }
            }
            if (versions.isEmpty()) {
                List<String> modernVersions = GSON.fromJson(metaData.getAsJsonArray("versions"),
                    new TypeToken<List<String>>() {
                    }.getType());
                for (String v : modernVersions) {
                    String mc = neoforgeVersionToMinecraft(v);
                    if (minecraftVersion.equals(mc)) {
                        versions.add(v);
                    }
                }
                oldAPI = false;
            }
        } catch (Exception e) {
            return new InstallerRes(null, null, null, null, true, e.getMessage());
        }

        if (versions.isEmpty()) {
            return new InstallerRes(null, null, null, null, oldAPI,
                "NeoForge doesn't support Minecraft " + minecraftVersion);
        }

        String build;
        if ("latest".equals(ctx.build()) || "recommended".equals(ctx.build())) {
            build = versions.get(versions.size() - 1);
        } else {
            String found = null;
            for (String v : versions) {
                if (v.equals(ctx.build())) {
                    found = v;
                    break;
                }
            }
            build = found;
        }
        if (build == null) {
            return new InstallerRes(null, null, null, null, oldAPI,
                "NeoForge Loader " + ctx.build() + " not found, Available builds: "
                    + String.join(", ", versions));
        }

        String neoForgeURL = (oldAPI ? loaderData.get("legacyInstall") : loaderData.get("install"))
            .replace("${version}", build);
        String neoForgeFolder = ctx.path() + "/libraries/net/neoforged/installer";
        String fileName = "neoForge-" + build + "-installer.jar";
        String installerFilePath = neoForgeFolder + "/" + fileName;

        if (!Files.exists(Path.of(installerFilePath))) {
            try {
                Files.createDirectories(Path.of(neoForgeFolder));
                downloader.setListener(new Downloader.Listener() {
                    @Override
                    public void progress(long downloaded, long size, String element) {
                        listener.progress(downloaded, size, fileName);
                    }

                    @Override
                    public void speed(double bytesPerSecond) {
                    }

                    @Override
                    public void estimated(double seconds) {
                    }

                    @Override
                    public void error(String message) {
                    }
                });
                downloader.downloadFile(neoForgeURL, neoForgeFolder, fileName, ctx.timeout()); // L4
            } catch (Exception e) {
                return new InstallerRes(null, null, null, null, oldAPI, e.getMessage());
            }
        }

        return new InstallerRes(installerFilePath, build, null, "neoforge-" + build, oldAPI, null);
    }

    @Override
    protected List<String> skipPrefixes() {
        return List.of("net.minecraftforge:neoforged:", "net.minecraftforge:minecraftforge:");
    }

    @Override
    protected String universalPrefix(boolean oldApi) {
        return oldApi ? "net.neoforged:forge" : "net.neoforged:neoforge";
    }

    @Override
    protected boolean usesNatives() {
        return false;
    }

    @Override
    protected boolean rulesStrict() {
        return true;
    }

    @Override
    protected String notFoundMessage(String name) {
        return "Impossible to download " + name;
    }

    @Override
    protected String invalidInstallerMessage() {
        return "Invalid neoForge installer";
    }

    @Override
    protected String missingExtraJsonMessage() {
        return "Unable to read additional JSON from neoForge installer";
    }

    private static final Gson GSON = new Gson();
}
