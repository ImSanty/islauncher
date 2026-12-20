package dev.voxelite.launcher.ui;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Buffer de consola compartido (T4.9, T4.7): la UI (`ConsoleWindow`) se
 * attacha con hooks; los eventos de `startGame()` alimentan el buffer
 * independiente de si la ventana está abierta, y la ventana restaura al
 * abrir (log, meta y estado persisten).
 *
 * C6: `state()` lo llaman workers y `metaValue()` se lee desde FX — `meta`
 * pasa a ConcurrentHashMap (antes LinkedHashMap mutado/leído sin
 * sincronización: entradas perdidas/corruptas) y los hooks a volatile con
 * snapshot local (el check-then-act contra clearHooks() podía leer null en
 * la segunda lectura → NPE).
 *
 * T2.1 (PLAN-OPTIMIZACION): el buffer era un CopyOnWriteArrayList ILIMITADO —
 * cada append copiaba el array entero (O(n) por línea de log; una sesión de
 * juego con miles de líneas de stdout era O(n²) y además sin tope de RAM).
 * Ahora: ArrayDeque acotado a {@link #MAX_ENTRIES} (se descartan las más
 * viejas) bajo un lock dedicado, y cada entrada lleva un `seq` monotónico
 * para que {@code ConsoleWindow} distinga las nuevas tras un trim (el índice
 * ya no sirve porque el head se mueve).
 */
public final class ConsoleUi {

    /** Tope del buffer (T2.1): entradas más viejas se descartan. */
    static final int MAX_ENTRIES = 5000;

    /** `seq` monotónico: identifica entradas tras el trim del buffer. */
    public record LogEntry(long seq, long timestamp, String level, String source, String message) {
    }

    private final ArrayDeque<LogEntry> entries = new ArrayDeque<>();
    private long seqCounter;

    // C6: mutado desde workers vía state(), leído desde FX — los consumers
    // usan claves fijas (instance/version/account), el orden no importa.
    private final Map<String, String> meta = new ConcurrentHashMap<>();
    private volatile String phase = "idle";
    private volatile String label = "Sin actividad";
    // C6: volatile + snapshot local en el uso — seteados desde FX
    // (hooks()/clearHooks()) mientras workers hacen check-then-act.
    private volatile Runnable logHook;
    private volatile Runnable stateHook;
    private volatile Runnable clearHook;

    public void log(String message, String level, String source) {
        if (message == null || message.isEmpty()) {
            return;
        }
        synchronized (entries) {
            entries.addLast(new LogEntry(++seqCounter, System.currentTimeMillis(), level, source, message));
            while (entries.size() > MAX_ENTRIES) {
                entries.pollFirst(); // T2.1: trim O(1) del head
            }
        }
        // C6: snapshot local — clearHooks() entre las dos lecturas daba NPE.
        Runnable hook = logHook;
        if (hook != null) {
            hook.run();
        }
    }

    public void state(String phase, String label, Map<String, String> metaPatch) {
        if (phase != null && !phase.isEmpty()) {
            this.phase = phase;
        }
        if (label != null && !label.isEmpty()) {
            this.label = label;
        }
        if (metaPatch != null) {
            for (Map.Entry<String, String> e : metaPatch.entrySet()) {
                if (e.getValue() != null) {
                    meta.put(e.getKey(), e.getValue());
                }
            }
        }
        Runnable hook = stateHook; // C6: snapshot local
        if (hook != null) {
            hook.run();
        }
    }

    public void clear() {
        synchronized (entries) {
            entries.clear();
        }
        Runnable hook = clearHook; // C6: snapshot local
        if (hook != null) {
            hook.run();
        }
    }

    public void hooks(Runnable log, Runnable state, Runnable clear) {
        logHook = log;
        stateHook = state;
        clearHook = clear;
    }

    public void clearHooks() {
        logHook = null;
        stateHook = null;
        clearHook = null;
    }

    /** Snapshot del buffer (thread-safe). {@code ConsoleWindow} lo drena. */
    public List<LogEntry> entries() {
        synchronized (entries) {
            return List.copyOf(entries);
        }
    }

    public String phase() {
        return phase;
    }

    public String label() {
        return label;
    }

    public Map<String, String> meta() {
        return meta;
    }

    public String color() {
        return PHASE_COLORS.getOrDefault(phase, PHASE_COLORS.get("idle"));
    }

    public String metaValue(String key) {
        return meta.getOrDefault(key, "");
    }

    /** `copy`: `[hh:mm:ss] (source) mensaje` unido, sin líneas vacías. */
    public String copyText() {
        StringBuilder sb = new StringBuilder();
        synchronized (entries) {
            for (LogEntry e : entries) {
                sb.append(formatTime(e.timestamp())).append(" (").append(e.source()).append(") ")
                    .append(e.message()).append("\n");
            }
        }
        return sb.toString();
    }

    /** es-AR 2 dígitos (`console.js` `formatTime`). */
    public static String formatTime(long timestamp) {
        LocalDateTime ldt = LocalDateTime.ofInstant(Instant.ofEpochMilli(timestamp), ZoneId.systemDefault());
        return String.format("%02d:%02d:%02d", ldt.getHour(), ldt.getMinute(), ldt.getSecond());
    }

    /** Colores por estado (T4.15). */
    public static final Map<String, String> PHASE_COLORS = Map.of(
        "idle", "#99a0c3",
        "preparing", "#ffd65f",
        "download", "#9bf0ff",
        "verifying", "#9bf0ff",
        "running", "#48f2b3",
        "closed", "#c4c9ff",
        "error", "#ff7b7b");
}