package dev.voxelite.launcher.state;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.google.gson.Gson;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import javafx.application.Platform;

import dev.voxelite.launcher.core.auth.AuthUser;
import dev.voxelite.launcher.core.config.LauncherConfig;
import dev.voxelite.launcher.core.config.RemoteConfig;
import dev.voxelite.launcher.core.db.VdbDatabase;
import dev.voxelite.launcher.core.instance.InstanceStore;
import dev.voxelite.launcher.core.log.Logger;
import dev.voxelite.launcher.core.presence.PresenceClient;
import dev.voxelite.launcher.rpc.Presence;
import dev.voxelite.launcher.ui.AppShell;
import dev.voxelite.launcher.ui.ConsoleUi;
import dev.voxelite.launcher.ui.ConsoleWindow;
import dev.voxelite.launcher.ui.SplashWindow;

/**
 * Estado global del launcher (T4.4): UI y core viven en el mismo proceso JVM,
 * sin IPC (CLAUDE.md). Reparte config, db, logs, consola y UI refs; los
 * paneles FXML se attachan acá.
 */
public final class LauncherContext {

    private static final Gson GSON = new Gson();

    public final VdbDatabase db;
    public final RemoteConfig remote = new RemoteConfig();
    public final Logger launcherLog = new Logger("Voxelite Launcher", "#7289da");
    public final Logger gameLog = new Logger("Minecraft", "#36b030");
    public final ConsoleUi consoleUi = new ConsoleUi();

    public LauncherConfig config;
    public Presence presence;
    /** Presencia entre clientes (PLAN-PRESENCE): push/poll contra el backend. */
    public final PresenceClient presenceBoard;
    public SplashWindow splash;
    public AppShell shell;
    public ConsoleWindow consoleWindow;

    private final ExecutorService workers;
    private final ScheduledExecutorService scheduler;

    public LauncherContext() {
        this(VdbDatabase.forUserData());
    }

    /** Test seam (T7.2): db en un directorio aislado — los tests de UI no tocan el userData real. */
    public LauncherContext(VdbDatabase database) {
        this.db = database;
        // Batch 3 #37: pool acotado nombrado — newCachedThreadPool creaba un
        // thread ilimitado por ráfaga de tareas (poll de status + news +
        // skins + writes .vdb podían disparar decenas a la vez). T3.1
        // (PLAN-OPTIMIZACION): fixed 16 → 8 — el launch consume ~6 (1 tarea de
        // launch + download_multi=5 descargas paralelas) y el resto son tareas
        // cortas (poll status/news/skins); 8 cubre la concurrencia real con
        // menos stacks reservadas. Las tareas extra encolan y esperan turno.
        // Threads con contador ("launcher-worker-N"), distinguibles en un
        // thread dump; el scheduler ya estaba acotado (2) y solo se le mejora
        // el nombre.
        workers = Executors.newFixedThreadPool(8, namedDaemonFactory("launcher-worker"));
        scheduler = Executors.newScheduledThreadPool(2, namedDaemonFactory("launcher-scheduler"));

        // T4.16: todo Logger del launcher (backend) entra también al buffer de
        // la consola de juego — reemplaza a la ventana de devtools (DebugWindow,
        // Ctrl+Shift+I) que se eliminó. El canal stdout/ANSI se conserva
        // (addSink) para que el terminal de desarrollo siga viendo los logs.
        // La fuente es el nombre del Logger ("Voxelite Launcher", "Discord IPC",
        // "Minecraft") y el nivel se mapea a los checkboxes de la consola.
        Logger.addSink((level, name, ansi, message) ->
            consoleUi.log(message, consoleLevel(level), name));

        // PLAN-PRESENCE F2: cliente de presencia entre clientes (push/poll
        // contra el backend). Los timers NO arrancan acá — los arranca
        // LauncherApp.start() (una vez por JVM).
        presenceBoard = new PresenceClient(RemoteConfig.DEFAULT_BASE, launcherLog::warn);
    }

    /** Logger.Level → nivel de la consola de juego (checkboxes de ConsoleWindow). */
    private static String consoleLevel(Logger.Level level) {
        return switch (level) {
            case WARN -> "warn";
            case ERROR -> "error";
            default -> "info"; // LOG, INFO, DEBUG
        };
    }

    private static ThreadFactory namedDaemonFactory(String prefix) {
        AtomicInteger seq = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, prefix + "-" + seq.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }

    public JsonObject readConfigClient() throws IOException {
        Optional<JsonObject> data = db.readData("configClient", 1);
        return data.orElseGet(JsonObject::new);
    }

    public void updateConfigClient(JsonObject data) throws IOException {
        db.updateData("configClient", data);
    }

    /** Seed literal de `launcher.js` (`initConfigClient`). */
    public void seedConfigClient() throws IOException {
        if (db.readData("configClient", 1).isEmpty()) {
            JsonObject seed = new JsonObject();
            seed.add("account_selected", JsonNull.INSTANCE);
            seed.add("instance_selct", JsonNull.INSTANCE);
            JsonObject javaConfig = new JsonObject();
            javaConfig.add("java_path", JsonNull.INSTANCE);
            JsonObject memory = new JsonObject();
            memory.addProperty("min", 2);
            memory.addProperty("max", 4);
            javaConfig.add("java_memory", memory);
            seed.add("java_config", javaConfig);
            JsonObject gameConfig = new JsonObject();
            JsonObject screen = new JsonObject();
            screen.addProperty("width", "1280");
            screen.addProperty("height", "720");
            gameConfig.add("screen_size", screen);
            seed.add("game_config", gameConfig);
            JsonObject launcherConfig = new JsonObject();
            launcherConfig.addProperty("download_multi", 5);
            launcherConfig.addProperty("closeLauncher", "close-launcher");
            launcherConfig.addProperty("intelEnabledMac", true);
            launcherConfig.addProperty("consoleMode", "hidden");
            seed.add("launcher_config", launcherConfig);
            db.createData("configClient", seed);
        }
    }

    /** `%APPDATA%/.<dataDirectory>` como `startGame()` (`.` inicial en Windows). */
    public String gamePath() {
        String dir = config != null && config.dataDirectory() != null
            ? config.dataDirectory()
            : "voxelitelauncher";
        return System.getenv("APPDATA") + "/." + dir;
    }

    public String runtimePath() {
        return gamePath() + "/runtime";
    }

    /**
     * Store de instancias locales (PLAN-INSTANCES Fase 1): `<gamePath>/instances`
     * con warn al Logger del launcher. Se construye por llamada porque gamePath()
     * depende de config.dataDirectory() (que puede cambiar desde Ajustes).
     */
    public InstanceStore instanceStore() {
        return new InstanceStore(java.nio.file.Path.of(gamePath(), "instances"),
            launcherLog::warn);
    }

    public static AuthUser toUser(JsonObject data) {
        return GSON.fromJson(data, AuthUser.class);
    }

    public static JsonObject toJson(AuthUser user) {
        return GSON.toJsonTree(user).getAsJsonObject();
    }

    public void exec(Runnable r) {
        // C2 (PLAN-REPARACION batch 0): un RuntimeException en un worker moría
        // en silencio (invisible en jpackage: sin consola ni logs). Ahora se
        // loguea con stack trace completo y se muestra un popup de error.
        // Este catch también amortigua M2/M5/X6 de golpe (el plan lo indica).
        workers.execute(() -> {
            try {
                r.run();
            } catch (Throwable t) {
                onWorkerFailure(t);
            }
        });
    }

    /** Log visible del fallo + popup de error (no bloquea si el shell aún no existe). */
    private void onWorkerFailure(Throwable t) {
        String msg = t.getMessage() != null && !t.getMessage().isBlank()
            ? t.getMessage()
            : t.getClass().getName();
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        launcherLog.error("Error en hilo de trabajo: " + msg + "\n" + sw);
        AppShell s = shell;
        if (s != null) {
            runLater(() -> s.popupOpen("Error",
                "Ocurrió un error inesperado:\n" + msg, "red", true, true, false));
        }
    }

    public void runLater(Runnable r) {
        Platform.runLater(r);
    }

    public void schedule(Runnable r, long delayMs) {
        scheduler.schedule(r, delayMs, TimeUnit.MILLISECONDS);
    }

    /** T7.4: devuelve el future para poder cancelar el poll periódico. */
    public java.util.concurrent.ScheduledFuture<?> scheduleFixed(Runnable r, long periodMs) {
        return scheduler.scheduleAtFixedRate(r, 0, periodMs, TimeUnit.MILLISECONDS);
    }
}
