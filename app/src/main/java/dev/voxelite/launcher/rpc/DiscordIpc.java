package dev.voxelite.launcher.rpc;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.google.gson.JsonObject;
import com.sun.jna.Platform;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.ptr.IntByReference;

import dev.voxelite.launcher.core.log.Logger;

/**
 * Discord RPC por named pipe Win32 (T4.11, `rpc.js`): transporte JNA
 * `CreateFile`/`ReadFile`/`WriteFile` contra `\\.\pipe\discord-ipc-<n>` con
 * ids 0..10 (los que crea `discord-rpc` en Windows), framing LE 32-bit
 * `opcode+len`, handshake `{v:1, client_id}` y `SET_ACTIVITY`. Reconexión
 * cada 15 s; `connected` solo se activa DESPUÉS del handshake.
 *
 * X1 (PLAN-REPARACION batch 0): la versión anterior usaba AF_UNIX de JDK 21
 * contra `\\.\pipe\discords-ipc-<n>` (typo + transporte muerto): verificado en
 * vivo que `SocketChannel.open(UNIX)` en Windows JDK 21 NO alcanza named pipes
 * Win32 (connect → Connection refused contra el pipe real de Discord), así que
 * se usa JNA (probe JnaPipeProbe: handshake + READY dispatch de Discord OK).
 * El plan cita `\\?\pipe\`; `\\.\pipe\` es la forma canónica verificada con el
 * probe y abre el mismo pipe. Logs en cada fallo (nada de catch vacío, con
 * throttle de 60 s para el mensaje repetido de "Discord no está corriendo")
 * y `stop()` interrumpe el sleep de reconexión.
 *
 * X5 (bug hallado al probar el launcher 2026-12-06): `send()` NO escribe al
 * pipe en el hilo del llamante. Un `WriteFile` síncrono contra una pipe que
 * Discord dejó de consumir puede bloquearse indefinidamente; como `send()` se
 * llama desde el hilo FX (presence al cambiar de página/instancia), el lock
 * que protegía la escritura congelaba la UI entera (ventana "no responde",
 * reproducido con thread dump: FX BLOCKED en send() detrás de un worker
 * trabado en WriteFile). Ahora `send()` solo encola el frame y un hilo
 * `writer` único lo escribe al pipe.
 *
 * Regresión del watchdog X5 (fix 2026-12-07, probe en vivo DiscordProbe): el
 * `CancelIoEx` que X5 aplicaba a los 10 s de una escritura colgada BORRABA la
 * presencia. En la pipe síncrona de Discord el `WriteFile` solo completa
 * cuando el server consume el frame — el probe midió writes de 282 B colgados
 * 11.4 s que después retornaban OK SIN cancelación; el `CancelIoEx` abortaba
 * además el `ReadFile` pendiente de readLoop (err 995 → "Discord cerró el
 * pipe") y al desconectarse Discord LIMPIA la actividad → la presencia
 * aparecía unos segundos y desaparecía, en ciclos de reconexión de 15 s.
 * Fix: sin watchdog — una escritura lenta se espera (el writer es un hilo
 * dedicado; FX nunca se bloquea) y se loguea al completarse; una pipe muerta
 * de verdad se detecta sola (ReadFile/WriteFile fallan con err 109/232
 * cuando Discord se cierra → reconexión). Paridad con discord-rpc: PING
 * (op 3) se responde con PONG (op 4, eco del payload) desde el hilo de
 * lectura, y el activity se convierte del formato de entrada camelCase al
 * formato wire del protocolo (`assets.large_image`, `timestamps.start`,
 * `instance:false`).
 *
 * Diagnóstico de entrega (2026-12-07): cada escritura al pipe se loguea con
 * su duración (inicio + fin) y TODO frame del servidor también — antes el
 * silencio impedía distinguir "Discord consumió el SET_ACTIVITY" de "la
 * escritura quedó pendiente" (el probe mode 3 mostró writes pendientes 99+ s).
 *
 * X10 (bug hallado 2026-12-25): con probe en vivo (JNA síncrono vs libuv de
 * node) se demostró que Discord consume los SET_ACTIVITY de forma
 * INTERMITENTE por conexión: cuando no los consume, el WriteFile del writer
 * queda colgado (o se absorbe y el server ignora el frame) y `connected`
 * sigue en true → la conexión muerta nunca se recupera → presencia ausente
 * para siempre. Watchdog: write colgada, o cero frames del server tras el
 * primer push → CancelIoEx (falla la ReadFile del loop → reconexión en
 * 15 s) y onReady re-envía la presencia. Las conexiones sanas responden con
 * el eco SET_ACTIVITY en < 1 s (medido). Umbrales originales 6 s/12 s:
 * elevados en X12 (el server duerme 12-42 s).
 *
 * X11 (fix real 2026-12-25, tras X10): el patrón medido con probes en vivo fue
 * libuv (overlapped) 4/4 consumos vs JNA síncrono 1/10 — el WriteFile síncrono
 * de una pipe se queda colgado cuando Discord no consume, y cada reconexión
 * vuelve a colgarse (el watchdog X10 recuperaba la conexión pero nunca la
 * presencia). Fix: la E/S pasa a overlapped real como libuv — CreateFile
 * FILE_FLAG_OVERLAPPED + OVERLAPPED con evento auto-reset + espera por chunk;
 * el writer aborta la conexión si su write no completa en STUCK_WRITE_MS y el
 * loop lee con espera idle (READ_IDLE_MS) en vez de bloquearse para siempre.
 *
 * X12 (retune de umbrales 2026-12-25): probes concurrentes libuv + JNA y el
 * app en vivo mostraron que el server IPC de Discord se DUERME entre rafagas —
 * stalls medidos de 12, 42, 61 y >181 s. Los umbrales fijos (6/12 s, luego
 * 60 s, luego 180 s) morían antes del despertar → reconexión → mismo stall →
 * la presencia nunca llegaba. Ningún umbral fijo cubre stalls variables.
 *
 * X13 (fix final 2026-12-25): paridad con libuv — los writes NO hacen timeout:
 * el writer espera indefinidamente (hasta que el server consume, o stop()/cierre)
 * y solo una escritura lenta (>10 s) se loguea. El watchdog X10/X12 se
 * ELIMINA: combatía stalls sanos, no conexiones muertas — una pipe realmente
 * muerta se detecta sola (err 109/232 → reconexión).
 *
 * X14 (causa raíz medida 2026-12-25): el handle de JNA es SÍNCRONO —
 * FILE_FLAG_OVERLAPPED NO se aplica (probe controlado: ReadFile overlapped
 * sin datos BLOQUEA 4 s en vez de retornar 997). Con handle síncrono, una
 * LECTURA PENDIENTE concurrente (readLoop bloqueado en ReadFile nativo)
 * starvation la ESCRITURA del writer: probe sin lectura pendiente consume
 * en 0 ms; probe con lectura pendiente colga 120 s+; el launcher (lectura
 * pendiente + write) llevaba >10 min colgado. libuv (overlapped real) no
 * sufre: lectura+write concurrentes consumen en 1 ms. Fix: E/S síncrona pura
 * (WriteFile/ReadFile con overlapped NULL) + PeekNamedPipe para leer solo
 * cuando hay datos — nunca queda una lectura pendiente que starve el write.
 * Los writes bloquean hasta consumo (paridad libuv: sin timeout).
 */
public final class DiscordIpc {

    public static final String APPLICATION_ID = System.getenv("VOXELITE_DISCORD_APP_ID") != null
        ? System.getenv("VOXELITE_DISCORD_APP_ID")
        : "1447501963955535892";

    private static final Logger log = new Logger("Discord IPC", "#7289da");

    private static final int GENERIC_READ = 0x80000000;
    private static final int GENERIC_WRITE = 0x40000000;
    private static final int OPEN_EXISTING = 3;
    private static final int MAX_PIPE_ID = 10;
    private static final int MAX_FRAME = 4 * 1024 * 1024;

    private static final int ERROR_FILE_NOT_FOUND = 2;
    private static final int ERROR_PATH_NOT_FOUND = 3;
    private static final int ERROR_BROKEN_PIPE = 109;
    private static final int ERROR_NO_DATA = 232;
    private static final int ERROR_OPERATION_ABORTED = 995;
    /** X14: poll de PeekNamedPipe mientras no hay datos (lecturas nunca pendientes). */
    private static final long PEEK_POLL_MS = 100;
    /** Espera de lectura idle del loop (sin frame del server) antes de re-chequear. */
    private static final long READ_IDLE_MS = 2000;

    private static final int WRITE_QUEUE_CAPACITY = 32;
    /** Umbral del log pasivo de escritura lenta (el writer NO cancela nada). */
    private static final long SLOW_WRITE_LOG_MS = 10_000;
    /** X13: bound del handshake (fase de conexión; los writes NO tienen bound). */
    private static final long HANDSHAKE_MS = 180_000;

    private final String clientId;
    private volatile boolean connected;
    private volatile boolean stopped;
    /** Handle del pipe activo; lo asigna/cierra el loop thread, writer lo lee por frame. */
    private volatile WinNT.HANDLE handle;
    private Thread loopThread;
    private Thread writerThread;
    /** true cuando la última lectura marcó el pipe cerrado (distinto de idle). */
    private volatile boolean lastReadClosed;
    private int activePipe = -1;
    private Runnable onReady;
    private long lastFailLogMs;
    private String lastFailMsg;

    /** X5: send() encola frames; el único hilo writer los escribe al pipe. */
    private final LinkedBlockingQueue<byte[]> writeQueue = new LinkedBlockingQueue<>(WRITE_QUEUE_CAPACITY);

    public DiscordIpc(String clientId) {
        this.clientId = clientId;
    }

    public void setOnReady(Runnable r) {
        onReady = r;
    }

    public void start() {
        if ("1".equals(System.getenv("DISABLE_DISCORD_RPC"))) {
            return;
        }
        if (!Platform.isWindows()) {
            log.warn("Discord IPC solo está soportado en Windows (named pipes)");
            return;
        }
        loopThread = new Thread(this::runLoop, "discord-ipc");
        loopThread.setDaemon(true);
        loopThread.start();
        writerThread = new Thread(this::writerLoop, "discord-ipc-writer");
        writerThread.setDaemon(true);
        writerThread.start();
    }

    /**
     * Detiene el loop: `stopped` + interrupt de los dos threads (corta el
     * sleep de 15 s y el poll del writer). Un `ReadFile`/`WriteFile`
     * bloqueado nativo no se puede interrumpir con interrupt(); se resuelve
     * cuando Discord cierra el pipe (la E/S pendiente falla) o termina el
     * proceso (threads daemon). El handle lo cierra siempre el loop thread
     * (sin race con lecturas).
     */
    public void stop() {
        stopped = true;
        connected = false;
        interruptQuietly(loopThread);
        interruptQuietly(writerThread);
    }

    private static void interruptQuietly(Thread t) {
        if (t != null) {
            t.interrupt();
        }
    }

    private void runLoop() {
        while (!stopped) {
            WinNT.HANDLE h = null;
            try {
                writeQueue.clear(); // frames de la conexión anterior: onReady reenvía la presencia
                h = connectFirst();
                handle = h;
                handshake(h);
                connected = true;
                log.log("Conectado a Discord IPC (pipe discord-ipc-" + activePipe + ")");
                if (onReady != null) {
                    onReady.run();
                }
                readLoop(h);
            } catch (Exception e) {
                logFailThrottled("Discord IPC: " + (e.getMessage() != null ? e.getMessage() : e.toString()));
            } finally {
                connected = false;
                handle = null;
                closeQuietly(h);
            }
            if (stopped) {
                break;
            }
            try {
                Thread.sleep(15000);
            } catch (InterruptedException e) {
                break; // stop() interrumpió el sleep
            }
        }
        log.log("Hilo Discord IPC terminado");
    }

    /**
     * Abre el primer pipe disponible 0..10. err=2/3 (pipe inexistente) es el
     * caso normal de "Discord cerrado" → no se loguea por pipe (spam), solo en
     * el resumen del IOException; cualquier otro error se loguea al instante.
     */
    private WinNT.HANDLE connectFirst() throws IOException {
        int lastErr = 0;
        for (int i = 0; i <= MAX_PIPE_ID; i++) {
            String path = "\\\\.\\pipe\\discord-ipc-" + i;
            // X14: handle SÍNCRONO (FILE_FLAG_OVERLAPPED no se aplicaba vía JNA y
            // con handle síncrono una lectura pendiente serializa el write — ver
            // javadoc X14). La E/S síncrona + PeekNamedPipe evita lecturas
            // pendientes; el flag overlapped se omite (no tenía efecto).
            WinNT.HANDLE h = Kernel32.INSTANCE.CreateFile(path,
                GENERIC_READ | GENERIC_WRITE, 0, null, OPEN_EXISTING, 0, null);
            if (h == null || WinBase.INVALID_HANDLE_VALUE.equals(h)) {
                lastErr = Kernel32.INSTANCE.GetLastError();
                if (lastErr != ERROR_FILE_NOT_FOUND && lastErr != ERROR_PATH_NOT_FOUND) {
                    log.warn("CreateFile[" + path + "]: err=" + lastErr + " (" + describeWinError(lastErr) + ")");
                }
                continue;
            }
            activePipe = i;
            return h;
        }
        throw new IOException("pipe de Discord no encontrado (discord-ipc-0.." + MAX_PIPE_ID + "): "
            + "último CreateFile err=" + lastErr + " (" + describeWinError(lastErr) + ")"
            + (lastErr == ERROR_FILE_NOT_FOUND ? " — ¿Discord está abierto?" : ""));
    }

    private void handshake(WinNT.HANDLE h) throws IOException {
        JsonObject handshake = new JsonObject();
        handshake.addProperty("v", 1);
        handshake.addProperty("client_id", clientId);
        writeFrame(h, buildFrame(0, handshake.toString()));
        readFrame(h, HANDSHAKE_MS);
    }

    /**
     * `SET_ACTIVITY` opcode 1. `activity` viene en el formato de ENTRADA de
     * discord-rpc (camelCase, como lo arma Presence/rpc.js) y acá se convierte
     * al formato wire del protocolo. `activity=null` → limpiar presencia:
     * paridad client.js clearActivity, el campo `activity` se OMITE (antes se
     * mandaba `null`, que el server también interpreta como limpiar).
     */
    public void setActivity(JsonObject activity) {
        if (!connected) {
            return;
        }
        JsonObject frame = new JsonObject();
        frame.addProperty("cmd", "SET_ACTIVITY");
        JsonObject args = new JsonObject();
        args.addProperty("pid", ProcessHandle.current().pid());
        if (activity != null) {
            args.add("activity", toWireActivity(activity));
        }
        frame.add("args", args);
        frame.addProperty("nonce", UUID.randomUUID().toString());
        send(1, frame.toString());
    }

    /**
     * Conversión input→wire que hace `discord-rpc` (client.js setActivity):
     * `largeImageKey/Text` → `assets.large_image/large_text`,
     * `startTimestamp/endTimestamp` (segundos de epoch — Presence ya divide
     * entre 1000) → `timestamps.start/end`, y `instance:false` siempre (el
     * launcher nunca une una partida). Campos ausentes se omiten (en el
     * original JS `undefined` desaparece con JSON.stringify). Sin esta
     * conversión Discord ignoraba la imagen y el elapsed timer: camelCase son
     * campos de ENTRADA del library, desconocidos en el wire. party/secrets/
     * buttons no existen en el port (rpc.js tampoco los manda).
     */
    private static JsonObject toWireActivity(JsonObject input) {
        JsonObject wire = new JsonObject();
        copyIfPresent(wire, input, "state", "state");
        copyIfPresent(wire, input, "details", "details");
        if (input.has("startTimestamp") || input.has("endTimestamp")) {
            JsonObject timestamps = new JsonObject();
            copyIfPresent(timestamps, input, "startTimestamp", "start");
            copyIfPresent(timestamps, input, "endTimestamp", "end");
            wire.add("timestamps", timestamps);
        }
        if (input.has("largeImageKey") || input.has("largeImageText")
            || input.has("smallImageKey") || input.has("smallImageText")) {
            JsonObject assets = new JsonObject();
            copyIfPresent(assets, input, "largeImageKey", "large_image");
            copyIfPresent(assets, input, "largeImageText", "large_text");
            copyIfPresent(assets, input, "smallImageKey", "small_image");
            copyIfPresent(assets, input, "smallImageText", "small_text");
            wire.add("assets", assets);
        }
        wire.addProperty("instance", false);
        return wire;
    }

    private static void copyIfPresent(JsonObject dst, JsonObject src, String from, String to) {
        if (src.has(from) && !src.get(from).isJsonNull()) {
            dst.add(to, src.get(from));
        }
    }

    public void clearActivity() {
        setActivity(null);
    }

    /**
     * X5: encola el frame y retorna INMEDIATAMENTE — nunca llama a WriteFile
     * en el hilo del llamante (ese hilo puede ser FX, que no puede bloquearse
     * nunca). Si no hay conexión el frame se descarta: onReady reenvía la
     * última presencia al reconectar.
     */
    private void send(int opcode, String json) {
        if (!connected) {
            return;
        }
        byte[] frame = buildFrame(opcode, json);
        if (!writeQueue.offer(frame)) {
            log.warn("Discord IPC: cola de escritura llena (" + WRITE_QUEUE_CAPACITY + "), frame descartado");
        }
    }

    /**
     * X14: escritura síncrona (overlapped NULL). Bloquea hasta que el pipe
     * acepta el frame — con el handle síncrono y NINGUNA lectura pendiente
     * (peek), el write completa en ms (medido: probe5 0 ms). Error duro →
     * IOException; pipe cerrado → reconexión.
     */
    private void writeFrame(WinNT.HANDLE h, byte[] frame) throws IOException {
        IntByReference written = new IntByReference();
        if (!Kernel32.INSTANCE.WriteFile(h, frame, frame.length, written, null)) {
            int err = Kernel32.INSTANCE.GetLastError();
            throw new IOException("WriteFile: err=" + err + " (" + describeWinError(err) + ")");
        }
    }

    /**
     * X5: único hilo que escribe al pipe en estado conectado. Consume la cola
     * de send(); un WriteFile colgado aquí NO afecta a FX ni a los workers.
     * Una escritura lenta NO se cancela (regresión del watchdog X5, ver el
     * javadoc de la clase): se espera y se loguea al completarse. El handshake
     * NO pasa por acá: lo escribe el loop thread antes de `connected=true`
     * (serializado por construcción, sin lock).
     */
    private void writerLoop() {
        while (!stopped) {
            byte[] frame;
            try {
                frame = writeQueue.poll(1, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                break; // stop()
            }
            if (frame == null) {
                continue;
            }
            WinNT.HANDLE h = handle;
            if (!connected || invalidHandle(h)) {
                continue; // sin conexión: se descarta (onReady reenvía al reconectar)
            }
            // Diagnóstico de entrega (2026-12-07): el inicio Y la duración de
            // cada escritura se loguean — así una escritura que queda PENDIENTE
            // (Discord no consume el frame) se distingue del silencio de una
            // escritura rápida OK. Antes solo se logueaba el caso lento.
            log.log("Escribiendo frame al pipe Discord (" + frame.length + " bytes)");
            long startMs = System.currentTimeMillis();
            try {
                // X14: write síncrono — completa en ms porque NINGUNA lectura
                // queda pendiente (peek) que serialice el handle síncrono.
                writeFrame(h, frame);
                long elapsedMs = System.currentTimeMillis() - startMs;
                if (elapsedMs > SLOW_WRITE_LOG_MS) {
                    log.warn("WriteFile tardó " + (elapsedMs / 1000) + " s (la conexión sigue viva)");
                } else {
                    log.log("Frame escrito al pipe en " + elapsedMs + " ms");
                }
            } catch (IOException e) {
                log.warn("WriteFile falló: " + e.getMessage());
                connected = false; // readLoop lo detectará pronto y reconectará
            }
        }
        log.log("Hilo writer de Discord IPC terminado");
    }

    private void readLoop(WinNT.HANDLE h) {
        while (connected && !stopped) {
            try {
                byte[] header = readN(h, 8, READ_IDLE_MS);
                if (header == null) {
                    if (lastReadClosed) {
                        log.log("Discord cerró el pipe (se reconectará en 15 s)");
                        break;
                    }
                    continue; // X14: idle — sin frame del server todavía
                }
                int opcode = leInt(header, 0);
                int length = leInt(header, 4);
                if (length < 0 || length > MAX_FRAME) {
                    log.error("Discord IPC: frame inválido (op=" + opcode + ", len=" + length + ")");
                    break;
                }
                byte[] body = readN(h, length, READ_IDLE_MS);
                if (body == null) {
                    if (lastReadClosed) {
                        log.log("Discord cerró el pipe a mitad de frame (se reconectará en 15 s)");
                        break;
                    }
                    continue;
                }
                String payload = new String(body, StandardCharsets.UTF_8);
                if (opcode == 3) {
                    // Paridad discord-rpc (transports/ipc.js:122-123): PING se
                    // responde con PONG, eco del payload. Inline y no por la
                    // cola: es una sonda de keep-alive y no debe encolar
                    // detrás de una escritura de actividad.
                    writeFrame(h, buildFrame(4, body));
                    log.log("PING de Discord recibido → PONG enviado");
                }
                // Diagnóstico de entrega (2026-12-07): TODO frame del servidor
                // se loguea (truncado) — antes los no-reject se ignoraban en
                // silencio y no había forma de ver acks/errores/PINGs de Discord.
                log.log("Frame de Discord (op=" + opcode + ", len=" + length + "): "
                    + truncate(payload, 160));
                if (payload.contains("INVALID_CLIENT_ID") || payload.contains("NOT_AUTHORIZED")
                    || payload.contains("NOT_ACTIVE")) {
                    log.error("Discord rechazó la conexión: " + truncate(payload, 200));
                    break;
                }
            } catch (IOException e) {
                log.error("Error leyendo Discord IPC: " + e.getMessage());
                break;
            }
        }
        connected = false;
    }

    private void readFrame(WinNT.HANDLE h, long waitMs) throws IOException {
        byte[] header = readN(h, 8, waitMs);
        if (header == null) {
            throw new IOException("handshake sin respuesta (pipe cerrado o " + (waitMs / 1000) + " s sin señal)");
        }
        int opcode = leInt(header, 0);
        int length = leInt(header, 4);
        if (length < 0 || length > MAX_FRAME) {
            throw new IOException("handshake con frame inválido (op=" + opcode + ", len=" + length + ")");
        }
        byte[] body = readN(h, length, waitMs);
        if (body == null) {
            throw new IOException("handshake truncado");
        }
        String payload = new String(body, StandardCharsets.UTF_8);
        if (payload.contains("INVALID_CLIENT_ID") || payload.contains("NOT_AUTHORIZED")
            || payload.contains("NOT_ACTIVE")) {
            throw new IOException("Discord rechazó el handshake: " + truncate(payload, 200));
        }
    }

    /**
     * X14: lectura de exactamente n bytes SIN quedar pendiente — PeekNamedPipe
     * primero; si no hay datos, poll (PEEK_POLL_MS) hasta el deadline (null =
     * idle) o cierre (lastReadClosed). Cuando hay datos, ReadFile síncrono
     * completa al instante. así NUNCA hay una lectura pendiente que serialice
     * el handle síncrono contra el write del writer (causa raíz del bug: ver
     * javadoc X14). Las lecturas parciales se acumulan en loop.
     */
    private byte[] readN(WinNT.HANDLE h, int n, long waitMs) throws IOException {
        lastReadClosed = false;
        byte[] out = new byte[n];
        int off = 0;
        long deadline = System.currentTimeMillis() + waitMs;
        while (off < n) {
            IntByReference avail = new IntByReference();
            IntByReference total = new IntByReference();
            IntByReference msgLen = new IntByReference();
            byte[] probe = new byte[1];
            if (!Kernel32.INSTANCE.PeekNamedPipe(h, probe, 1, avail, total, msgLen)) {
                int err = Kernel32.INSTANCE.GetLastError();
                if (err == ERROR_BROKEN_PIPE || err == ERROR_NO_DATA || err == ERROR_OPERATION_ABORTED) {
                    lastReadClosed = true;
                    return null;
                }
                throw new IOException("PeekNamedPipe: err=" + err + " (" + describeWinError(err) + ")");
            }
            if (avail.getValue() <= 0) {
                // X14: NO se chequea `connected` — durante el handshake es false
                // y cortaría la lectura al instante. Solo stop() + deadline.
                if (stopped || System.currentTimeMillis() > deadline) {
                    return null; // idle / stop
                }
                try {
                    Thread.sleep(PEEK_POLL_MS);
                } catch (InterruptedException e) {
                    return null; // stop()
                }
                continue;
            }
            int want = Math.min(avail.getValue(), n - off);
            byte[] chunk = new byte[want];
            IntByReference rd = new IntByReference();
            if (!Kernel32.INSTANCE.ReadFile(h, chunk, want, rd, null)) {
                int err = Kernel32.INSTANCE.GetLastError();
                if (err == ERROR_BROKEN_PIPE || err == ERROR_NO_DATA || err == ERROR_OPERATION_ABORTED) {
                    lastReadClosed = true;
                    return null;
                }
                throw new IOException("ReadFile: err=" + err + " (" + describeWinError(err) + ")");
            }
            System.arraycopy(chunk, 0, out, off, rd.getValue());
            off += rd.getValue();
        }
        return out;
    }

    private void closeQuietly(WinNT.HANDLE h) {
        if (!invalidHandle(h)) {
            Kernel32.INSTANCE.CloseHandle(h);
        }
    }

    private static boolean invalidHandle(WinNT.HANDLE h) {
        return h == null || WinBase.INVALID_HANDLE_VALUE.equals(h);
    }

    private static byte[] buildFrame(int opcode, String json) {
        return buildFrame(opcode, json.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] buildFrame(int opcode, byte[] payload) {
        byte[] frame = new byte[8 + payload.length];
        frame[0] = (byte) opcode;
        frame[1] = (byte) (opcode >>> 8);
        frame[2] = (byte) (opcode >>> 16);
        frame[3] = (byte) (opcode >>> 24);
        frame[4] = (byte) payload.length;
        frame[5] = (byte) (payload.length >>> 8);
        frame[6] = (byte) (payload.length >>> 16);
        frame[7] = (byte) (payload.length >>> 24);
        System.arraycopy(payload, 0, frame, 8, payload.length);
        return frame;
    }

    private static int leInt(byte[] b, int off) {
        return (b[off] & 0xff) | (b[off + 1] & 0xff) << 8
            | (b[off + 2] & 0xff) << 16 | (b[off + 3] & 0xff) << 24;
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    private static String describeWinError(int err) {
        switch (err) {
            case ERROR_FILE_NOT_FOUND: return "FILE_NOT_FOUND (Discord no está corriendo o el pipe aún no existe)";
            case ERROR_PATH_NOT_FOUND: return "PATH_NOT_FOUND";
            case 5: return "ACCESS_DENIED";
            case 231: return "PIPE_BUSY (todas las instancias del pipe ocupadas)";
            case ERROR_BROKEN_PIPE: return "PIPE_NOT_CONNECTED (pipe roto)";
            case ERROR_NO_DATA: return "NO_DATA (pipe cerrado)";
            case ERROR_OPERATION_ABORTED: return "OPERATION_ABORTED";
            default: return "Win32 error " + err;
        }
    }

    /**
     * Log de fallo con throttle: el mismo mensaje consecutivo se loguea como
     * máximo cada 60 s (el loop reintenta cada 15 s y "Discord no está
     * corriendo" es el caso esperado la mayor parte del tiempo). Los cambios
     * de estado y errores distintos siempre se loguean.
     */
    private void logFailThrottled(String msg) {
        long now = System.currentTimeMillis();
        if (msg.equals(lastFailMsg) && now - lastFailLogMs < 60_000) {
            return;
        }
        lastFailMsg = msg;
        lastFailLogMs = now;
        log.warn(msg);
    }
}