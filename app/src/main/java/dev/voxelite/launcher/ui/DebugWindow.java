package dev.voxelite.launcher.ui;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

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
 *
 * C5: el sink se registra una vez (en el constructor) y NUNCA se remueve —
 * Logger es estático y el sink es barato —, pero el volcado a Labels solo
 * ocurre con la ventana visible y todo pasa por un ring buffer acotado a
 * MAX_LINES. Antes cada emit generaba un Label sin límite (crecimiento de
 * memoria en sesiones largas) y spam de la cola FX aunque la ventana
 * estuviera oculta; ahora la historia reciente se conserva entre hide/show
 * y se vuelca al mostrar.
 */
public final class DebugWindow {

    /** C5: cap del ring buffer y de las líneas visibles. */
    private static final int MAX_LINES = 1000;

    private final LauncherContext ctx;
    private Stage stage;
    private VBox logBox;
    private ScrollPane scroll;
    private boolean sinkAdded;
    private volatile boolean visible;
    // C5: ring buffer de líneas ya formateadas — el timestamp es del emit,
    // no del procesado en FX.
    private final Deque<String> ring = new ArrayDeque<>();

    public DebugWindow(LauncherContext ctx) {
        this.ctx = ctx;
        ctx.debugWindow = this;
        if (!sinkAdded) {
            sinkAdded = true;
            // C5: registrado desde la construcción — con la ventana oculta
            // los logs solo entran al ring (sin runLater ni Labels).
            Logger.addSink((level, name, ansi, message) -> onLog(name, message));
        }
    }

    /** `main-window-dev-tools` toggle. */
    public void toggle() {
        ctx.runLater(() -> {
            if (stage == null) {
                stage = build();
            }
            if (stage.isShowing()) {
                stage.hide();
                visible = false;
            } else {
                visible = true;
                flushRing(); // C5: vuelca lo acumulado mientras estuvo oculta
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
        return window;
    }

    /** C5: corre en el hilo del emisor — formatea, encola en el ring y solo
     *  toca la cola FX si la ventana está visible. */
    private void onLog(String name, String message) {
        String line = ConsoleUi.formatTime(System.currentTimeMillis()) + " (" + name + ") " + message;
        synchronized (ring) {
            if (ring.size() == MAX_LINES) {
                ring.pollFirst();
            }
            ring.addLast(line);
        }
        if (visible) {
            ctx.runLater(() -> appendLine(line));
        }
    }

    /** C5: al mostrar, reconstruye el log desde el ring (fuente de verdad). */
    private void flushRing() {
        List<String> snapshot;
        synchronized (ring) {
            snapshot = List.copyOf(ring);
        }
        logBox.getChildren().clear();
        for (String line : snapshot) {
            appendLine(line);
        }
    }

    private void appendLine(String line) {
        Label label = new Label(line);
        label.getStyleClass().add("console-line");
        label.setWrapText(true);
        logBox.getChildren().add(label);
        // C5: cap de líneas visibles — se descartan las más viejas.
        while (logBox.getChildren().size() > MAX_LINES) {
            logBox.getChildren().remove(0);
        }
        scroll.setVvalue(1.0);
    }
}