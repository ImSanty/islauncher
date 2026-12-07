package dev.voxelite.launcher.core.launch;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;

/**
 * `Downloader.js` (T3.3): worker pool con `downloadFileMultiple(files, size,
 * limit, timeout)`. Archivos &lt;1MB se escriben como buffer único; los grandes
 * van streaming a disco. `progress` throttled (50ms), `speed`/`estimated` cada
 * 500ms, `error` por archivo, progreso final forzado con `element=null`.
 */
public final class Downloader {

    public interface Listener {
        void progress(long downloaded, long size, String element);

        void speed(double bytesPerSecond);

        void estimated(double secondsRemaining);

        void error(String message);

        /** `download('start', file)` del contrato CLAUDE.md (canal UI del launcher). */
        default void start(DownloadFile file) {
        }

        /** `download('end', file)` tras escribir el archivo completo. */
        default void end(DownloadFile file) {
        }
    }

    /** `SMALL_FILE_THRESHOLD` del original (1 MB). */
    private static final long SMALL_FILE_THRESHOLD = 1024 * 1024;
    /** `PROGRESS_THROTTLE_MS` del original. */
    private static final long PROGRESS_THROTTLE_MS = 50;

    private final HttpClient client = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build();
    private final AtomicLong downloaded = new AtomicLong();
    private final AtomicLong lastEmit = new AtomicLong();

    private Listener listener = new Listener() {
        @Override
        public void progress(long downloaded, long size, String element) {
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
    };

    public void setListener(Listener l) {
        listener = l;
    }

    /**
     * `downloadFile(url, dirPath, fileName)`: stream a disco,
     * `progress(downloaded, totalSize)`. L4: el `timeout` (ms) viene de
     * `options.timeout` — el original usaba fetch SIN timeout; el hardcode
     * de 15 s reventaba el JRE de Zulu (~200 MB) y los installers de
     * Forge/NeoForge en mirrors lentos (TTFB > 15 s → error críptico).
     */
    public void downloadFile(String url, String dirPath, String fileName, long timeout) throws Exception {
        Path dir = Path.of(dirPath);
        Files.createDirectories(dir);
        Path filePath = dir.resolve(fileName);
        HttpResponse<InputStream> response = client.send(
            HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMillis(timeout)).GET().build(),
            HttpResponse.BodyHandlers.ofInputStream());
        String contentLength = response.headers().firstValue("content-length").orElse(null);
        long totalSize = contentLength != null ? Long.parseLong(contentLength) : 0;
        long downloaded = 0;
        try (InputStream body = response.body(); OutputStream writer = Files.newOutputStream(filePath)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = body.read(buf)) > 0) {
                downloaded += n;
                listener.progress(downloaded, totalSize, null);
                writer.write(buf, 0, n);
            }
        } catch (Exception e) {
            Files.deleteIfExists(filePath);
            listener.error(Utils.errMsg(e)); // L2: mensaje nunca null
            throw e;
        }
    }

    /**
     * `downloadFileMultiple(files, size, limit, timeout)`: dirs pre-creadas en
     * un solo pass; pool de `limit` workers que consume la cola; `progress`
     * throttled; `speed`/`estimated` cada 500ms; por error se borra el parcial
     * y se emite `error`. Al terminar, `progress(..., null)` forzado.
     */
    public void downloadFileMultiple(List<DownloadFile> files, long size, int limit, long timeout)
        throws Exception {
        if (files.isEmpty()) {
            return;
        }
        if (limit > files.size()) {
            limit = files.size();
        }

        List<String> dirs = new ArrayList<>(new LinkedHashSet<>(
            files.stream().map(DownloadFile::folder).filter(f -> f != null).toList()));
        for (String dir : dirs) {
            Files.createDirectories(Path.of(dir));
        }

        downloaded.set(0);
        lastEmit.set(0);
        AtomicInteger queued = new AtomicInteger();

        java.util.concurrent.ScheduledExecutorService timer =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "downloader-speed");
                t.setDaemon(true);
                return t;
            });
        List<Double> speeds = new ArrayList<>();
        long[] speedStart = { System.currentTimeMillis() };
        long[] speedBefore = { 0 };
        timer.scheduleAtFixedRate(() -> {
            // L6: el original (JS single-thread) serializaba speed/estimated
            // con el resto de eventos del listener; el tick entero va bajo el
            // mismo lock que los emit* para que no se intercalen.
            synchronized (Downloader.this) {
                double elapsed = (System.currentTimeMillis() - speedStart[0]) / 1000.0;
                double chunk = downloaded.get() - speedBefore[0];
                if (speeds.size() >= 5) {
                    speeds.remove(0);
                }
                speeds.add(chunk / elapsed);
                double avg = speeds.stream().mapToDouble(Double::doubleValue).sum() / speeds.size();
                listener.speed(avg);
                listener.estimated((size - downloaded.get()) / avg);
                speedStart[0] = System.currentTimeMillis();
                speedBefore[0] = downloaded.get();
            }
        }, 500, 500, java.util.concurrent.TimeUnit.MILLISECONDS);

        Runnable worker = () -> {
            while (true) {
                int i = queued.getAndIncrement();
                if (i >= files.size()) {
                    return;
                }
                DownloadFile file = files.get(i);
                Path target = Path.of(file.path());
                emitStart(file);
                try {
                    Files.createDirectories(target.getParent());
                    HttpRequest req = HttpRequest.newBuilder(URI.create(file.url()))
                        .timeout(Duration.ofMillis(timeout)).GET().build();
                    if (file.size() == null || file.size() < SMALL_FILE_THRESHOLD) {
                        byte[] buffer = client.send(req, HttpResponse.BodyHandlers.ofByteArray()).body();
                        Files.write(target, buffer);
                        downloaded.addAndGet(buffer.length);
                        emitProgress(file.type(), size, false);
                    } else {
                        try (InputStream body = client.send(req,
                            HttpResponse.BodyHandlers.ofInputStream()).body();
                            OutputStream writer = Files.newOutputStream(target)) {
                            byte[] buf = new byte[8192];
                            int n;
                            while ((n = body.read(buf)) > 0) {
                                downloaded.addAndGet(n);
                                emitProgress(file.type(), size, false);
                                writer.write(buf, 0, n);
                            }
                        }
                    }
                    emitEnd(file);
                } catch (Exception e) {
                    try {
                        Files.deleteIfExists(target);
                    } catch (IOException ignored) {
                        // el original ignora el unlink fallido
                    }
                    emitError(Utils.errMsg(e)); // L2: mensaje nunca null
                }
            }
        };

        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < limit; i++) {
            Thread t = new Thread(worker, "downloader-worker-" + i);
            t.setDaemon(true);
            workers.add(t);
            t.start();
        }
        for (Thread t : workers) {
            t.join();
        }
        // L6: shutdown()+awaitTermination en vez de shutdownNow() — este no
        // espera el tick en curso y un speed/estimated tardío podía emitirse
        // después del progress final forzado de abajo.
        timer.shutdown();
        try {
            if (!timer.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS)) {
                timer.shutdownNow();
            }
        } catch (InterruptedException e) {
            timer.shutdownNow();
            Thread.currentThread().interrupt();
        }
        emitProgress(null, size, true);
    }

    /** Los workers corren en hilos → emisión serializada del listener. */
    private synchronized void emitError(String message) {
        listener.error(message);
    }

    private synchronized void emitStart(DownloadFile file) {
        listener.start(file);
    }

    private synchronized void emitEnd(DownloadFile file) {
        listener.end(file);
    }

    private synchronized void emitProgress(String type, long size, boolean force) {
        long now = System.currentTimeMillis();
        if (force || now - lastEmit.get() >= PROGRESS_THROTTLE_MS) {
            lastEmit.set(now);
            listener.progress(downloaded.get(), size, type);
        }
    }

    /** `checkURL(url, timeout)`: HEAD; 200 → `{size,status}`, si no null. */
    public record CheckResult(long size, int status) {}

    /** `checkMirror(baseURL, mirrors)`: primer mirror con 200. */
    public record MirrorResult(String url, long size, int status) {}

    public CheckResult checkURL(String url, long timeout) {
        try {
            HttpResponse<Void> res = client.send(
                HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMillis(timeout))
                    .method("HEAD", HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.discarding());
            if (res.statusCode() == 200) {
                String contentLength = res.headers().firstValue("content-length").orElse(null);
                return new CheckResult(contentLength != null ? Long.parseLong(contentLength) : 0, 200);
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    public CheckResult checkURL(String url) {
        return checkURL(url, 10_000);
    }

    public MirrorResult checkMirror(String baseURL, List<String> mirrors) {
        for (String mirror : mirrors) {
            String testURL = mirror + "/" + baseURL;
            CheckResult res = checkURL(testURL);
            if (res != null && res.status() == 200) {
                return new MirrorResult(testURL, res.size(), 200);
            }
        }
        return null;
    }
}
