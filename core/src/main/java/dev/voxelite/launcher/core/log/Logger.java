package dev.voxelite.launcher.core.log;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;

/**
 * Logger facade (T1.9): niveles + colores ANSI, prefijo `[name]:` como el
 * logger del original, y hook `setSink` para redirigir a la consola UI (Fase 4).
 * El color CSS del original se aproxima con ANSI 24-bit (#hex) o nombres.
 */
public class Logger {

    public enum Level { LOG, INFO, WARN, DEBUG, ERROR }

    public interface LogSink {
        void accept(Level level, String name, String message);
    }

    private static final List<LogSink> SINKS = new CopyOnWriteArrayList<>();

    static {
        SINKS.add((level, name, message) -> System.out.println("[" + name + "]: " + message));
    }

    private final String name;
    private final String ansi;

    public Logger(String name, String color) {
        this.name = name;
        this.ansi = cssToAnsi(color);
    }

    public static void addSink(LogSink sink) {
        SINKS.add(sink);
    }

    /** Reemplaza los sinks (UI); devuelve los anteriores para restaurar. */
    public static List<LogSink> setSinks(LogSink sink) {
        List<LogSink> previous = new java.util.ArrayList<>(SINKS);
        SINKS.clear();
        SINKS.add(sink);
        return previous;
    }

    public static void setSink(LogSink sink) {
        SINKS.clear();
        SINKS.add(sink);
    }

    public void log(String message) {
        emit(Level.LOG, message);
    }

    public void info(String message) {
        emit(Level.INFO, message);
    }

    public void warn(String message) {
        emit(Level.WARN, message);
    }

    public void debug(String message) {
        emit(Level.DEBUG, message);
    }

    public void error(String message) {
        emit(Level.ERROR, message);
    }

    private void emit(Level level, String message) {
        for (LogSink sink : SINKS) {
            sink.accept(level, name, message);
        }
        // salida consola con ANSI (además del sink)
        System.out.println(ansi + "[" + name + "]: " + message + "\u001b[0m");
    }

    /** CSS color → ANSI: #hex → 38;2;r;g;b; nombres conocidos; default reset. */
    static String cssToAnsi(String css) {
        if (css == null) {
            return "\u001b[0m";
        }
        String c = css.trim();
        if (c.startsWith("#")) {
            try {
                String hex = c.substring(1);
                if (hex.length() >= 6) {
                    int r = Integer.parseInt(hex.substring(0, 2), 16);
                    int g = Integer.parseInt(hex.substring(2, 4), 16);
                    int b = Integer.parseInt(hex.substring(4, 6), 16);
                    return "\u001b[38;2;" + r + ";" + g + ";" + b + "m";
                }
            } catch (NumberFormatException e) {
                return "\u001b[0m";
            }
            return "\u001b[0m";
        }
        switch (c.toLowerCase()) {
            case "red":
                return "\u001b[31m";
            case "green":
                return "\u001b[32m";
            case "yellow":
            case "orange":
                return "\u001b[33m";
            case "blue":
                return "\u001b[34m";
            case "magenta":
            case "purple":
                return "\u001b[35m";
            case "cyan":
                return "\u001b[36m";
            default:
                return "\u001b[0m";
        }
    }
}
