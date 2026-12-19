package dev.voxelite.launcher.core.log;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * T7.6 (Fase 7): log-file en `%APPDATA%/voxelite-launcher/logs` (mejora
 * respecto al original, que no persistía logs). Un archivo por día
 * (`launcher-YYYY-MM-DD.log`), writer buffered compartido (el stdout del
 * juego emite ráfagas) y append con flush por línea (visible en vivo).
 * Best-effort: un fallo de disco NO rompe el log en consola (el sink ANSI
 * sigue independiente).
 */
public final class FileLog {

    private static final AtomicBoolean REGISTERED = new AtomicBoolean();
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final Object LOCK = new Object();
    private static BufferedWriter writer;
    private static Path writerFile;

    /** Registra el sink de archivo UNA vez (idempotente; lo llama LauncherApp). */
    public static void enable() {
        if (REGISTERED.compareAndSet(false, true)) {
            Logger.addSink((level, name, ansi, message) -> append(level, name, message));
        }
    }

    public static void append(Logger.Level level, String name, String message) {
        String line = LocalDateTime.now().format(STAMP) + " [" + level + "] [" + name + "]: "
            + message + System.lineSeparator();
        try {
            Path dir = Path.of(System.getenv("APPDATA"), "voxelite-launcher", "logs");
            Files.createDirectories(dir);
            Path file = dir.resolve("launcher-" + LocalDate.now() + ".log");
            synchronized (LOCK) {
                if (writer == null || !file.equals(writerFile)) {
                    if (writer != null) {
                        writer.close();
                    }
                    writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                    writerFile = file;
                }
                writer.write(line);
                writer.flush();
            }
        } catch (IOException e) {
            // best-effort: sin consola extra (el sink ANSI ya mostró el mensaje)
        }
    }

    private FileLog() {
    }
}