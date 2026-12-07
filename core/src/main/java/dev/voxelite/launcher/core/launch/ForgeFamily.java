package dev.voxelite.launcher.core.launch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;

import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;

/**
 * Base común de `forge.js` y `neoForge.js`: installer (metadata + promos +
 * meta.json + md5), `extractProfile` (install_profile.json, nuevo/stilo viejo),
 * `extractUniversalJar` (filePath/path/`maven/<path>` + `data/client.lzma`) y
 * `downloadLibraries` (dedupe, skip prefixes, mirrors, `check`/`progress`).
 * Los hooks cubren las diferencias: prefijos de skip, prefijo universal,
 * natives, reglas estrictas y mensajes.
 */
abstract class ForgeFamily {

    public record InstallerRes(String filePath, String build, String ext, String id, boolean oldApi, String error) {}

    public record ProfileRes(JsonObject install, JsonObject version, String error) {}

    public record LibsRes(List<JsonObject> libraries, String error) {}

    protected final LoaderContext ctx;
    protected final VersionResolver.Getter getter;
    protected final Downloader downloader;
    protected LoaderListener listener = new LoaderListener() {
    };

    protected ForgeFamily(LoaderContext ctx, VersionResolver.Getter getter, Downloader downloader) {
        this.ctx = ctx;
        this.getter = getter;
        this.downloader = downloader;
    }

    public void setListener(LoaderListener l) {
        listener = l;
    }

    /** Prefijos a filtrar (forge: `net.minecraftforge:forge:`...; neoforge: `net.minecraftforge:neoforged:`...). */
    protected abstract List<String> skipPrefixes();

    /** Prefijo del jar universal: `net.minecraftforge:forge` / `net.neoforged:forge|neoforge`. */
    protected abstract String universalPrefix(boolean oldApi);

    /** Forge usa natives + sufijo `-<classifier>`; NeoForge no. */
    protected abstract boolean usesNatives();

    /** NeoForge salta cualquier lib con `rules`; Forge evalúa `skipLibrary`. */
    protected abstract boolean rulesStrict();

    /**
     * NeoForge devuelve `Impossible to download <name>`; Forge usa
     * `Library <name> not found` (null → el default de la familia). Ambos
     * ABORTAN el install: en el original `emit('error')` sin listener lanza
     * (Node EventEmitter) → la promesa rechaza — el `continue` literal de
     * forge.js:294 es inalcanzable.
     */
    protected abstract String notFoundMessage(String name);

    protected abstract String invalidInstallerMessage();

    protected abstract String missingExtraJsonMessage();

    /** `downloadInstaller(LoaderData)`. */
    public InstallerRes downloadInstaller(Map<String, String> loaderData) throws Exception {
        Map<String, List<String>> metaDataList;
        try {
            String text = getter.get(loaderData.get("metaData"));
            metaDataList = new Gson().fromJson(text,
                new TypeToken<Map<String, List<String>>>() {
                }.getType());
        } catch (Exception e) {
            // el original cae a assets/forge/forge-metadata.json, que no está
            // empaquetado en este port (T3.8) → error
            return new InstallerRes(null, null, null, null, false, e.getMessage());
        }
        List<String> allBuilds = metaDataList.get(ctx.version());
        if (allBuilds == null) {
            return new InstallerRes(null, null, null, null, false,
                "Forge " + ctx.version() + " not supported");
        }

        String build;
        if ("latest".equals(ctx.build())) {
            JsonObject promotions = jsonOf(getter.get(loaderData.get("promotions")));
            String promoBuild = promo(promotions, ctx.version() + "-latest");
            build = findContains(allBuilds, promoBuild);
        } else if ("recommended".equals(ctx.build())) {
            JsonObject promotions = jsonOf(getter.get(loaderData.get("promotions")));
            String promoBuild = promo(promotions, ctx.version() + "-recommended");
            if (promoBuild == null) {
                promoBuild = promo(promotions, ctx.version() + "-latest");
            }
            build = findContains(allBuilds, promoBuild);
        } else {
            build = ctx.build();
        }

        String chosenBuild = null;
        for (String b : allBuilds) {
            if (b.equals(build)) {
                chosenBuild = b;
                break;
            }
        }
        if (chosenBuild == null) {
            return new InstallerRes(null, null, null, null, false,
                "Build " + build + " not found, Available builds: " + String.join(", ", allBuilds));
        }

        JsonObject meta = jsonOf(getter.get(loaderData.get("meta").replace("${build}", chosenBuild)));
        JsonObject classifiers = meta.getAsJsonObject("classifiers");
        String installUrlKey = null;
        JsonObject chosenClassifier = null;
        if (classifiers.has("installer")) {
            installUrlKey = "install";
            chosenClassifier = classifiers.getAsJsonObject("installer");
        } else if (classifiers.has("client")) {
            installUrlKey = "client";
            chosenClassifier = classifiers.getAsJsonObject("client");
        } else if (classifiers.has("universal")) {
            installUrlKey = "universal";
            chosenClassifier = classifiers.getAsJsonObject("universal");
        }
        if (chosenClassifier == null) {
            return new InstallerRes(null, null, null, null, false, "Invalid forge installer");
        }

        String ext = chosenClassifier.keySet().iterator().next();
        String hashOrigin = chosenClassifier.get(ext).getAsString();
        String forgeURL = loaderData.get(installUrlKey).replace("${version}", chosenBuild);

        String fullUrl = forgeURL + "." + ext;
        String fileName = fullUrl.substring(fullUrl.lastIndexOf('/') + 1);
        String forgeFolder = ctx.path() + "/libraries/net/minecraftforge/installer";
        String installerPath = forgeFolder + "/" + fileName;

        if (!Files.exists(Path.of(installerPath))) {
            try {
                Files.createDirectories(Path.of(forgeFolder));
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
                downloader.downloadFile(fullUrl, forgeFolder, fileName, ctx.timeout()); // L4
            } catch (Exception e) {
                return new InstallerRes(null, null, null, null, false, e.getMessage());
            }
        }

        try {
            String hashDownload = Utils.getFileHash(Path.of(installerPath), "md5");
            if (!hashDownload.equals(hashOrigin)) {
                Files.deleteIfExists(Path.of(installerPath));
                return new InstallerRes(null, null, null, null, false, "Invalid hash");
            }
        } catch (Exception e) {
            return new InstallerRes(null, null, null, null, false, e.getMessage());
        }

        return new InstallerRes(installerPath, chosenBuild, ext, "forge-" + build, false, null);
    }

    /** `extractProfile(pathInstaller)`: install_profile.json nuevo (install+versionInfo) o viejo. */
    public ProfileRes extractProfile(String pathInstaller) {
        byte[] content = ArchiveUtil.getEntry(pathInstaller, "install_profile.json");
        if (content == null) {
            return new ProfileRes(null, null, invalidInstallerMessage());
        }
        JsonObject origin;
        try {
            origin = JsonParser.parseString(new String(content, java.nio.charset.StandardCharsets.UTF_8))
                .getAsJsonObject();
        } catch (Exception e) {
            return new ProfileRes(null, null, invalidInstallerMessage());
        }
        if (origin.has("install")) {
            return new ProfileRes(origin.getAsJsonObject("install"),
                origin.getAsJsonObject("versionInfo"), null);
        }
        String jsonEntry = origin.get("json").getAsString();
        String base = jsonEntry.substring(jsonEntry.lastIndexOf('/') + 1);
        byte[] extra = ArchiveUtil.getEntry(pathInstaller, base);
        if (extra == null) {
            return new ProfileRes(null, null, missingExtraJsonMessage());
        }
        return new ProfileRes(origin,
            JsonParser.parseString(new String(extra, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject(),
            null);
    }

    /**
     * Lectura a prueba de `null` de un miembro string: el original JS usa truthiness
     * (`if (profile.path)`), donde `null` y `""` son falsy; en Java `has()` es true
     * aunque el valor sea `null` y `getAsString()` sobre `JsonNull` revienta.
     */
    static String strOrNull(JsonObject obj, String key) {
        if (obj == null) {
            return null;
        }
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) {
            return null;
        }
        String s = el.getAsString();
        return s.isEmpty() ? null : s;
    }

    /** `extractUniversalJar(profile, installer)` → skipForgeFilter. */
    public boolean extractUniversalJar(JsonObject profile, String pathInstaller, boolean oldApi) {
        boolean skipFilter = true;
        String profilePath = strOrNull(profile, "path");
        String filePath = strOrNull(profile, "filePath");
        if (filePath != null) {
            Utils.LibPath fileInfo = Utils.getPathLibraries(profilePath, null, null);
            listener.extract("Extracting " + fileInfo.name() + "...");
            String destFolder = ctx.path() + "/libraries/" + fileInfo.path();
            mkdirs(destFolder);
            byte[] archiveContent = ArchiveUtil.getEntry(pathInstaller, filePath);
            if (archiveContent != null) {
                writeFile(destFolder + "/" + fileInfo.name(), archiveContent);
            }
        } else if (profilePath != null) {
            Utils.LibPath fileInfo = Utils.getPathLibraries(profilePath, null, null);
            List<String> filesInArchive = ArchiveUtil.listByPrefix(pathInstaller, "maven/" + fileInfo.path());
            for (String file : filesInArchive) {
                String fileName = file.substring(file.lastIndexOf('/') + 1);
                listener.extract("Extracting " + fileName + "...");
                byte[] content = ArchiveUtil.getEntry(pathInstaller, file);
                if (content == null) {
                    continue;
                }
                String destFolder = ctx.path() + "/libraries/" + fileInfo.path();
                mkdirs(destFolder);
                writeFile(destFolder + "/" + fileName, content);
            }
        } else {
            skipFilter = false;
        }

        JsonArray processors = profile.getAsJsonArray("processors");
        if (processors != null && processors.size() > 0) {
            String universalName = null;
            JsonArray libs = profile.getAsJsonArray("libraries");
            if (libs != null) {
                String prefix = universalPrefix(oldApi);
                for (JsonElement el : libs) {
                    String name = el.getAsJsonObject().get("name").getAsString();
                    if (name.startsWith(prefix)) {
                        universalName = name;
                        break;
                    }
                }
            }
            byte[] clientData = ArchiveUtil.getEntry(pathInstaller, "data/client.lzma");
            if (clientData != null) {
                // `profile.path || universalPath?.name || ''` del original: null → falsy
                String pathForName = profilePath != null ? profilePath
                    : (universalName != null ? universalName : "");
                Utils.LibPath fileInfo = Utils.getPathLibraries(pathForName, "-clientdata", ".lzma");
                String destFolder = ctx.path() + "/libraries/" + fileInfo.path();
                mkdirs(destFolder);
                writeFile(destFolder + "/" + fileInfo.name(), clientData);
                listener.extract("Extracting " + fileInfo.name() + "...");
            }
        }
        return skipFilter;
    }

    /** `downloadLibraries(profile, skipFilter)`. */
    public LibsRes downloadLibraries(JsonObject install, JsonObject version, boolean skipFilter) throws Exception {
        List<JsonObject> libraries = new ArrayList<>();
        if (version != null && version.has("libraries")) {
            for (JsonElement el : version.getAsJsonArray("libraries")) {
                libraries.add(el.getAsJsonObject());
            }
        }
        if (install != null && install.has("libraries")) {
            for (JsonElement el : install.getAsJsonArray("libraries")) {
                libraries.add(el.getAsJsonObject());
            }
        }
        // dedupe por name
        List<JsonObject> deduped = new ArrayList<>();
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (JsonObject lib : libraries) {
            if (seen.add(lib.get("name").getAsString())) {
                deduped.add(lib);
            }
        }
        libraries = deduped;

        List<DownloadFile> downloadList = new ArrayList<>();
        long totalSize = 0;
        int checkCount = 0;

        for (JsonObject lib : libraries) {
            String name = lib.get("name").getAsString();
            JsonObject artifact = null;
            if (lib.has("downloads") && lib.getAsJsonObject("downloads").has("artifact")) {
                artifact = lib.getAsJsonObject("downloads").getAsJsonObject("artifact");
            }
            if (skipFilter && skipPrefixes().stream().anyMatch(p -> name.contains(p))) {
                if (artifact == null || !artifact.has("url")) {
                    listener.check(checkCount++, libraries.size(), "libraries");
                    continue;
                }
            }
            if (rulesStrict()) {
                if (lib.has("rules")) {
                    listener.check(checkCount++, libraries.size(), "libraries");
                    continue;
                }
            } else {
                List<dev.voxelite.launcher.core.launch.MinecraftModels.Rule> rules = rulesOf(lib);
                if (rules != null && Utils.skipLibrary(
                    new MinecraftModels.Library(name, rules, null, null, null))) {
                    listener.check(checkCount++, libraries.size(), "libraries");
                    continue;
                }
            }

            String nativesSuffix = null;
            if (usesNatives() && lib.has("natives")) {
                JsonObject natives = lib.getAsJsonObject("natives");
                String key = natives.has(Utils.mojangOs())
                    ? natives.get(Utils.mojangOs()).getAsString()
                    : (natives.has(nodePlatform()) ? natives.get(nodePlatform()).getAsString() : null);
                if (key != null) {
                    nativesSuffix = "-" + key;
                }
            }

            Utils.LibPath libInfo = Utils.getPathLibraries(name, nativesSuffix, null);
            String libFolder = ctx.path() + "/libraries/" + libInfo.path();
            String libFilePath = libFolder + "/" + libInfo.name();

            if (!Files.exists(Path.of(libFilePath))) {
                String url = null;
                long fileSize = 0;
                String baseURL = nativesSuffix != null
                    ? libInfo.path() + "/"
                    : libInfo.path() + "/" + libInfo.name();
                Downloader.MirrorResult mirror = downloader.checkMirror(baseURL, Utils.MIRRORS);
                if (mirror != null && mirror.status() == 200) {
                    fileSize = mirror.size();
                    totalSize += fileSize;
                    url = mirror.url();
                } else if (artifact != null && artifact.has("url")) {
                    url = artifact.get("url").getAsString();
                    fileSize = artifact.get("size").getAsLong();
                    totalSize += fileSize;
                }
                if (url == null) {
                    listener.check(checkCount++, libraries.size(), "libraries");
                    String msg = notFoundMessage(libInfo.name());
                    if (msg == null) {
                        msg = "Library " + libInfo.name() + " not found";
                    }
                    // L1/L2: Forge y NeoForge abortan igual que el original
                    // (emit('error') sin listener → throw → reject → install
                    // falla; el `continue` de forge.js es inalcanzable).
                    listener.error(msg);
                    return new LibsRes(libraries, msg);
                }
                downloadList.add(new DownloadFile(null, fileSize, libFilePath, null, url,
                    null, libFolder, libInfo.name()));
            }
            listener.check(checkCount++, libraries.size(), "libraries");
        }

        if (!downloadList.isEmpty()) {
            // L1/L2: el original aborta — el downloader emite 'error' sin
            // listener → throw → Promise.all(workers) rechaza → el install
            // falla. Se captura el primer error y aborta la instalación.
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
            downloader.downloadFileMultiple(downloadList, totalSize, ctx.downloadFileMultiple(), 10_000);
            if (firstError[0] != null) {
                return new LibsRes(libraries, firstError[0]);
            }
        }
        return new LibsRes(libraries, null);
    }

    /** `patchForge`/`patchneoForge`: patcher si `processors` y no está parcheado. */
    public String patch(JsonObject install, boolean oldApi) {
        JsonArray processors = install.getAsJsonArray("processors");
        if (processors != null && processors.size() > 0) {
            ForgePatcher patcher = new ForgePatcher(ctx);
            patcher.setListener(listener);
            if (!patcher.check(install)) {
                // el error del patcher aborta el install (reject en el wrapper)
                return patcher.patcher(install, ctx.javaPath(), ctx.minecraftJar(),
                    ctx.minecraftJson(), oldApi);
            }
        }
        return null;
    }

    private static String promo(JsonObject promotions, String key) {
        if (promotions.has("promos") && promotions.getAsJsonObject("promos").has(key)) {
            return promotions.getAsJsonObject("promos").get(key).getAsString();
        }
        return null;
    }

    private static String findContains(List<String> builds, String promoBuild) {
        if (promoBuild == null) {
            return null;
        }
        for (String b : builds) {
            if (b.contains(promoBuild)) {
                return b;
            }
        }
        return null;
    }

    private static JsonObject jsonOf(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static List<MinecraftModels.Rule> rulesOf(JsonObject lib) {
        if (!lib.has("rules")) {
            return null;
        }
        return new Gson().fromJson(lib.getAsJsonArray("rules"),
            new TypeToken<List<MinecraftModels.Rule>>() {
            }.getType());
    }

    private void mkdirs(String folder) {
        try {
            Files.createDirectories(Path.of(folder));
        } catch (Exception e) {
            // mkdirSync en JS no aborta el flujo
        }
    }

    private void writeFile(String path, byte[] content) {
        try {
            Files.write(Path.of(path), content);
        } catch (Exception e) {
            // writeFileSync del original
        }
    }

    static String nodePlatform() {
        String os = System.getProperty("os.name").toLowerCase();
        if (os.startsWith("win")) {
            return "win32";
        }
        if (os.startsWith("mac") || os.contains("osx")) {
            return "darwin";
        }
        return "linux";
    }
}
