package dev.voxelite.launcher.ui;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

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
 */
public final class ConsoleUi {

    public record LogEntry(long timestamp, String level, String source, String message) {
    }

    /** `stateColors` de `console.js` con los colores del original. */
    public static final Map<String, String> PHASE_COLORS = Map.of(
        "idle", "#99a0c3",
        "preparing", "#ffd65f",
        "download", "#9bf0ff",
        "verifying", "#9bf0ff",
        "running", "#48f2b3",
        "closed", "#c4c9ff",
        "error", "#ff7b7b");

    private final List<LogEntry> entries = new CopyOnWriteArrayList<>();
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
        entries.add(new LogEntry(System.currentTimeMillis(), level, source, message));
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
        if (label != null) {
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
        entries.clear();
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

    public List<LogEntry> entries() {
        return entries;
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
        return meta.getOrDefault(key, "-");
    }

    /** `copy`: `[hh:mm:ss] (source) mensaje` unido, sin líneas vacías. */
    public String copyText() {
        StringBuilder sb = new StringBuilder();
        for (LogEntry e : entries) {
            sb.append(formatTime(e.timestamp())).append(" (").append(e.source()).append(") ")
                .append(e.message()).append("\n");
        }
        return sb.toString();
    }

    /** es-AR 2 dígitos (`console.js` `formatTime`). */
    public static String formatTime(long timestamp) {
        LocalDateTime t = LocalDateTime.ofInstant(Instant.ofEpochMilli(timestamp), ZoneId.systemDefault());
        return String.format("%02d:%02d:%02d", t.getHour(), t.getMinute(), t.getSecond());
    }
}
