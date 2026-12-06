package dev.voxelite.launcher.update;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.function.BiConsumer;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import dev.voxelite.launcher.core.launch.Semver;
import dev.voxelite.launcher.core.net.Http;

/**
 * Actualizador del splash (T4.2). El original usa `electron-updater` con
 * `app-update.yml` (provider github, repo VoxeliteLauncher) y `app.isPackaged`
 * como guard: en dev NO se chequea (manda `update-not-available` directo).
 * Los releases de `ImSanty/VoxeliteLauncher` son artefactos NSIS del launcher
 * Electron — el port NO debe instalarlos. El port se compara contra SU propio
 * repo (`ImSanty/islauncher`), buscando el MSI de jpackage. El check es
 * no-fatal: 404 (repo sin releases), rate limit, red caída o parse roto →
 * `null` (= sin actualización, seguir al gate de config), nunca cierra el
 * launcher. Asset elegido igual al original (`getLatestReleaseForOS`):
 * name contiene 'win' y termina en '.msi'.
 */
public final class UpdateChecker {

    public record Info(String version, String downloadUrl) {
    }

    private static final HttpClient CLIENT = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build();

    private UpdateChecker() {
    }

    /** Equivalente a `!app.isPackaged` del original: builds de desarrollo. */
    public static boolean isDev(String current) {
        return current == null || current.equals("dev");
    }

    /**
     * Check no-fatal: `Info` solo si hay release más nuevo con asset `.msi`;
     * `null` en dev, repo sin releases (404), rate limit, fallo de red,
     * parse inválido, sin asset MSI o versión no mayor.
     */
    public static Info check(String current) {
        if (isDev(current)) {
            return null;
        }
        Info info;
        try {
            info = latest();
        } catch (Exception e) {
            return null;
        }
        if (info == null || info.version() == null || info.version().isEmpty()
            || info.downloadUrl() == null) {
            return null;
        }
        Semver.Version latest = Semver.coerce(info.version());
        Semver.Version local = Semver.coerce(current);
        if (latest == null || local == null) {
            return null;
        }
        return latest.compareTo(local) > 0 ? info : null;
    }

    public static Info latest() {
        String body = Http.get("https://api.github.com/repos/ImSanty/islauncher/releases/latest");
        JsonObject release = JsonParser.parseString(body).getAsJsonObject();
        String tag = release.has("tag_name") ? release.get("tag_name").getAsString().replaceAll("^v", "") : null;
        String url = null;
        if (release.has("assets") && release.get("assets").isJsonArray()) {
            for (JsonElement element : release.getAsJsonArray("assets")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject asset = element.getAsJsonObject();
                String name = asset.has("name") ? asset.get("name").getAsString().toLowerCase() : "";
                if (name.endsWith(".msi") && name.contains("win")) {
                    url = asset.get("browser_download_url").getAsString();
                    break;
                }
            }
        }
        return new Info(tag, url);
    }

    /**
     * Descarga el MSI con progreso real (bytes leídos, total) y arranca
     * `msiexec /i /passive` (equivalente al `quitAndInstall` del original).
     */
    public static void downloadAndInstall(String url, BiConsumer<Long, Long> progress) throws Exception {
        Path dest = Files.createTempFile("voxelite-update", ".msi");
        HttpResponse<InputStream> r = CLIENT.send(
            HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(10)).GET().build(),
            HttpResponse.BodyHandlers.ofInputStream());
        if (r.statusCode() != 200) {
            throw new Http.HttpException("HTTP " + r.statusCode());
        }
        long total = r.headers().firstValue("content-length").map(Long::parseLong).orElse(0L);
        try (InputStream in = r.body(); var out = Files.newOutputStream(dest)) {
            byte[] buf = new byte[64 * 1024];
            long read = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                read += n;
                progress.accept(read, total);
            }
        }
        Path log = dest.resolveSibling(dest.getFileName() + ".log");
        Process process = new ProcessBuilder("cmd", "/c", "msiexec", "/i", dest.toString(),
            "/passive", "/norestart", "/L*v", log.toString()).start();
        process.waitFor();
    }
}
