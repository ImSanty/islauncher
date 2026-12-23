package dev.voxelite.launcher.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.testfx.framework.junit5.ApplicationExtension;

import com.google.gson.JsonObject;

import dev.voxelite.launcher.core.db.VdbDatabase;
import dev.voxelite.launcher.rpc.Presence;
import dev.voxelite.launcher.ui.ConsoleWindow;
import dev.voxelite.launcher.state.LauncherContext;
import dev.voxelite.launcher.ui.panels.SettingsPanel;
import javafx.scene.Scene;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import org.testfx.api.FxRobot;

/**
 * T7.2: los toggles de Settings persisten en el .vdb (configClient
 * launcher_config.consoleMode) y mueven la clase activa en la UI. db en
 * directorio temporal — el userData real no se toca.
 */
@ExtendWith(ApplicationExtension.class)
class SettingsTogglePersistTest {

    @Test
    void toggleConsoleModePersisteEnVdbYMueveClaseActiva() throws Exception {
        Path tmp = Files.createTempDirectory("vdb-t72-settings");
        LauncherContext ctx = new LauncherContext(new VdbDatabase(tmp.resolve("db")));
        ctx.seedConfigClient();
        ctx.presence = new Presence();
        // setConsoleMode("window") toca ctx.consoleWindow en su runLater;
        // en producción lo asigna AppShell.init() — el ctor es barato (shim)
        ctx.consoleWindow = new ConsoleWindow(ctx);
        AppShell shell = new AppShell(fxStage(), ctx);

        SettingsPanel panel = new SettingsPanel();
        StackPane root = panel.build();
        panel.attach(ctx, shell);

        // click real vía robot (Monocle headless): el ctor público de MouseEvent
        // tiene 19 args y frágil; el robot usa la API pública del toolkit.
        // Stage/Scene se crean en la FX thread (el test worker no lo es)
        Stage stage = fxStage();
        javafx.application.Platform.runLater(() -> {
            stage.setScene(new Scene(root, 1280, 720));
            stage.show();
        });
        for (int i = 0; i < 200 && !stage.isShowing(); i++) {
            Thread.sleep(25);
        }
        // el botón de consola vive en la página "launcher" (oculta por defecto):
        // primero switch de página vía el accessor público del panel
        FxRobot robot = new FxRobot();
        robot.clickOn(panel.navItemById("launcher"));
        for (int i = 0; i < 200 && !panel.pageVisible("launcher"); i++) {
            Thread.sleep(25);
        }
        robot.clickOn(panel.consoleWindowBtn());

        // setConsoleMode corre en el worker (ctx.exec) → write .vdb
        String mode = null;
        for (int i = 0; i < 200 && mode == null; i++) {
            mode = readConsoleMode(ctx);
            if (mode == null) {
                Thread.sleep(25);
            }
        }
        assertEquals("window", mode, "consoleMode persistió en el .vdb");

        // el class "active-console" se mueve vía runLater (FX thread)
        boolean active = false;
        for (int i = 0; i < 200 && !active; i++) {
            active = panel.consoleWindowBtn().getStyleClass().contains("active-console");
            if (!active) {
                Thread.sleep(25);
            }
        }
        assertTrue(active, "la clase active-console movió al botón");
    }

    /** Stage/Scene solo se crean en la FX thread (el test worker no lo es). */
    private static Stage fxStage() throws InterruptedException {
        java.util.concurrent.atomic.AtomicReference<Stage> ref = new java.util.concurrent.atomic.AtomicReference<>();
        javafx.application.Platform.runLater(() -> ref.set(new Stage()));
        for (int i = 0; i < 200 && ref.get() == null; i++) {
            Thread.sleep(25);
        }
        if (ref.get() == null) {
            throw new AssertionError("no se creó el Stage en 5s");
        }
        return ref.get();
    }

    private static String readConsoleMode(LauncherContext ctx) throws Exception {
        Optional<JsonObject> data = ctx.db.readData("configClient", 1);
        if (data.isEmpty()) {
            return null;
        }
        JsonObject launcherConfig = data.get().getAsJsonObject("launcher_config");
        return launcherConfig != null && launcherConfig.has("consoleMode")
            ? launcherConfig.get("consoleMode").getAsString()
            : null;
    }
}