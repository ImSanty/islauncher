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
 * para siempre. Watchdog: write > 6 s, o cero frames del server > 12 s tras
 * el primer push → CancelIoEx (falla la ReadFile del loop → reconexión en
 * 15 s) y onReady re-envía la presencia. Las conexiones sanas responden con
 * el eco SET_ACTIVITY en < 1 s (medido), así que el umbral de 12 s no falsifica.
 */
public final class DiscordIpc {

    /** X10: CancelIoEx no existe en JNA-platform → interfaz propia. */
    public interface K32Ext extends com.sun.jna.Library {
        K32Ext INSTANCE = com.sun.jna.Native.load("kernel32", K32Ext.class);

        boolean CancelIoEx(WinNT.HANDLE hFile, com.sun.jna.Pointer lpOverlapped);
    }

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

    private static final int WRITE_QUEUE_CAPACITY = 32;
    /** Umbral del log pasivo de escritura lenta (el writer NO cancela nada). */
    private static final long SLOW_WRITE_LOG_MS = 10_000;
    /** X10: escritura colgada > 6 s → abortar I/O y reconectar (ver javadoc). */
    private static final long STUCK_WRITE_MS = 6_000;
    /** X10: conexión viva sin NINGÚN frame de Discord > 12 s tras el push → abortar. */
    private static final long NO_RESPONSE_MS = 12_000;

    private final String clientId;
    private volatile boolean connected;
    private volatile boolean stopped;
    /** Handle del pipe activo; lo asigna/cierra el loop thread, writer lo lee por frame. */
    private volatile WinNT.HANDLE handle;
    private Thread loopThread;
    private Thread writerThread;
    private Thread watchdogThread;
    // X10: estado que el watchdog observa para detectar conexiones muertas.
    private volatile boolean writeInFlight;
    private volatile long writeStartMs;
    private volatile long connectedMs;
    private volatile long lastServerFrameMs;
    private volatile long firstPushMs;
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
        watchdogThread = new Thread(this::watchdogLoop, "discord-ipc-watchdog");
        watchdogThread.setDaemon(true);
        watchdogThread.start();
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
        interruptQuietly(watchdogThread);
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
                connectedMs = System.currentTimeMillis();
                lastServerFrameMs = 0;
                firstPushMs = 0;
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
        readFrame(h);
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
        if (firstPushMs == 0) {
            firstPushMs = System.currentTimeMillis(); // X10: ancla del timer sin-respuesta
        }
        if (!writeQueue.offer(frame)) {
            log.warn("Discord IPC: cola de escritura llena (" + WRITE_QUEUE_CAPACITY + "), frame descartado");
        }
    }

    private void writeFrame(WinNT.HANDLE h, byte[] frame) throws IOException {
        IntByReference written = new IntByReference();
        boolean ok = Kernel32.INSTANCE.WriteFile(h, frame, frame.length, written, null);
        if (!ok) {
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
            writeInFlight = true;
            writeStartMs = startMs;
            try {
                writeFrame(h, frame);
                long elapsedMs = System.currentTimeMillis() - startMs;
                if (elapsedMs > SLOW_WRITE_LOG_MS) {
                    // Discord dejó de consumir temporalmente; la escritura se
                    // completó sola y la conexión sigue viva (no se cancela).
                    log.warn("WriteFile tardó " + (elapsedMs / 1000)
                        + " s (Discord consumió lento; la conexión sigue viva)");
                } else {
                    log.log("Frame escrito al pipe en " + elapsedMs + " ms");
                }
            } catch (IOException e) {
                log.warn("WriteFile falló: " + e.getMessage());
                connected = false; // readLoop lo detectará pronto y reconectará
            } finally {
                writeInFlight = false;
            }
        }
        log.log("Hilo writer de Discord IPC terminado");
    }

    /**
     * X10 (bug hallado 2026-12-25 con probe en vivo): Discord consume los
     * frames SET_ACTIVITY de forma INTERMITENTE por conexión — cuando no los
     * consume, el `WriteFile` del writer queda colgado indefinidamente (o se
     * absorbe y el server ignora el frame) y `connected` sigue en true → la
     * conexión MUERTA nunca se recupera → "no se muestra nada en Discord"
     * para siempre. El watchdog detecta los dos modos y aborta la I/O:
     *  - escritura colgada > STUCK_WRITE_MS (writer bloqueado en WriteFile);
     *  - conexión viva sin NINGÚN frame del server > NO_RESPONSE_MS tras el
     *    primer push (write absorbed pero no consumido; las conexiones sanas
     *    responden en < 1 s con el eco SET_ACTIVITY).
     * `CancelIoEx` falla la ReadFile pendiente del loop (err 995 → reconexión
     * en 15 s) y la WriteFile del writer (se libera). A diferencia del
     * watchdog X5, el re-push de onReady en la reconexión vuelve a poner la
     * presencia: el parpadeo queda acotado a la ventana muerta.
     */
    private void watchdogLoop() {
        while (!stopped) {
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                break; // stop()
            }
            if (!connected) {
                continue;
            }
            long now = System.currentTimeMillis();
            if (writeInFlight && now - writeStartMs > STUCK_WRITE_MS) {
                abortDeadConnection("write colgada " + ((now - writeStartMs) / 1000) + " s");
            } else if (firstPushMs > 0 && lastServerFrameMs == 0 && now - connectedMs > NO_RESPONSE_MS) {
                abortDeadConnection("sin respuesta de Discord tras el push");
            }
        }
    }

    private void abortDeadConnection(String why) {
        log.warn("Discord IPC: conexión muerta (" + why + ") → abortando I/O y reconectando");
        connected = false; // readLoop falla su ReadFile (995) → reconexión en 15 s
        WinNT.HANDLE h = handle;
        if (!invalidHandle(h)) {
            K32Ext.INSTANCE.CancelIoEx(h, null);
        }
    }

    private void readLoop(WinNT.HANDLE h) {
        while (connected) {
            try {
                byte[] header = readFully(h, 8);
                if (header == null) {
                    log.log("Discord cerró el pipe (se reconectará en 15 s)");
                    break;
                }
                int opcode = leInt(header, 0);
                int length = leInt(header, 4);
                if (length < 0 || length > MAX_FRAME) {
                    log.error("Discord IPC: frame inválido (op=" + opcode + ", len=" + length + ")");
                    break;
                }
                byte[] body = readFully(h, length);
                if (body == null) {
                    log.log("Discord cerró el pipe a mitad de frame (se reconectará en 15 s)");
                    break;
                }
                String payload = new String(body, StandardCharsets.UTF_8);
                lastServerFrameMs = System.currentTimeMillis(); // X10: señal de conexión viva
                if (opcode == 3) {
                    // Paridad discord-rpc (transports/ipc.js:122-123): PING se
                    // responde con PONG, eco del payload. Inline y no por la
                    // cola: es una sonda de keep-alive y no debe encolar
                    // detrás de una escritura de actividad colgada.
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

    private void readFrame(WinNT.HANDLE h) throws IOException {
        byte[] header = readFully(h, 8);
        if (header == null) {
            throw new IOException("handshake sin respuesta (Discord cerró el pipe)");
        }
        int opcode = leInt(header, 0);
        int length = leInt(header, 4);
        if (length < 0 || length > MAX_FRAME) {
            throw new IOException("handshake con frame inválido (op=" + opcode + ", len=" + length + ")");
        }
        byte[] body = readFully(h, length);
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
     * Lee exactamente n bytes de un pipe síncrono. Devuelve null solo si el
     * pipe cerró ANTES de leer bytes de esta llamada (EOF limpio); un cierre a
     * mitad lanza IOException. ReadFile puede devolver lecturas parciales → loop.
     */
    private byte[] readFully(WinNT.HANDLE h, int n) throws IOException {
        byte[] out = new byte[n];
        int off = 0;
        while (off < n) {
            byte[] chunk = new byte[n - off];
            IntByReference rd = new IntByReference();
            boolean ok = Kernel32.INSTANCE.ReadFile(h, chunk, chunk.length, rd, null);
            int got = rd.getValue();
            if (!ok) {
                int err = Kernel32.INSTANCE.GetLastError();
                if (off == 0 && (err == ERROR_BROKEN_PIPE || err == ERROR_NO_DATA
                    || err == ERROR_OPERATION_ABORTED)) {
                    return null;
                }
                throw new IOException("ReadFile: err=" + err + " (" + describeWinError(err) + ")");
            }
            if (got <= 0) {
                if (off == 0) {
                    return null;
                }
                throw new IOException("pipe cerrado a mitad de frame");
            }
            System.arraycopy(chunk, 0, out, off, got);
            off += got;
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