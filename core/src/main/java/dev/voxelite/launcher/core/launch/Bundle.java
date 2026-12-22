package dev.voxelite.launcher.core.launch;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;

/**
 * `Minecraft-Bundle.js` (T3.3/T3.5): `checkBundle` (fast pass + hash en paralelo,
 * `check(progress,size,element)`), `getTotalSize` y `checkFiles` (borra lo que
 * no está en el bundle, respetando `ignored` y `loader`/`runtime`).
 */
public final class Bundle {

    public interface Listener {
        void check(long checked, long total, String element);

        /** Archivo verificado ok (fast pass sin hash o hash coincidente). */
        default void verified(DownloadFile file) {
        }
    }

    /** `CHECK_CONCURRENCY` del original. */
    private static final int CHECK_CONCURRENCY = 64;

    private final LaunchOptions options;
    private Listener listener = (checked, total, element) -> {
    };

    public Bundle(LaunchOptions options) {
        this.options = options;
    }

    public void setListener(Listener l) {
        listener = l;
    }

    /** El listener se llama desde el pool de hashing → emisión serializada. */
    private synchronized void emitCheck(long checked, long total, String element) {
        listener.check(checked, total, element);
    }

    public List<DownloadFile> checkBundle(List<DownloadFile> bundle) throws Exception {
        List<DownloadFile> toDownload = Collections.synchronizedList(new ArrayList<>());
        List<DownloadFile> toHash = new ArrayList<>();
        String replaceName = options.replaceName();
        Set<String> ignoredSet = new HashSet<>(options.ignored);

        // Phase 1: fast pass (paths, CFILE, size checks)
        for (DownloadFile file : bundle) {
            if (file.path() == null) {
                continue;
            }
            String path = Path.of(options.path, file.path()).toString().replace('\\', '/');
            String folder = path.substring(0, path.lastIndexOf('/'));
            DownloadFile f = file.withPath(path, folder);

            if ("CFILE".equals(f.type())) {
                Files.createDirectories(Path.of(folder));
                Files.writeString(Path.of(path), f.content() != null ? f.content() : "");
                continue;
            }

            Path p = Path.of(path);
            if (!Files.exists(p)) {
                toDownload.add(f);
                continue;
            }
            String relativePath = path.replace(replaceName, "");
            if (ignoredSet.contains(relativePath)) {
                continue;
            }
            if (f.sha1() != null) {
                if (f.size() != null && Files.size(p) != f.size()) {
                    toDownload.add(f);
                } else {
                    toHash.add(f);
                }
            } else {
                listener.verified(f);
            }
        }

        // Phase 2: hash verification en batches
        if (!toHash.isEmpty()) {
            int total = toHash.size();
            AtomicInteger checked = new AtomicInteger();
            AtomicInteger idx = new AtomicInteger();
            ExecutorService pool = Executors.newFixedThreadPool(Math.min(CHECK_CONCURRENCY, total));
            for (int i = 0; i < Math.min(CHECK_CONCURRENCY, total); i++) {
                pool.submit(() -> {
                    while (true) {
                        int i2 = idx.getAndIncrement();
                        if (i2 >= total) {
                            return;
                        }
                        DownloadFile f = toHash.get(i2);
                        try {
                            String localHash = Utils.getFileHash(Path.of(f.path()));
                            if (!localHash.equals(f.sha1())) {
                                toDownload.add(f);
                            } else {
                                listener.verified(f);
                            }
                        } catch (Exception e) {
                            toDownload.add(f);
                        }
                        long c = checked.incrementAndGet();
                        emitCheck(c, total, "Checking files");
                    }
                });
            }
            pool.shutdown();
            // L8: el original esperaba a `Promise.all` SIN límite — el boolean
            // de awaitTermination se ignoraba y, si expiraba (10 min) o había
            // interrupt, el método volvía mientras los workers aún mutaban
            // toDownload (pool leak + ConcurrentModification). Se espera hasta
            // la terminación real; si hay interrupt, se cancela el pool y se
            // propaga restaurando el flag de interrupt.
            try {
                while (!pool.awaitTermination(10, TimeUnit.MINUTES)) {
                    // reintentar: 10 min por iteración, sin tope (paridad Promise.all)
                }
            } catch (InterruptedException e) {
                pool.shutdownNow();
                Thread.currentThread().interrupt();
                throw e;
            }
        }
        return toDownload;
    }

    public long getTotalSize(List<DownloadFile> bundle) {
        long totalSize = 0;
        for (DownloadFile file : bundle) {
            if (file.size() != null) {
                totalSize += file.size();
            }
        }
        return totalSize;
    }

    /** `checkFiles`: borra archivos vacíos/directories no listados en el bundle. */
    public void checkFiles(List<DownloadFile> bundle) throws IOException {
        String instancePath = "";
        if (options.instance != null) {
            Path instances = Path.of(options.path, "instances");
            if (!Files.exists(instances)) {
                Files.createDirectories(instances);
            }
            instancePath = "/instances/" + options.instance;
        }

        List<String> allFiles = options.instance != null
            ? getFiles(options.path + instancePath)
            : getFiles(options.path);

        List<String> ignoredFiles = new ArrayList<>();
        ignoredFiles.addAll(getFiles(options.path + "/loader"));
        ignoredFiles.addAll(getFiles(options.path + "/runtime"));

        for (String ignoredPath : options.ignored) {
            String full = options.path + instancePath + "/" + ignoredPath;
            Path p = Path.of(full);
            if (Files.exists(p)) {
                if (Files.isDirectory(p)) {
                    ignoredFiles.addAll(getFiles(full));
                } else {
                    ignoredFiles.add(full);
                }
            }
        }
        for (DownloadFile file : bundle) {
            ignoredFiles.add(file.path());
        }

        List<String> filesToDelete = allFiles.stream().filter(f -> !ignoredFiles.contains(f)).toList();
        for (String filePath : filesToDelete) {
            try {
                Path p = Path.of(filePath);
                if (Files.isDirectory(p)) {
                    deleteRecursively(p);
                } else {
                    Files.delete(p);
                    String currentDir = parentOf(filePath);
                    while (true) {
                        if (currentDir.equals(options.path)) {
                            break;
                        }
                        try (var stream = Files.list(Path.of(currentDir))) {
                            if (stream.findAny().isEmpty()) {
                                Files.delete(Path.of(currentDir));
                            }
                        } catch (IOException e) {
                            break;
                        }
                        currentDir = parentOf(currentDir);
                    }
                }
            } catch (IOException e) {
                continue;
            }
        }
    }

    private static String parentOf(String path) {
        int i = path.lastIndexOf('/');
        return i < 0 ? "" : path.substring(0, i);
    }

    private static void deleteRecursively(Path dir) throws IOException {
        try (var walk = Files.walk(dir)) {
            walk.sorted(java.util.Collections.reverseOrder()).forEach(p -> {
                try {
                    Files.delete(p);
                } catch (IOException e) {
                    // file locked → skip (original `catch continue`)
                }
            });
        }
    }

    /** `getFiles`: todas las rutas bajo `dirPath` (incluye dirs vacías). */
    public List<String> getFiles(String dirPath) {
        List<String> collected = new ArrayList<>();
        Path dir = Path.of(dirPath);
        if (Files.exists(dir)) {
            List<Path> entries;
            try (var stream = Files.list(dir)) {
                entries = stream.toList();
            } catch (IOException e) {
                entries = List.of();
            }
            if (entries.isEmpty()) {
                collected.add(dirPath);
            }
            for (Path entry : entries) {
                String full = dirPath + "/" + entry.getFileName();
                if (Files.isDirectory(entry)) {
                    getFiles(full, collected);
                } else {
                    collected.add(full);
                }
            }
        }
        return collected;
    }

    private void getFiles(String dirPath, List<String> collected) {
        collected.addAll(getFiles(dirPath));
    }
}
