package dev.voxelite.launcher.update;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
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
 * no-fatal: 404, rate limit, red caída o parse roto → `null` (= sin
 * actualización, seguir al gate de config), nunca cierra el launcher.
 * OJO: el check es anónimo — un repo PRIVADO 404ea siempre (el canal de
 * update exige el repo público). Asset (X4, decisión usuario 2026-12-07):
 * `endsWith(".msi") && contains("win")`, con los instaladores renombrados a
 * la convención electron-builder del original: `VoxeliteLauncher-win-x64.msi`
 * (rename post-build en runJpackage, app/build.gradle — jpackage no emite
 * nombres custom). El 'win32' anterior NO tenía paridad: el original nunca
 * filtró assets en Windows (su update es electron-updater;
 * `getLatestReleaseForOS` es solo mac '.dmg' / linux '.appimage') —
 * confundía `process.platform == 'win32'` con filtro de asset.
 */
public final class UpdateChecker {

    public record Info(String version, String downloadUrl) {
    }

    // Batch 3 #37: el cliente compartido de Http (antes un estático idéntico
    // por clase; ahora una sola instancia en todo el launcher).
    private static final HttpClient CLIENT = Http.client();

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
                // X4 (decisión usuario 2026-12-07): assets de release
                // `VoxeliteLauncher-win-x64.msi` (rename en runJpackage;
                // convención electron-builder del original). El 'win32'
                // anterior no tenía paridad: el original nunca filtró assets
                // en Windows (electron-updater; getLatestReleaseForOS solo
                // mac/linux).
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
        // X4: ProcessBuilder directo a msiexec, sin `cmd /c`: el wrapper cmd
        // re-parsea la línea de comandos en codepage OEM y el `ü` del path de
        // %TEMP% (SantiAgüero) se corrompía → path roto. Con args separados
        // Java arma la wide-command-line de CreateProcess sin re-parse.
        Process process = new ProcessBuilder("msiexec", "/i", dest.toString(),
            "/passive", "/norestart", "/L*v", log.toString()).start();
        try {
            // X4: waitFor con timeout — un msiexec colgado no puede bloquear
            // el splash para siempre; al expirar se mata y el caller sigue el
            // arranque (contrato no-fatal del update).
            if (!process.waitFor(10, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                throw new IOException("msiexec timeout tras 10 minutos");
            }
        } finally {
            // X4: cleanup de temporales — antes el .msi y el .log quedaban
            // para siempre en %TEMP%; el cleanup nunca enmascara el resultado.
            for (Path temp : new Path[] { dest, log }) {
                try {
                    Files.deleteIfExists(temp);
                } catch (Exception ignored) {
                    // ej. lock residual tras destroyForcibly; no fatal
                }
            }
        }
    }
}
