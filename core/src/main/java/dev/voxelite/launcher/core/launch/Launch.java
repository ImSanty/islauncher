package dev.voxelite.launcher.core.launch;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonObject;

import dev.voxelite.launcher.core.auth.AuthUser;
import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;
import dev.voxelite.launcher.core.launch.MinecraftModels.VersionJson;
import dev.voxelite.launcher.core.net.Http;

/**
 * `Launch.js` (T3.10/T3.11): `launch(opt)` normaliza y arranca `start()`;
 * `DownloadGame` corre la pipeline completa (version json → libraries/logging/
 * assetsOthers/assets/java → `checkBundle` → `Downloader` → loader habilitado →
 * `checkFiles` → natives → copyAssets) y el spawn del java con args
 * `[jvm, classpath, loader.jvm, mainClass, game, loader.game]`, cwd = logs.
 * Los logs de arranque se enmascaran (tokens → `????????`, recorte de
 * `<path>/`) y el cierre emite `close(exitCode)` (contrato CLAUDE.md; el
 * original emite la cadena `'Minecraft closed'`). `download{start,end}` los
 * emite el `Downloader` por archivo. El `java.on('progress')` del original sí
 * tiene espejo (L5: relay en el Downloader del JavaResolver); el
 * `java.on('extract')` no — `ZipUtil.extractArchive` no emite eventos.
 */
public final class Launch {

    private record DownloadData(VersionJson json, JsonObject loaderJson, String version, String javaPath) {}

    private final VersionResolver.Getter getter;
    private final LaunchListener listener;

    /** Proceso del juego en ejecución; lo destruye {@link #closeGame()} (stop). */
    private volatile Process gameProcess;

    /** Detiene el proceso del juego; el `waitFor` de start() termina y emite
     *  close(exitCode) como en cualquier cierre normal. */
    public void closeGame() {
        Process p = gameProcess;
        if (p != null) {
            p.destroy();
        }
    }

    public Launch(LaunchListener listener) {
        this(Http::get, listener);
    }

    public Launch(VersionResolver.Getter getter, LaunchListener listener) {
        this.getter = getter;
        this.listener = listener;
    }

    /** `Launch(opt)`: `normalize()`, `Authenticator not found` y `start()`. */
    public void launch(LaunchOptions options) {
        options.normalize();
        if (options.authenticator == null) {
            listener.error("Authenticator not found");
            return;
        }
        start(options);
    }

    private void start(LaunchOptions options) {
        DownloadData data;
        try {
            data = downloadGame(options);
        } catch (Exception e) {
            listener.error(Utils.errMsg(e)); // L2: mensaje nunca null
            return;
        }
        if (data == null) {
            return; // el error ya se emitió en DownloadGame
        }
        Arguments.Result args = new Arguments(options).getArguments(data.json(), data.loaderJson());
        Loader loader = new Loader(options, getter, new Downloader(), new LoaderListener() {
        });
        Loader.LoaderArgs loaderArgs = loader.GetArguments(data.loaderJson(), data.version());

        List<String> full = new ArrayList<>();
        full.addAll(args.jvm());
        full.addAll(args.classpath());
        full.addAll(loaderArgs.jvm());
        full.add(args.mainClass());
        full.addAll(args.game());
        full.addAll(loaderArgs.game());

        String java = options.java.path() != null ? options.java.path() : data.javaPath();
        String logs = options.logsPath();
        try {
            Files.createDirectories(Path.of(logs));
        } catch (Exception e) {
            listener.error(Utils.errMsg(e)); // L2: mensaje nunca null
            return;
        }

        listener.data("Launching with arguments " + mask(String.join(" ", full), options));

        List<String> command = new ArrayList<>();
        command.add(java);
        command.addAll(full);
        try {
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.directory(Path.of(logs).toFile());
            pb.environment().putAll(options.env);
            Process process = pb.start();
            gameProcess = process;
            Thread out = streamReader(process.getInputStream(), "minecraft-stdout");
            Thread err = streamReader(process.getErrorStream(), "minecraft-stderr");
            out.start();
            err.start();
            int code = process.waitFor();
            // L3: join stdout/stderr antes de close() — Node emite 'close'
            // cuando los streams stdio terminaron (no 'exit'); sin el join las
            // últimas líneas de log quedaban en la pipe y la UI recibía close
            // antes que el data final.
            out.join();
            err.join();
            listener.close(code);
        } catch (Exception e) {
            listener.error(Utils.errMsg(e)); // L2: mensaje nunca null
        }
    }

    /** Enmask de `argumentsLogs`: tokens → `????????`, recorte de `<path>/`. */
    private static String mask(String joined, LaunchOptions options) {
        String out = joined;
        AuthUser a = options.authenticator;
        if (a.accessToken() != null) {
            out = out.replace(a.accessToken(), "????????");
        }
        if (a.clientToken() != null) {
            out = out.replace(a.clientToken(), "????????");
        }
        if (a.uuid() != null) {
            out = out.replace(a.uuid(), "????????");
        }
        if (a.xboxAccount() != null && a.xboxAccount().has("xuid")) {
            out = out.replace(a.xboxAccount().get("xuid").getAsString(), "????????");
        }
        return out.replace(options.path + "/", "");
    }

    private Thread streamReader(java.io.InputStream stream, String name) {
        Thread t = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    listener.data(line);
                }
            } catch (Exception e) {
                // stream cerrado
            }
        }, name);
        t.setDaemon(true);
        return t;
    }

    /** `DownloadGame`: pipeline completa; null si hubo error (ya emitido). */
    private DownloadData downloadGame(LaunchOptions options) throws Exception {
        JsonObject loaderJson = null;
        VersionResolver.Result r = new VersionResolver(options, getter).get();
        if (r instanceof VersionResolver.Err err) {
            listener.error(err.message());
            return null;
        }
        VersionResolver.Ok ok = (VersionResolver.Ok) r;
        VersionJson json = ok.json();
        String version = ok.version();

        List<DownloadFile> gameLibraries;
        List<DownloadFile> gameLogging;
        List<DownloadFile> gameAssetsOther;
        List<DownloadFile> gameAssets;
        JavaResolver.JavaFiles gameJava;
        Libraries libraries = new Libraries(options, getter);
        try {
            gameLibraries = libraries.getLibraries(json);
            gameLogging = libraries.getLogging();
            gameAssetsOther = libraries.getAssetsOthers(options.url);
            gameAssets = new Assets(options, getter).getAssets(json);
        } catch (Exception e) {
            listener.error(Utils.errMsg(e)); // L2: mensaje nunca null
            return null;
        }

        if (options.java.path() != null) {
            gameJava = new JavaResolver.JavaFiles(List.of(), options.java.path(), false, null);
        } else {
            // L5: el original relayeaba el 'progress' del JavaDownloader
            // (Minecraft-Java.js:198-200 → Launch.js:137-139); con el
            // listener no-op, la descarga del runtime Java (zip Zulu ~200 MB
            // en el fallback) corría sin feedback en la UI.
            Downloader javaDownloader = new Downloader();
            javaDownloader.setListener(new Downloader.Listener() {
                @Override
                public void progress(long downloaded, long size, String element) {
                    listener.progress(downloaded, size, element);
                }

                @Override
                public void speed(double bytesPerSecond) {
                }

                @Override
                public void estimated(double secondsRemaining) {
                }

                @Override
                public void error(String message) {
                }
            });
            gameJava = new JavaResolver(options, getter, javaDownloader).getJavaFiles(json);
        }
        if (gameJava.error()) {
            listener.error(gameJava.message());
            return null;
        }

        Bundle bundle = new Bundle(options);
        bundle.setListener(new Bundle.Listener() {
            @Override
            public void check(long checked, long total, String element) {
                listener.check(checked, total, element);
            }

            @Override
            public void verified(DownloadFile file) {
                listener.verified(file);
            }
        });

        List<DownloadFile> all = new ArrayList<>();
        all.addAll(gameLibraries);
        all.addAll(gameLogging);
        all.addAll(gameAssetsOther);
        all.addAll(gameAssets);
        all.addAll(gameJava.files());
        // PLAN-INSTANCES 2.1: assets locales (mods/config/...) entran al bundle;
        // ya existen en disco y no traen hash → checkBundle los saltea sin descargar.
        all.addAll(options.localAssets);

        List<DownloadFile> filesList = bundle.checkBundle(all);
        if (!filesList.isEmpty()) {
            Downloader downloader = new Downloader();
            downloader.setListener(new Downloader.Listener() {
                @Override
                public void progress(long downloaded, long size, String element) {
                    listener.progress(downloaded, size, element);
                }

                @Override
                public void speed(double bytesPerSecond) {
                    listener.speed(bytesPerSecond);
                }

                @Override
                public void estimated(double seconds) {
                    listener.estimated(seconds);
                }

                @Override
                public void error(String message) {
                    listener.error(message);
                }

                @Override
                public void start(DownloadFile file) {
                    listener.download("start", file);
                }

                @Override
                public void end(DownloadFile file) {
                    listener.download("end", file);
                }
            });
            long totsize = bundle.getTotalSize(filesList);
            downloader.downloadFileMultiple(filesList, totsize, options.downloadFileMultiple,
                options.timeout);
        }

        // el checkBundle del original mutaba los items a rutas absolutas; el port
        // resuelve las listas antes de natives/checkFiles (Bundle los recibe full)
        List<DownloadFile> resolvedLibraries = resolve(gameLibraries, options);
        List<DownloadFile> resolvedAssetsOther = resolve(gameAssetsOther, options);
        List<DownloadFile> resolvedAssets = resolve(gameAssets, options);
        List<DownloadFile> resolvedJavaFiles = resolve(gameJava.files(), options);

        if (options.loader.enable()) {
            // L1: `error()` se omite a propósito — el canal unificado de errores
            // del loader es InstallRes.error/excepción y se emite UNA sola vez
            // abajo (reenviarlo duplicaría el mensaje en la UI). El original
            // tampoco reenviaba 'error' desde el loader: emit sin listener →
            // throw → reject → install aborta.
            Loader loader = new Loader(options, getter, new Downloader(), new LoaderListener() {
                @Override
                public void extract(String element) {
                    listener.extract(element);
                }

                @Override
                public void progress(long progress, long size, String element) {
                    listener.progress(progress, size, element);
                }

                @Override
                public void check(long progress, long size, String element) {
                    listener.check(progress, size, element);
                }

                @Override
                public void patch(String data) {
                    listener.patch(data);
                }
            });
            String loaderJava = options.java.path() != null ? options.java.path() : gameJava.path();
            LoaderInstaller.InstallRes res = loader.GetLoader(version, loaderJava);
            if (res.error() != null || res.json() == null) {
                // L2: ni (error, json) null pueden colar — un loader roto NUNCA
                // lanza vanilla en su lugar (verify del plan de reparación).
                listener.error(res.error() != null ? res.error() : Utils.UNKNOWN_ERROR);
                return null;
            }
            loaderJson = res.json();
        }

        if (options.verify) {
            List<DownloadFile> verifyList = new ArrayList<>();
            verifyList.addAll(resolvedLibraries);
            verifyList.addAll(resolvedAssetsOther);
            verifyList.addAll(resolvedAssets);
            verifyList.addAll(resolvedJavaFiles);
            // PLAN-INSTANCES 2.4: los assets locales se listan en verifyList para
            // que checkFiles no borre los mods de la instancia local.
            verifyList.addAll(resolve(options.localAssets, options));
            bundle.checkFiles(verifyList);
        }

        // `libraries` ya tiene json seteado por getLibraries (json.id para natives())
        List<String> natives = libraries.natives(resolvedLibraries);
        json.setNativesList(!natives.isEmpty());

        if (Utils.isold(json.assets)) {
            new Assets(options, getter).copyAssets(json);
        }

        return new DownloadData(json, loaderJson, version, gameJava.path());
    }

    /** `path.resolve(options.path, file.path)` del original (con folder). */
    private static List<DownloadFile> resolve(List<DownloadFile> files, LaunchOptions options) {
        List<DownloadFile> out = new ArrayList<>();
        for (DownloadFile f : files) {
            if (f.path() == null) {
                out.add(f);
                continue;
            }
            String full = Path.of(options.path, f.path()).toString().replace('\\', '/');
            out.add(f.withPath(full, full.substring(0, full.lastIndexOf('/'))));
        }
        return out;
    }
}
