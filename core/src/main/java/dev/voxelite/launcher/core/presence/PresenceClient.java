package dev.voxelite.launcher.core.presence;

import java.time.Duration;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.voxelite.launcher.core.net.Http;

/**
 * Presencia entre clientes (PLAN-PRESENCE F2): push de la propia presencia
 * (PUT) con heartbeat, poll de la lista (GET con ETag) y DELETE al salir.
 * Fallos SIEMPRE silenciosos (via {@code onError}): la presencia nunca rompe
 * el flujo de launch. Sin JavaFX — el callback de players se ejecuta en el
 * thread del cliente; la UI lo envuelve con runLater.
 *
 * {@code submit}/{@code clear} son síncronos: el caller debe estar en un
 * thread de fondo (HomePanel los llama desde ctx.exec).
 */
public final class PresenceClient {

    private static final Gson GSON = new Gson();
    private static final Duration PUSH_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration EXIT_TIMEOUT = Duration.ofSeconds(2);
    /** Poll responsivo: los cambios de estado se ven en los demás clientes en ≤5s. */
    private static final long DEFAULT_POLL_MS = 5000;
    private static final long DEFAULT_HEARTBEAT_MS = 30000;

    private final String base;
    private final Consumer<String> onError;
    private final long heartbeatMs;
    private final long pollMs;

    private ScheduledExecutorService scheduler;
    private ScheduledFuture<?> heartbeat;
    private ScheduledFuture<?> poll;

    /** Último payload pusheado con éxito (uuid para heartbeat/DELETE). */
    private JsonObject lastPayload;
    private String lastEtag;
    private Consumer<List<PresenceEntry>> playersConsumer;

    public PresenceClient(String base, Consumer<String> onError) {
        this(base, onError, DEFAULT_HEARTBEAT_MS, DEFAULT_POLL_MS);
    }

    /** Períodos inyectables (tests): heartbeat + poll corren cada {@code periodMs}. */
    public PresenceClient(String base, Consumer<String> onError, long periodMs) {
        this(base, onError, periodMs, periodMs);
    }

    /** Períodos separados (producción): heartbeat 30s, poll 5s. */
    public PresenceClient(String base, Consumer<String> onError, long heartbeatMs, long pollMs) {
        this.base = base.replaceAll("/+$", "");
        this.onError = onError;
        this.heartbeatMs = heartbeatMs;
        this.pollMs = pollMs;
    }

    public void setPlayersConsumer(Consumer<List<PresenceEntry>> consumer) {
        playersConsumer = consumer;
    }

    /** Arranca heartbeat + poll + shutdown hook (idempotente). Una vez al abrir el app. */
    public synchronized void start() {
        if (scheduler != null) {
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "presence-client");
            t.setDaemon(true);
            return t;
        });
        heartbeat = scheduler.scheduleAtFixedRate(this::pushHeartbeat, heartbeatMs, heartbeatMs, TimeUnit.MILLISECONDS);
        poll = scheduler.scheduleAtFixedRate(this::pollPlayers, pollMs, pollMs, TimeUnit.MILLISECONDS);
        Runtime.getRuntime().addShutdownHook(new Thread(this::stop, "presence-shutdown"));
    }

    /**
     * Pushea la presencia (PUT síncrono) y la guarda para el heartbeat y el
     * DELETE de salida. Sin uuid/name no hace nada (offline).
     */
    public void submit(String uuid, String name, String headBase64, String instance, boolean playing) {
        if (uuid == null || uuid.isBlank() || name == null || name.isBlank()) {
            return;
        }
        JsonObject payload = new JsonObject();
        payload.addProperty("uuid", uuid);
        payload.addProperty("name", name);
        payload.addProperty("state", playing ? "playing" : "idle");
        if (instance != null && !instance.isBlank()) {
            payload.addProperty("instance", instance);
        }
        if (headBase64 != null && !headBase64.isBlank()) {
            payload.addProperty("head", headBase64);
        }
        JsonObject previous = lastPayload;
        lastPayload = payload;
        /* Cambio de cuenta: la entrada anterior deja de ser propia → DELETE de
           su uuid (si no, el backend la conserva por TTL y aparece como ajena
           en el board: bug del usuario al volver a una cuenta MS). */
        if (previous != null) {
            String previousUuid = previous.get("uuid").getAsString();
            if (!previousUuid.equalsIgnoreCase(payload.get("uuid").getAsString())) {
                deleteEntry(previousUuid);
            }
        }
        // Cada acción que cambia estado fuerza el refresco del listado propio
        // (no esperar el próximo poll): la lista se actualiza al instante.
        if (tryPush(payload)) {
            pollPlayers();
        }
    }

    /** Borra mi presencia del servidor (logout/offline/salida) y corta el heartbeat. */
    public void clear() {
        JsonObject payload = lastPayload;
        lastPayload = null;
        if (payload != null) {
            deleteEntry(payload.get("uuid").getAsString());
        }
    }

    private void deleteEntry(String uuid) {
        try {
            Http.sendJson("DELETE", base + "/launcher/presence?uuid=" + uuid, null, null, EXIT_TIMEOUT);
        } catch (Exception e) {
            // Best-effort: la entrada expira por TTL aunque el DELETE falle.
        }
    }

    /** Corta timers + DELETE best-effort + apaga el scheduler (shutdown hook). */
    public synchronized void stop() {
        if (heartbeat != null) {
            heartbeat.cancel(false);
        }
        if (poll != null) {
            poll.cancel(false);
        }
        clear();
        if (scheduler != null) {
            scheduler.shutdown();
            scheduler = null;
            heartbeat = null;
            poll = null;
        }
    }

    /** Filtra la propia presencia (la fila propia es local, con chip TÚ). */
    public static List<PresenceEntry> others(List<PresenceEntry> players, String selfUuid) {
        List<PresenceEntry> out = new ArrayList<>();
        if (players == null) {
            return out;
        }
        for (PresenceEntry p : players) {
            if (selfUuid == null || !selfUuid.equalsIgnoreCase(p.uuid())) {
                out.add(p);
            }
        }
        return out;
    }

    private void pushHeartbeat() {
        JsonObject payload = lastPayload;
        if (payload != null) {
            tryPush(payload);
        }
    }

    /** true si el PUT salió 200 (submit lo usa para forzar el poll inmediato). */
    private boolean tryPush(JsonObject payload) {
        try {
            HttpResponse<String> r = Http.sendJson("PUT", base + "/launcher/presence",
                    GSON.toJson(payload), null, PUSH_TIMEOUT);
            if (r.statusCode() != 200) {
                onError.accept("presence push HTTP " + r.statusCode());
                return false;
            }
            return true;
        } catch (Exception e) {
            onError.accept("presence push: " + e.getMessage());
            return false;
        }
    }

    private void pollPlayers() {
        try {
            HttpResponse<String> r = Http.sendJson("GET", base + "/launcher/presence",
                    null, lastEtag, PUSH_TIMEOUT);
            if (r.statusCode() == 304) {
                return; // lista sin cambios (ETag)
            }
            if (r.statusCode() != 200) {
                onError.accept("presence poll HTTP " + r.statusCode());
                return;
            }
            r.headers().firstValue("ETag").ifPresent(etag -> lastEtag = etag);
            JsonObject json = GSON.fromJson(r.body(), JsonObject.class);
            if (json == null) {
                return;
            }
            JsonArray arr = json.getAsJsonArray("players");
            List<PresenceEntry> out = new ArrayList<>();
            if (arr != null) {
                for (JsonElement e : arr) {
                    if (e.isJsonObject()) {
                        out.add(parseEntry(e.getAsJsonObject()));
                    }
                }
            }
            Consumer<List<PresenceEntry>> consumer = playersConsumer;
            if (consumer != null) {
                consumer.accept(out);
            }
        } catch (Exception e) {
            onError.accept("presence poll: " + e.getMessage());
        }
    }

    private static PresenceEntry parseEntry(JsonObject o) {
        return new PresenceEntry(
                str(o, "uuid"),
                str(o, "name"),
                nullableStr(o, "instance"),
                str(o, "state"),
                nullableStr(o, "head"));
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : "";
    }

    private static String nullableStr(JsonObject o, String key) {
        if (!o.has(key) || o.get(key).isJsonNull()) {
            return null;
        }
        String value = o.get(key).getAsString();
        return value.isEmpty() ? null : value;
    }
}