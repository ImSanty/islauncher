package dev.voxelite.launcher;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.stage.Stage;

import dev.voxelite.launcher.rpc.Presence;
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

        LauncherContext ctx = new LauncherContext();
        ctx.presence = new Presence();
        new SplashWindow(stage, ctx).start();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
