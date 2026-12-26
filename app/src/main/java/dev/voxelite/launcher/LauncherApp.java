package dev.voxelite.launcher;

import java.io.PrintWriter;
import java.io.StringWriter;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.stage.Stage;

import dev.voxelite.launcher.core.log.FileLog;
import dev.voxelite.launcher.rpc.Presence;
import dev.voxelite.launcher.ui.AppShell;
import dev.voxelite.launcher.state.LauncherContext;
import dev.voxelite.launcher.ui.Fonts;
import dev.voxelite.launcher.ui.SplashWindow;

/**
 * Entry point real del launcher (T4.1/T4.2): el stage primario es el splash
 * (400x500 undecorated); el splash corre el update-check, el gate de
 * maintenance y el config-load, y abre el `AppShell` (1280x720 min 980x552).
 * El shell de la Fase 0 (placeholder) desaparece.
 */
public class LauncherApp extends Application {

    public static String appVersion() {
        return System.getProperty("app.version", "dev");
    }

    /** Version real del build (gradle.properties → build.properties generado):
     *  la seccion "Acerca de esta app" la muestra tambien en dev, donde
     *  appVersion() es "dev" (sin -Dapp.version). Fallback: appVersion(). */
    public static String buildVersion() {
        try (java.io.InputStream in =
                 LauncherApp.class.getResourceAsStream("/build.properties")) {
            if (in != null) {
                java.util.Properties props = new java.util.Properties();
                props.load(in);
                String version = props.getProperty("version");
                if (version != null && !version.isBlank()) {
                    return version.trim();
                }
            }
        } catch (java.io.IOException e) {
            // resource ilegible → fallback silencioso
        }
        return appVersion();
    }

    @Override
    public void start(Stage stage) {
        // C1 (PLAN-REPARACION batch 0): sin esto, ocultar el último stage visible
        // termina la JVM. El flow de juego usa mainWindowHide() (HomePanel al
        // lanzar la partida) y consoleMode=hidden deja el main como único stage:
        // esconderlo mataba el launcher en vez de minimizar a tray/hidden.
        // Las salidas explícitas (close ✕, Ctrl+W, popup exit:true) usan
        // System.exit y no se ven afectadas.
        Platform.setImplicitExit(false);

        // T5.2: fuentes de iconos (Icons/Social-icons — woff2 convertido a ttf
        // con la name table renombrada a las familias del original) antes de
        // crear cualquier ventana/scene. Fonts.iconLabel() también las carga de
        // perezosa para paths que no pasan por start (harness e2e).
        Fonts.load();

        // T7.6: log-file en %APPDATA%/voxelite-launcher/logs (mejora vs original)
        FileLog.enable();

        LauncherContext ctx = new LauncherContext();
        ctx.presence = new Presence();
        // PLAN-PRESENCE F2: arranca heartbeat + poll de presencia entre clientes
        // (timers daemon; el DELETE de salida corre en el shutdown hook).
        ctx.presenceBoard.start();

        // T7.3: equivalente del `uncaughtException` del original. Los workers ya
        // los cubre el catch de LauncherContext.exec (log+popup); faltaban los
        // hillos FX (runLater/event handlers) y los sueltos (IPC, scheduler):
        // en jpackage mueren en silencio (sin consola) → handler default de la
        // JVM: log con stack completo + popup si el shell ya existe.
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            String msg = error.getMessage() != null && !error.getMessage().isBlank()
                ? error.getMessage()
                : error.getClass().getName();
            StringWriter sw = new StringWriter();
            error.printStackTrace(new PrintWriter(sw));
            ctx.launcherLog.error("Excepcion no capturada en hilo " + thread.getName()
                + ": " + msg + "\n" + sw);
            AppShell shell = ctx.shell;
            if (shell != null) {
                ctx.runLater(() -> shell.popupOpen("Error",
                    "Ocurrio un error inesperado:\n" + msg, "red", true, true, false));
            }
        });

        new SplashWindow(stage, ctx).start();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
