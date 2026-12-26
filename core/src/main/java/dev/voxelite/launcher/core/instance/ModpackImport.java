package dev.voxelite.launcher.core.instance;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import dev.voxelite.launcher.core.launch.ArchiveUtil;
import dev.voxelite.launcher.core.launch.Downloader;
import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;
import dev.voxelite.launcher.core.launch.Utils;
import dev.voxelite.launcher.core.launch.ZipUtil;

/**
 * Import de modpacks de terceros (PLAN-INSTANCES Fase 4): `.mrpack`
 * (Modrinth, formatVersion 1) y zip/carpeta generica con deteccion
 * MultiMC/Prism (`instance.cfg` + `mmc-pack.json`). El install crea la
 * instancia local (nombre unico, colision con servidor bloqueada), copia el
 * contenido y baja los `files[]` del mrpack validando sha512 (fallback sha1).
 *
 * Seguridad: las entradas del zip son datos no confiables → se extraen con
 * ZipUtil (rechaza zip-slip) y las rutas de `files[]` se normalizan contra el
 * dir de la instancia (se descartan absolutas y `..`).
 */
public final class ModpackImport {

    /** Archivo del mrpack a bajar (path relativo al dir de la instancia). */
    public record PackFile(String path, String url, String sha512, String sha1, long size,
        boolean unsupported, boolean optional) {
    }

    /** Metadatos detectados del pack (version/loader pueden ser null → prompt). */
    public record PackInfo(String name, String minecraftVersion, String loaderType, String loaderBuild,
        List<PackFile> files, List<String> warnings) {
    }

    /** Callbacks del install (errores + progreso de descarga). */
    public interface Progress {
        void error(String message);

        default void progress(long downloaded, long total, String element) {
        }
    }

    private static final Map<String, String> LOADER_KEYS = loaderKeys();

    private ModpackImport() {
    }

    // ---------------------------------------------------------------- parse

    /** `.mrpack`: `modrinth.index.json` en la raiz del zip (no recursivo). */
    public static PackInfo fromMrpack(Path file) throws InstanceException {
        byte[] index = ArchiveUtil.getEntry(file.toString(), "modrinth.index.json");
        if (index == null) {
            throw new InstanceException("El archivo no es un .mrpack (falta modrinth.index.json)");
        }
        JsonObject json;
        try {
            json = JsonParser.parseString(new String(index, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            throw new InstanceException("modrinth.index.json invalido");
        }
        JsonElement format = json.get("formatVersion");
        if (format == null || !format.isJsonPrimitive() || format.getAsJsonPrimitive().getAsInt() != 1) {
            throw new InstanceException("El .mrpack usa un formatVersion no soportado (solo 1)");
        }
        JsonElement game = json.get("game");
        if (game == null || !"minecraft".equals(game.getAsString())) {
            throw new InstanceException("El .mrpack no es de Minecraft");
        }

        String name = text(json, "name");
        JsonObject dependencies = json.has("dependencies") && json.get("dependencies").isJsonObject()
            ? json.getAsJsonObject("dependencies") : null;
        String minecraft = dependencies != null ? text(dependencies, "minecraft") : null;
        String loaderType = null;
        String loaderBuild = null;
        if (dependencies != null) {
            for (var entry : LOADER_KEYS.entrySet()) {
                String build = text(dependencies, entry.getKey());
                if (build != null && !build.isBlank()) {
                    loaderType = entry.getValue();
                    loaderBuild = build;
                    break;
                }
            }
        }

        List<PackFile> files = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        if (json.has("files") && json.get("files").isJsonArray()) {
            for (JsonElement element : json.getAsJsonArray("files")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject entry = element.getAsJsonObject();
                String path = text(entry, "path");
                if (path == null || path.isBlank() || isUnsafe(path)) {
                    warnings.add("Se descarto un archivo con ruta invalida: " + path);
                    continue;
                }
                String env = envClient(entry);
                if ("unsupported".equals(env)) {
                    continue; // no se baja ni se copia (paridad con Prism)
                }
                String url = firstDownload(entry);
                if (url == null) {
                    warnings.add("Sin URL de descarga para " + path);
                    continue;
                }
                String host = hostOf(url);
                if (host != null && !host.contains("modrinth.com") && !host.contains("modrinth.dev")) {
                    warnings.add(path + " se descarga de " + host + " (fuera de Modrinth)");
                }
                JsonObject hashes = entry.has("hashes") && entry.get("hashes").isJsonObject()
                    ? entry.getAsJsonObject("hashes") : null;
                JsonElement size = entry.get("fileSize");
                files.add(new PackFile(normalize(path), url,
                    hashes != null ? text(hashes, "sha512") : null,
                    hashes != null ? text(hashes, "sha1") : null,
                    size != null && size.isJsonPrimitive() ? size.getAsJsonPrimitive().getAsLong() : 0,
                    false, "optional".equals(env)));
            }
        }
        if (name == null) {
            name = baseName(file.toString());
        }
        return new PackInfo(name, minecraft, loaderType, loaderBuild, files, warnings);
    }

    /** Carpeta/zip generico: deteccion MultiMC/Prism (`instance.cfg` + `mmc-pack.json`). */
    public static PackInfo fromFolder(Path dir) {
        String name = null;
        Path cfg = dir.resolve("instance.cfg");
        if (Files.isRegularFile(cfg)) {
            name = iniValue(cfg, "name");
        }
        String minecraft = null;
        String loaderType = null;
        String loaderBuild = null;
        Path pack = dir.resolve("mmc-pack.json");
        if (Files.isRegularFile(pack)) {
            try {
                JsonObject json = JsonParser
                    .parseString(Files.readString(pack, StandardCharsets.UTF_8)).getAsJsonObject();
                if (json.has("components") && json.get("components").isJsonArray()) {
                    for (JsonElement element : json.getAsJsonArray("components")) {
                        if (!element.isJsonObject()) {
                            continue;
                        }
                        JsonObject component = element.getAsJsonObject();
                        String uid = text(component, "uid");
                        String version = text(component, "version");
                        if (uid == null || version == null) {
                            continue;
                        }
                        if ("net.minecraft".equals(uid)) {
                            minecraft = version;
                        } else {
                            String type = LOADER_KEYS.get(uid);
                            if (type != null) {
                                loaderType = type;
                                loaderBuild = version;
                            }
                        }
                    }
                }
            } catch (Exception e) {
                // mmc-pack.json roto → se ignora (fallback prompt en la UI)
            }
        }
        if (name == null) {
            name = dir.getFileName() != null ? dir.getFileName().toString() : null;
        }
        return new PackInfo(name, minecraft, loaderType, loaderBuild, List.of(), List.of());
    }


    // ---------------------------------------------------------------- install

    /** Pack ya extraido/leido + el dir de trabajo (temporal si vino de un zip). */
    public record Prepared(PackInfo info, Path workDir, boolean temporary) {
    }

    /**
     * Prepara el import: carpeta → se usa tal cual; zip/.mrpack → extract a un
     * temporal (con `overrides/` aplanado en el mrpack). La deteccion de
     * metadatos puede dejar version/loader null → la UI los completa.
     */
    public static Prepared prepare(Path source) throws InstanceException {
        if (Files.isDirectory(source)) {
            return new Prepared(fromFolder(source), source, false);
        }
        Path temp = tempDir();
        try {
            ZipUtil.extractArchive(source.toString(), temp.toString());
            if (Files.isRegularFile(temp.resolve("modrinth.index.json"))) {
                flattenOverrides(temp);
                return new Prepared(fromMrpack(source), temp, true);
            }
            return new Prepared(fromFolder(temp), temp, true);
        } catch (InstanceException e) {
            deleteTree(temp);
            throw e;
        } catch (Exception e) {
            deleteTree(temp);
            throw new InstanceException("No se pudo leer el pack: " + e.getMessage(), e);
        }
    }

    /** Libera el dir temporal de un Prepared (no-op si la carpeta es del usuario). */
    public static void discard(Prepared prepared) {
        if (prepared != null && prepared.temporary()) {
            deleteTree(prepared.workDir());
        }
    }

    /** Instala un pack ya preparado (los metadatos los completa la UI si faltan). */
    public static LocalInstance installPrepared(InstanceStore store, Prepared prepared, PackInfo info,
        Collection<String> serverNames, Progress progress, int parallel, long timeout) throws InstanceException {
        try {
            return install(store, info, prepared.workDir(), serverNames, progress, parallel, timeout);
        } finally {
            discard(prepared);
        }
    }

    /** Import completo de un `.mrpack` (parse + extract + install + limpieza). */
    public static LocalInstance importMrpack(InstanceStore store, Path mrpack, Collection<String> serverNames,
        Progress progress, int parallel, long timeout) throws InstanceException {
        Prepared prepared = prepare(mrpack);
        return installPrepared(store, prepared, prepared.info(), serverNames, progress, parallel, timeout);
    }

    /**
     * Crea la instancia local y volca el contenido: copia `source` (ya
     * extraido) al dir de la instancia, baja los `files[]` del mrpack y valida
     * hashes. Los `optional` quedan como `<path>.disabled`.
     */
    private static LocalInstance install(InstanceStore store, PackInfo info, Path source,
        Collection<String> serverNames, Progress progress, int parallel, long timeout) throws InstanceException {
        if (info == null) {
            throw new InstanceException("Falta el pack a importar");
        }
        InstanceStore.CreateSpec spec = new InstanceStore.CreateSpec(info.name(), null, null,
            info.minecraftVersion(), info.loaderType(), info.loaderBuild(), null, null, null, null, null, null);
        LocalInstance created = store.create(spec, serverNames);
        Path target = store.pathOf(created.name());

        copyTree(source, target, List.of("instance.json", "logs", "crash-reports", ".cache"), progress);

        if (!info.files().isEmpty()) {
            download(store, created, target, info.files(), progress, parallel, timeout);
        }
        for (String warning : info.warnings()) {
            progress.error(warning);
        }
        return created;
    }

    private record Pending(PackFile file, Path dest) {
    }

    private static void download(InstanceStore store, LocalInstance instance, Path target,
        List<PackFile> files, Progress progress, int parallel, long timeout) throws InstanceException {
        List<Pending> pending = new ArrayList<>();
        List<DownloadFile> queue = new ArrayList<>();
        for (PackFile file : files) {
            Path dest = target.resolve(file.path()).normalize();
            if (!dest.startsWith(target)) {
                progress.error("Se descarto un archivo con ruta invalida: " + file.path());
                continue;
            }
            pending.add(new Pending(file, dest));
            queue.add(new DownloadFile(null, file.size(), dest.toString().replace('\\', '/'),
                null, file.url(), null, null, null));
        }
        if (queue.isEmpty()) {
            return;
        }
        long total = queue.stream().mapToLong(f -> f.size() == null ? 0 : f.size()).sum();
        Downloader downloader = new Downloader();
        downloader.setListener(new Downloader.Listener() {
            @Override
            public void progress(long downloaded, long size, String element) {
                progress.progress(downloaded, total, element);
            }

            @Override
            public void speed(double bytesPerSecond) {
            }

            @Override
            public void estimated(double secondsRemaining) {
            }

            @Override
            public void error(String message) {
                progress.error(message);
            }
        });
        try {
            downloader.downloadFileMultiple(queue, total, parallel, timeout);
        } catch (Exception e) {
            throw new InstanceException("No se pudieron bajar los archivos del pack: " + e.getMessage(), e);
        }

        for (Pending item : pending) {
            PackFile file = item.file();
            Path dest = item.dest();
            String expected = file.sha512() != null ? file.sha512() : file.sha1();
            String algorithm = file.sha512() != null ? "SHA-512" : "SHA-1";
            if (expected != null) {
                try {
                    String actual = Utils.getFileHash(dest, algorithm);
                    if (!expected.equalsIgnoreCase(actual)) {
                        deleteQuietly(dest);
                        progress.error("Hash invalido en " + file.path() + " (se descarto el archivo)");
                        continue;
                    }
                } catch (Exception e) {
                    deleteQuietly(dest);
                    progress.error("No se pudo verificar " + file.path());
                    continue;
                }
            }
            if (file.optional()) {
                try {
                    Files.move(dest, dest.resolveSibling(dest.getFileName() + ".disabled"));
                } catch (Exception e) {
                    progress.error("No se pudo desactivar " + file.path());
                }
            }
        }
    }

    // ---------------------------------------------------------------- helpers

    /** `overrides/` se mueve sobre la raiz del pack extraido (paridad con Prism). */
    private static void flattenOverrides(Path temp) throws InstanceException {
        Path overrides = temp.resolve("overrides");
        if (!Files.isDirectory(overrides)) {
            return;
        }
        try (var stream = Files.list(overrides)) {
            for (Path entry : stream.toList()) {
                Files.move(entry, temp.resolve(entry.getFileName().toString()),
                    StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            throw new InstanceException("No se pudo mover overrides/: " + e.getMessage(), e);
        }
        deleteQuietly(overrides);
    }

    private static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (var stream = Files.walk(root)) {
            List<Path> paths = stream.sorted(java.util.Comparator.reverseOrder()).toList();
            for (Path path : paths) {
                deleteQuietly(path);
            }
        } catch (Exception e) {
            // temporal residual → se ignora
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (Exception e) {
            // archivo locked → se ignora (el hash ya fallo)
        }
    }

    /**
     * Copia el pack al dir de la instancia; emite progreso por archivo
     * (`element` = "copy") para que el flyout muestre % real durante la copia
     * (antes la copia corria silenciosa y el % quedaba en 0 hasta el final).
     * Package-private: el test de core verifica el emit.
     */
    static void copyTree(Path from, Path to, List<String> excluded, Progress progress) throws InstanceException {
        try {
            Files.createDirectories(to);
            List<Path> paths;
            try (var stream = Files.walk(from)) {
                paths = stream.toList();
            }
            int total = 0;
            for (Path path : paths) {
                if (Files.isDirectory(path)) {
                    continue;
                }
                String relative = from.relativize(path).toString().replace('\\', '/');
                if (relative.isEmpty() || excluded.contains(relative.split("/")[0])) {
                    continue;
                }
                total++;
            }
            int done = 0;
            for (Path path : paths) {
                String relative = from.relativize(path).toString().replace('\\', '/');
                if (relative.isEmpty()) {
                    continue;
                }
                String top = relative.split("/")[0];
                if (excluded.contains(top)) {
                    continue;
                }
                Path dest = to.resolve(relative);
                if (Files.isDirectory(path)) {
                    Files.createDirectories(dest);
                } else {
                    Files.createDirectories(dest.getParent());
                    Files.copy(path, dest, StandardCopyOption.REPLACE_EXISTING);
                    if (progress != null) {
                        progress.progress(++done, total, "copy");
                    }
                }
            }
        } catch (Exception e) {
            throw new InstanceException("No se pudo copiar el pack: " + e.getMessage(), e);
        }
    }

    private static Map<String, String> loaderKeys() {
        // mrpack: claves con "-loader" se trimman (paridad con Prism); mmc-pack: uid
        Map<String, String> keys = new LinkedHashMap<>();
        keys.put("forge", "forge");
        keys.put("neoforge", "neoforge");
        keys.put("fabric-loader", "fabric");
        keys.put("quilt-loader", "quilt");
        keys.put("net.minecraftforge", "forge");
        keys.put("net.neoforged", "neoforge");
        keys.put("net.fabricmc.fabric-loader", "fabric");
        keys.put("org.quiltmc.quilt-loader", "quilt");
        return keys;
    }

    private static String envClient(JsonObject entry) {
        if (!entry.has("env") || !entry.get("env").isJsonObject()) {
            return "required";
        }
        JsonObject env = entry.getAsJsonObject("env");
        JsonElement client = env.get("client");
        return client != null && client.isJsonPrimitive() ? client.getAsString() : "required";
    }

    private static String firstDownload(JsonObject entry) {
        if (!entry.has("downloads") || !entry.get("downloads").isJsonArray()) {
            return null;
        }
        for (JsonElement element : entry.getAsJsonArray("downloads")) {
            if (element.isJsonPrimitive()) {
                String url = element.getAsString();
                if (url != null && !url.isBlank()) {
                    return url;
                }
            }
        }
        return null;
    }

    private static String hostOf(String url) {
        try {
            return URI.create(url).getHost();
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isUnsafe(String path) {
        String normalized = path.replace('\\', '/');
        return normalized.startsWith("/") || normalized.contains("..") || normalized.matches("^[a-zA-Z]:.*");
    }

    private static String normalize(String path) {
        return path.replace('\\', '/').replaceAll("^/+", "");
    }

    private static String text(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()
            ? element.getAsString() : null;
    }

    private static String iniValue(Path file, String key) {
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if (trimmed.startsWith(key + "=")) {
                    String value = trimmed.substring(key.length() + 1).trim();
                    return value.isEmpty() ? null : value;
                }
            }
        } catch (Exception e) {
            return null;
        }
        return null;
    }

    private static String baseName(String file) {
        String name = Path.of(file).getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static Path tempDir() throws InstanceException {
        try {
            return Files.createTempDirectory("mrpack-import-");
        } catch (Exception e) {
            throw new InstanceException("No se pudo crear el directorio temporal", e);
        }
    }

}