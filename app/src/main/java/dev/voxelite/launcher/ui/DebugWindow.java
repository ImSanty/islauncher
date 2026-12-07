package dev.voxelite.launcher.ui;

import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

import dev.voxelite.launcher.core.log.Logger;
import dev.voxelite.launcher.state.LauncherContext;

/**
 * Ventana de debug (T4.12 aprox. del devtools del original): se abre con
 * Ctrl+Shift+I; espeja todos los `Logger` del launcher vía `Logger.addSink`
 * en el mismo proceso (sin IPC).
 */
public final class DebugWindow {

    private final LauncherContext ctx;
    private Stage stage;
    private VBox logBox;
    private ScrollPane scroll;
    private boolean sinkAdded;

    public DebugWindow(LauncherContext ctx) {
        this.ctx = ctx;
        ctx.debugWindow = this;
    }

    /** `main-window-dev-tools` toggle. */
    public void toggle() {
        ctx.runLater(() -> {
            if (stage == null) {
                stage = build();
            }
            if (stage.isShowing()) {
                stage.hide();
            } else {
                stage.show();
            }
        });
    }

    private Stage build() {
        logBox = new VBox(2);
        logBox.getStyleClass().add("debug-log");
        scroll = new ScrollPane(logBox);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("console-scroll");

        Label header = new Label("Devtools");
        header.getStyleClass().add("console-header");

        VBox root = new VBox(6, header, scroll);
        root.getStyleClass().add("console-root");

        Scene scene = new Scene(root, 800, 500);
        scene.getStylesheets().add(DebugWindow.class.getResource("/css/app.css").toExternalForm());

        Stage window = new Stage();
        window.initStyle(StageStyle.UNDECORATED);
        window.setTitle("VoxeliteLauncher Devtools");
        window.setScene(scene);
        if (!sinkAdded) {
            sinkAdded = true;
            // X5: LogSink pasó a recibir el ANSI del Logger emisor (el canal
            // de consola es ahora un sink más); la ventana lo ignora y forma
            // su propia línea con timestamp + style class.
            Logger.addSink((level, name, ansi, message) -> ctx.runLater(() -> {
                Label line = new Label(ConsoleUi.formatTime(System.currentTimeMillis()) + " ("
                    + name + ") " + message);
                line.getStyleClass().add("console-line");
                line.setWrapText(true);
                logBox.getChildren().add(line);
                scroll.setVvalue(1.0);
            }));
        }
        return window;
    }
}
