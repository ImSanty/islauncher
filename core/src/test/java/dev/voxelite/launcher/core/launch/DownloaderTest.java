package dev.voxelite.launcher.core.launch;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;

/**
 * T3.12: `downloadFileMultiple` con server local (`com.sun.net.httpserver`):
 * pool de workers, small/large, throttle, speed/estimated, timeout → error,
 * `checkURL` HEAD, `checkMirror` primer 200.
 */
class DownloaderTest {

    private static final int SMALL_LEN = 1000;
    private static final int LARGE_CHUNK = 64 * 1024;
    private static final int LARGE_CHUNKS = 32; // 2 MB
    private static final int LARGE_LEN = LARGE_CHUNK * LARGE_CHUNKS;

    private HttpServer server;
    private String base;

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 10);
        byte[] small = new byte[SMALL_LEN];
        java.util.Arrays.fill(small, (byte) 'a');
        byte[] chunk = new byte[LARGE_CHUNK];
        java.util.Arrays.fill(chunk, (byte) 'b');

        server.createContext("/small", ex -> {
            if ("HEAD".equals(ex.getRequestMethod())) {
                ex.sendResponseHeaders(200, -1);
            } else {
                ex.sendResponseHeaders(200, small.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(small);
                }
            }
            ex.close();
        });
        server.createContext("/large", ex -> {
            if ("HEAD".equals(ex.getRequestMethod())) {
                ex.sendResponseHeaders(200, -1);
            } else {
                ex.sendResponseHeaders(200, LARGE_LEN);
                try (OutputStream os = ex.getResponseBody()) {
                    for (int i = 0; i < LARGE_CHUNKS; i++) {
                        os.write(chunk);
                        os.flush();
                        try {
                            Thread.sleep(20);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
            }
            ex.close();
        });
        server.createContext("/notfound", ex -> {
            ex.sendResponseHeaders(404, 0);
            ex.close();
        });
        server.createContext("/bad", ex -> {
            ex.sendResponseHeaders(404, 0);
            ex.close();
        });
        server.createContext("/hang", ex -> {
            try {
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            ex.sendResponseHeaders(200, 0);
            ex.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private static String fwd(Path p) {
        return p.toString().replace('\\', '/');
    }

    /** Listener que registra todos los eventos. */
    private static final class Recorder implements Downloader.Listener {
        final List<long[]> progress = new ArrayList<>();
        final List<String> elements = new ArrayList<>();
        final List<Double> speeds = new ArrayList<>();
        final List<Double> estimates = new ArrayList<>();
        final List<String> errors = new ArrayList<>();

        @Override
        public void progress(long downloaded, long size, String element) {
            progress.add(new long[] { downloaded, size });
            elements.add(element);
        }

        @Override
        public void speed(double bps) {
            speeds.add(bps);
        }

        @Override
        public void estimated(double seconds) {
            estimates.add(seconds);
        }

        @Override
        public void error(String message) {
            errors.add(message);
        }
    }

    private DownloadFile file(String url, String folder, String name, Long size) {
        return new DownloadFile(null, size, folder + "/" + name, "libraries", url, null, folder, name);
    }

    @Test
    void descargaPequenosYGigantesConProgresoFinal(@TempDir Path root) throws Exception {
        String folder = fwd(root);
        Recorder rec = new Recorder();
        Downloader d = new Downloader();
        d.setListener(rec);

        List<DownloadFile> files = List.of(
            file(base + "/small", folder, "s1.bin", (long) SMALL_LEN),
            file(base + "/small", folder, "s2.bin", (long) SMALL_LEN),
            file(base + "/large", folder, "l.bin", (long) LARGE_LEN));
        long total = 2L * SMALL_LEN + LARGE_LEN;

        d.downloadFileMultiple(files, total, 2, 5000);

        assertEquals(SMALL_LEN, Files.size(root.resolve("s1.bin")));
        assertEquals(SMALL_LEN, Files.size(root.resolve("s2.bin")));
        assertEquals(LARGE_LEN, Files.size(root.resolve("l.bin")));
        assertEquals('b', Files.readAllBytes(root.resolve("l.bin"))[0]);

        // progreso final forzado con element null y downloaded == total
        assertEquals(total, rec.progress.get(rec.progress.size() - 1)[0]);
        assertNull(rec.elements.get(rec.elements.size() - 1));
        assertEquals(total, rec.progress.get(rec.progress.size() - 1)[1]);

        // stream del grande dura ~640ms → el timer de 500ms dispara speed/estimated
        assertTrue(rec.speeds.size() >= 1);
        assertTrue(rec.estimates.size() >= 1);
        // última estimación ≈ 0 cuando ya se descargó todo
        assertTrue(rec.estimates.get(rec.estimates.size() - 1) <= 1.0);
        assertTrue(rec.errors.isEmpty());
    }

    @Test
    void timeoutBorraElParcialYEmitError(@TempDir Path root) throws Exception {
        String folder = fwd(root);
        Recorder rec = new Recorder();
        Downloader d = new Downloader();
        d.setListener(rec);

        d.downloadFileMultiple(List.of(file(base + "/hang", folder, "h.bin", null)), 100, 1, 100);

        assertEquals(1, rec.errors.size());
        assertFalse(Files.exists(root.resolve("h.bin")));
    }

    @Test
    void notfoundEscribeArchivoVacioComoElOriginal(@TempDir Path root) throws Exception {
        String folder = fwd(root);
        Recorder rec = new Recorder();
        Downloader d = new Downloader();
        d.setListener(rec);

        d.downloadFileMultiple(List.of(file(base + "/notfound", folder, "n.bin", 10L)), 10, 1, 5000);

        assertTrue(Files.exists(root.resolve("n.bin")));
        assertEquals(0, Files.size(root.resolve("n.bin")));
        assertTrue(rec.errors.isEmpty());
    }

    @Test
    void downloadFileSimpleEscribeYLlenaProgreso(@TempDir Path root) throws Exception {
        Recorder rec = new Recorder();
        Downloader d = new Downloader();
        d.setListener(rec);

        d.downloadFile(base + "/small", fwd(root), "solo.bin", 10_000);

        assertEquals(SMALL_LEN, Files.size(root.resolve("solo.bin")));
        assertEquals(SMALL_LEN, rec.progress.get(rec.progress.size() - 1)[0]);
    }

    @Test
    void tickDeSpeedSeSerializaConProgressYLlegaAntesDelFinal(@TempDir Path root) throws Exception {
        // L6 verify del plan: el tick del timer invocaba speed/estimated
        // fuera del lock de los emit* y shutdownNow() no esperaba el tick en
        // curso (el original JS single-thread serializaba todo). Con el primer
        // progress bloqueado en un latch, el tick de 500 ms corre en medio
        // antes del fix (solapamiento determinista); después el lock lo
        // serializa y el tick termina antes del progress final forzado.
        CountDownLatch firstProgress = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        List<String> events = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger overlap = new AtomicInteger();

        Downloader d = new Downloader();
        d.setListener(new Downloader.Listener() {
            @Override
            public void progress(long downloaded, long size, String element) {
                events.add("progress:" + element);
                if (element != null && firstProgress.getCount() > 0) {
                    firstProgress.countDown();
                    try {
                        release.await(); // sostiene el progress mientras salta el tick
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            }

            @Override
            public void speed(double bytesPerSecond) {
                if (release.getCount() > 0) {
                    overlap.incrementAndGet(); // el progress sigue en vuelo
                }
                events.add("speed");
            }

            @Override
            public void estimated(double seconds) {
                if (release.getCount() > 0) {
                    overlap.incrementAndGet();
                }
                events.add("estimated");
            }

            @Override
            public void error(String message) {
                events.add("error:" + message);
            }
        });

        String folder = fwd(root);
        List<DownloadFile> files = List.of(file(base + "/large", folder, "l.bin", (long) LARGE_LEN));

        Thread dl = new Thread(() -> {
            try {
                d.downloadFileMultiple(files, LARGE_LEN, 1, 5000);
            } catch (Exception e) {
                events.add("exception:" + e.getMessage());
            }
        });
        dl.start();
        assertTrue(firstProgress.await(3, TimeUnit.SECONDS), "el primer progress llega");
        Thread.sleep(700); // deja saltar al menos un tick de 500 ms
        release.countDown();
        dl.join(10_000);
        assertFalse(dl.isAlive(), "downloadFileMultiple termina");

        assertEquals(0, overlap.get(),
            "speed/estimated nunca se emiten mientras hay un progress en vuelo");
        assertEquals("progress:null", events.get(events.size() - 1),
            "el progress final forzado es el último evento (ningún tick tardío)");
        assertTrue(events.stream().noneMatch(e -> e.startsWith("error:")),
            "sin errores: " + events);
    }

    @Test
    void checkUrlYCheckMirror() {
        Downloader d = new Downloader();

        Downloader.CheckResult ok = d.checkURL(base + "/small", 2000);
        assertNotNull(ok);
        assertEquals(200, ok.status());

        assertNull(d.checkURL(base + "/notfound", 2000));

        // primer mirror cae en /bad (404), el segundo responde 200
        Downloader.MirrorResult m = d.checkMirror("small", List.of(base + "/bad", base));
        assertNotNull(m);
        assertEquals(base + "/small", m.url());
        assertEquals(200, m.status());

        assertNull(d.checkMirror("small", List.of(base + "/bad")));
    }
}
