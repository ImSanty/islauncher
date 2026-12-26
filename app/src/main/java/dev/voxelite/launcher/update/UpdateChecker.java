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
     * Descarga el MSI con progreso real (bytes leídos, total) y lanza el
     * instalador DESACOPLADO (equivalente al `quitAndInstall` del original):
     * un powershell espera a que este proceso PID termine y recién ahí corre
     * `msiexec /i /passive`, y relanza la versión nueva si el install terminó
     * con éxito (paridad `runAfterFinish:true` del NSIS original); el log de
     * msiexec es persistente (`%TEMP%\voxelite-update.log`) para diagnóstico.
     * El MSI NO puede correr con la JVM viva:
     * sostiene locks de sus archivos (app.jar/runtime en %LOCALAPPDATA%) y el
     * upgrade desinstala la vieja pero falla al instalar la nueva (bug
     * confirmado en la prueba de update del usuario, 2026-12-19).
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
        // Log PERSISTENTE (nombre fijo, se sobreescribe por update): el cleanup
        // anterior lo borraba al terminar → un fallo de relanzado no se podía
        // diagnosticar (pasó con el relanzado 2026-12-19). El .msi sí se limpia.
        Path log = Path.of(System.getenv("TEMP"), "voxelite-update.log");
        // BUG fix 2026-12-19 (prueba de update del usuario): el código viejo
        // corría msiexec EN PROCESO y lo esperaba — la JVM del launcher vivía
        // con sus archivos locked mientras el upgrade MSI corría → desinstalaba
        // la versión vieja pero Fallaba al instalar la nueva, y el reintento
        // manual quedaba bloqueado por "una instancia en segundo plano". El
        // original quitAndInstall sale primero y lanza el instalador desacoplado.
        // Flujo nuevo: powershell desacoplado espera a que NUESTRO PID termine
        // (guarda de 60s por si el exit se demora), corre msiexec y limpia los
        // temporales; el splash sale apenas lo lanza (System.exit inmediato).
        // `-Command` (no un .ps1 en disco): los args viajan como wide strings de
        // CreateProcess → el `ü` del path de %TEMP% (SantiAgüero) no se
        // re-parsea en codepage OEM (misma razón que X4, sin wrapper cmd).
        // `-WindowStyle Hidden`: el launcher no tiene consola; sin esto,
        // powershell parpadea una consola visible durante el update.
        long pid = ProcessHandle.current().pid();
        // Relanzado tras instalar (pedido del usuario 2026-12-19; paridad con
        // `runAfterFinish:true` del NSIS original — resuelve la desviación de
        // T6.3). FIX 2026-12-19 (prueba del usuario: el relanzado NO ocurrió):
        // en el app-image instalado el proceso JVM es HIJO del stub — el exe
        // VoxeliteLauncher.exe spawnea runtime\bin\java.exe como child, así
        // que command() del proceso actual es el java.exe INTERNO y relanzarlo
        // sin args no abre nada. El exe correcto es el del proceso PADRE (el
        // stub); fallback: derivar el stub del path de java.exe (runtime\bin →
        // raíz del app); fallback: directorio per-user default. Solo se relanza
        // si msiexec terminó con éxito (exit 0).
        String exe = launcherExe();
        String cmd = "$p=Get-Process -Id " + pid + " -ErrorAction SilentlyContinue;"
            + "$w=0;while($p -and $w -lt 120){Start-Sleep -Milliseconds 500;$w++;"
            + "$p=Get-Process -Id " + pid + " -ErrorAction SilentlyContinue};"
            + "Start-Sleep -Seconds 2;"
            + "$r=Start-Process msiexec.exe -ArgumentList '/i','" + dest + "','/passive','/norestart','/L*v','"
            + log + "' -PassThru -Wait;"
            + "if($r.ExitCode -eq 0){Start-Process '" + exe + "';}"
            + "Remove-Item -Force '" + dest + "' -ErrorAction SilentlyContinue";
        new ProcessBuilder("powershell.exe", "-NoProfile", "-WindowStyle", "Hidden", "-Command", cmd).start();
    }

    /** Stub exe del launcher: el proceso padre (el exe spawnea java.exe como
     *  child), derivado del path de java.exe (runtime\bin → raiz del app) o el
     *  default per-user. Lo usan el relanzado post-install y el reinicio manual
     *  de la card "Acerca de esta app" (pedido usuario 2026-12-26). */
    public static String launcherExe() {
        java.util.Optional<String> parentCmd = ProcessHandle.current().parent()
            .flatMap(h -> h.info().command());
        if (parentCmd.isPresent() && parentCmd.get().endsWith("VoxeliteLauncher.exe")) {
            return parentCmd.get();
        }
        java.util.Optional<String> cmd = ProcessHandle.current().info().command();
        if (cmd.isPresent()) {
            Path p = Path.of(cmd.get());
            if (p.getParent() != null && p.getParent().getParent() != null) {
                return p.getParent().getParent().resolve("VoxeliteLauncher.exe").toString();
            }
        }
        return System.getenv("LOCALAPPDATA") + "\\VoxeliteLauncher\\VoxeliteLauncher.exe";
    }
}
