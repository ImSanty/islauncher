package dev.voxelite.launcher.core.log;

import java.util.ArrayList;
import java.util.List;

/**
 * Logger facade (T1.9): niveles + colores ANSI, prefijo `[name]:` como el
 * logger del original, y hook `setSink` para redirigir a la consola UI (Fase 4).
 * El color CSS del original se aproxima con ANSI 24-bit (#hex) o nombres.
 *
 * X5: un solo canal de salida — la lista de sinks ES el canal único; su
 * miembro por defecto es la consola ANSI. Antes convivían un sink plain
 * estático y un println ANSI incondicional en `emit`: cada mensaje se
 * imprimía DOS veces (plain + ANSI) antes de que la UI reemplazara los
 * sinks, y el println quedaba para siempre después (ruido permanente). El
 * swap ahora es atómico: lista inmutable reemplazada por referencia
 * volatile (antes `clear()+add()` en dos pasos sobre una COW list → un
 * `emit` concurrente podía ver la lista vacía y perder mensajes).
 */
public class Logger {

    public enum Level { LOG, INFO, WARN, DEBUG, ERROR }

    public interface LogSink {
        void accept(Level level, String name, String ansi, String message);
    }

    /** Sink por defecto: consola con el color ANSI del Logger emisor. */
    private static final LogSink CONSOLE_SINK = (level, name, ansi, message) ->
        System.out.println(ansi + "[" + name + "]: " + message + "\u001b[0m");

    /** X5: lista inmutable; toda mutación reemplaza la referencia entera. */
    private static volatile List<LogSink> SINKS = List.of(CONSOLE_SINK);

    private final String name;
    private final String ansi;

    public Logger(String name, String color) {
        this.name = name;
        this.ansi = cssToAnsi(color);
    }

    public static synchronized void addSink(LogSink sink) {
        List<LogSink> next = new ArrayList<>(SINKS);
        next.add(sink);
        SINKS = List.copyOf(next);
    }

    /** Reemplaza los sinks (UI); devuelve los anteriores para restaurar. */
    public static synchronized List<LogSink> setSinks(LogSink sink) {
        List<LogSink> previous = SINKS;
        SINKS = List.of(sink);
        return previous;
    }

    public static synchronized void setSink(LogSink sink) {
        SINKS = List.of(sink);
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
        // X5: una sola lectura del volatile → snapshot consistente; la lista
        // nunca se muta in-place, iterar es seguro sin locks.
        for (LogSink sink : SINKS) {
            sink.accept(level, name, ansi, message);
        }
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