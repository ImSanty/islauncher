package dev.voxelite.launcher.rpc;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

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
 * throttle de 60 s para el mensaje repetido de "Discord no está corriendo"),
 * `send()` sincronizado y `stop()` interrumpe el sleep de reconexión.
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

    private final String clientId;
    private final Object sendLock = new Object();
    private volatile boolean connected;
    private volatile boolean stopped;
    /** Handle del pipe activo; lo asigna/cierra el loop thread, send() lo lee bajo sendLock. */
    private volatile WinNT.HANDLE handle;
    private Thread loopThread;
    private int activePipe = -1;
    private Runnable onReady;
    private long lastFailLogMs;
    private String lastFailMsg;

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
    }

    /**
     * Detiene el loop: `stopped` + interrupt del thread (corta el sleep de 15 s).
     * Un `ReadFile` bloqueado nativo no se puede interrumpir desde Java; se
     * resuelve cuando Discord cierra el pipe o termina el proceso (thread
     * daemon). El handle lo cierra siempre el loop thread (sin race con lecturas).
     */
    public void stop() {
        stopped = true;
        connected = false;
        Thread t = loopThread;
        if (t != null) {
            t.interrupt();
        }
    }

    private void runLoop() {
        while (!stopped) {
            WinNT.HANDLE h = null;
            try {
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
        writeFrame(h, 0, handshake.toString());
        readFrame(h);
    }

    /** `SET_ACTIVITY` opcode 1; `activity=null` → limpiar presencia. */
    public void setActivity(JsonObject activity) {
        if (!connected) {
            return;
        }
        JsonObject frame = new JsonObject();
        frame.addProperty("cmd", "SET_ACTIVITY");
        JsonObject args = new JsonObject();
        args.addProperty("pid", ProcessHandle.current().pid());
        if (activity == null) {
            args.add("activity", com.google.gson.JsonNull.INSTANCE);
        } else {
            args.add("activity", activity);
        }
        frame.add("args", args);
        frame.addProperty("nonce", UUID.randomUUID().toString());
        send(1, frame.toString());
    }

    public void clearActivity() {
        setActivity(null);
    }

    /** Escritura thread-safe (llamada desde FX/worker; el handshake usa writeFrame directo). */
    private void send(int opcode, String json) {
        synchronized (sendLock) {
            WinNT.HANDLE h = handle;
            if (!connected || invalidHandle(h)) {
                return; // aún no hay conexión: onReady reenvía la presencia al reconectar
            }
            try {
                writeFrame(h, opcode, json);
            } catch (IOException e) {
                log.warn("WriteFile falló: " + e.getMessage());
                connected = false; // readLoop lo detectará pronto y reconectará
            }
        }
    }

    private void writeFrame(WinNT.HANDLE h, int opcode, String json) throws IOException {
        byte[] frame = buildFrame(opcode, json);
        IntByReference written = new IntByReference();
        boolean ok = Kernel32.INSTANCE.WriteFile(h, frame, frame.length, written, null);
        if (!ok) {
            int err = Kernel32.INSTANCE.GetLastError();
            throw new IOException("WriteFile: err=" + err + " (" + describeWinError(err) + ")");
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
                if (payload.contains("INVALID_CLIENT_ID") || payload.contains("NOT_AUTHORIZED")
                    || payload.contains("NOT_ACTIVE")) {
                    log.error("Discord rechazó la conexión: " + truncate(payload, 200));
                    break;
                }
                // Resto de dispatches (READY posterior, etc.): no afectan la presencia.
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
        byte[] payload = json.getBytes(StandardCharsets.UTF_8);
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