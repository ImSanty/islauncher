package dev.voxelite.launcher.ui;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;

import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

import dev.voxelite.launcher.core.log.Logger;
import dev.voxelite.launcher.state.LauncherContext;

/**
 * Ventana de debug (T4.15, aprox. del devtools del original): se abre con
 * Ctrl+Shift+I; espeja todos los `Logger` del launcher vía `Logger.addSink`
 * en el mismo proceso (sin IPC).
 *
 * UI al estilo de la consola "game output" del launcher oficial de MC:
 * columnas FILTRO (campo de texto), LEVELS (checkboxes por nivel con
 * contador vivo) y ACTIONS (limpiar todo / cerrar), y lista de líneas
 * `hh:mm:ss.SSS (fuente) mensaje` con color por nivel.
 *
 * C5: el sink se registra una vez (en el constructor) y NUNCA se remueve —
 * Logger es estático y el sink es barato —, pero el volcado a Labels solo
 * ocurre con la ventana visible y todo pasa por un ring buffer acotado a
 * MAX_LINES. El ring ahora guarda entradas estructuradas (timestamp, nivel,
 * fuente, mensaje) para poder filtrar por nivel/texto y contar por nivel;
 * los contadores se ajustan cuando se expulsa una entrada vieja.
 */
public final class DebugWindow {

    /** C5: cap del ring buffer y de las líneas visibles. */
    private static final int MAX_LINES = 1000;

    /** Niveles mostrados en LEVELS, en el mismo orden que la consola oficial. */
    private static final Logger.Level[] LEVEL_ORDER = {
        Logger.Level.DEBUG, Logger.Level.LOG, Logger.Level.INFO,
        Logger.Level.WARN, Logger.Level.ERROR };

    /** Entrada del ring buffer: datos crudos + timestamp del emit. */
    private record RingLine(long timestamp, Logger.Level level, String source, String message) {
    }

    private final LauncherContext ctx;
    private Stage stage;
    private VBox logBox;
    private ScrollPane scroll;
    private boolean sinkAdded;
    private volatile boolean visible;
    // C5: ring buffer de entradas estructuradas — mutado desde el hilo del
    // emisor bajo synchronized(ring); la vista (logBox) solo se toca en FX.
    private final Deque<RingLine> ring = new ArrayDeque<>();
    private final EnumMap<Logger.Level, Integer> counts = new EnumMap<>(Logger.Level.class);
    private final EnumMap<Logger.Level, CheckBox> levelChecks = new EnumMap<>(Logger.Level.class);
    /** Filtro de texto en minúsculas (vacío = todo); lo escribe el hilo FX. */
    private volatile String filterText = "";

    public DebugWindow(LauncherContext ctx) {
        this.ctx = ctx;
        ctx.debugWindow = this;
        if (!sinkAdded) {
            sinkAdded = true;
            // C5: registrado desde la construcción — con la ventana oculta
            // los logs solo entran al ring (sin runLater ni Labels).
            Logger.addSink((level, name, ansi, message) -> onLog(level, name, message));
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
                rebuild(); // C5: vuelca lo acumulado mientras estuvo oculta
                updateCounts();
                stage.show();
            }
        });
    }

    private Stage build() {
        // FILTER
        TextField filter = new TextField();
        filter.setPromptText("Filtrar por texto...");
        filter.getStyleClass().add("console-filter");
        filter.textProperty().addListener((o, oldV, newV) -> {
            filterText = newV == null ? "" : newV.toLowerCase(Locale.ROOT);
            rebuild();
        });

        // LEVELS
        HBox levelsRow = new HBox(10);
        for (Logger.Level level : LEVEL_ORDER) {
            CheckBox cb = new CheckBox(key(level) + "(0)");
            cb.setSelected(true);
            cb.getStyleClass().add("console-level");
            cb.selectedProperty().addListener((o, was, now) -> rebuild());
            levelChecks.put(level, cb);
            levelsRow.getChildren().add(cb);
        }

        // ACTIONS
        Button clearBtn = new Button("Limpiar todos los logs");
        clearBtn.getStyleClass().add("console-btn");
        clearBtn.setOnAction(e -> clearAll());
        Button closeBtn = new Button("Cerrar");
        closeBtn.getStyleClass().add("console-btn");
        closeBtn.setOnAction(e -> {
            stage.hide();
            visible = false;
        });
        HBox actionsRow = new HBox(8, clearBtn, closeBtn);

        VBox filterCol = new VBox(4, colHead("FILTRO"), filter);
        VBox levelsCol = new VBox(4, colHead("NIVELES"), levelsRow);
        VBox actionsCol = new VBox(4, colHead("ACCIONES"), actionsRow);
        HBox.setHgrow(filterCol, Priority.ALWAYS);
        HBox cols = new HBox(24, filterCol, levelsCol, actionsCol);
        cols.getStyleClass().add("console-cols");

        logBox = new VBox(2);
        logBox.getStyleClass().add("debug-log");
        scroll = new ScrollPane(logBox);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("console-scroll");

        VBox root = new VBox(6, cols, scroll);
        root.getStyleClass().add("console-root");

        Scene scene = new Scene(root, 880, 520);
        scene.getStylesheets().add(DebugWindow.class.getResource("/css/app.css").toExternalForm());

        Stage window = new Stage();
        window.initStyle(StageStyle.UNDECORATED);
        window.setTitle("VoxeliteLauncher Devtools");
        window.setScene(scene);
        return window;
    }

    private static Label colHead(String text) {
        Label head = new Label(text);
        head.getStyleClass().add("console-col-head");
        return head;
    }

    /** es-AR 2 dígitos + milisegundos, como la consola oficial (`01:17:49.203`). */
    private static String formatTimeMs(long timestamp) {
        LocalDateTime t = LocalDateTime.ofInstant(Instant.ofEpochMilli(timestamp),
            ZoneId.systemDefault());
        return String.format("%02d:%02d:%02d.%03d", t.getHour(), t.getMinute(), t.getSecond(),
            t.getNano() / 1_000_000);
    }

    private static String key(Logger.Level level) {
        return level.name().toLowerCase(Locale.ROOT);
    }

    /** C5: corre en el hilo del emisor — encola en el ring, cuenta el nivel y
     *  solo toca la cola FX si la ventana está visible. */
    private void onLog(Logger.Level level, String name, String message) {
        RingLine line = new RingLine(System.currentTimeMillis(), level, name, message);
        synchronized (ring) {
            RingLine evicted = ring.size() == MAX_LINES ? ring.pollFirst() : null;
            if (evicted != null) {
                counts.merge(evicted.level(), -1, Integer::sum);
            }
            ring.addLast(line);
            counts.merge(level, 1, Integer::sum);
        }
        if (visible) {
            ctx.runLater(() -> {
                appendIfVisible(line);
                updateCounts();
            });
        }
    }

    /** C5: al mostrar, reconstruye la vista desde el ring (fuente de verdad). */
    private void rebuild() {
        if (logBox == null) {
            return;
        }
        List<RingLine> snapshot;
        synchronized (ring) {
            snapshot = List.copyOf(ring);
        }
        logBox.getChildren().clear();
        for (RingLine entry : snapshot) {
            appendIfVisible(entry);
        }
        scroll.setVvalue(1.0);
    }

    /** Filtro activo = nivel encendido + texto presente en mensaje/fuente. */
    private boolean passes(RingLine entry) {
        CheckBox cb = levelChecks.get(entry.level());
        if (cb != null && !cb.isSelected()) {
            return false;
        }
        String filter = filterText;
        if (filter.isEmpty()) {
            return true;
        }
        return entry.message().toLowerCase(Locale.ROOT).contains(filter)
            || entry.source().toLowerCase(Locale.ROOT).contains(filter);
    }

    private void appendIfVisible(RingLine entry) {
        if (passes(entry)) {
            addLine(entry);
        }
    }

    private void addLine(RingLine entry) {
        Label label = new Label(formatTimeMs(entry.timestamp()) + " (" + entry.source() + ") "
            + entry.message());
        label.getStyleClass().add("console-line");
        label.getStyleClass().add("console-line-" + key(entry.level()));
        label.setWrapText(true);
        label.setMaxWidth(Double.MAX_VALUE);
        logBox.getChildren().add(label);
        // C5: cap de líneas visibles — se descartan las más viejas.
        while (logBox.getChildren().size() > MAX_LINES) {
            logBox.getChildren().remove(0);
        }
        scroll.setVvalue(1.0);
    }

    private void clearAll() {
        synchronized (ring) {
            ring.clear();
            counts.clear();
        }
        rebuild();
        updateCounts();
    }

    /** Contadores `nivel(cantidad)` de los checkbox, como la consola oficial. */
    private void updateCounts() {
        EnumMap<Logger.Level, Integer> snapshot;
        synchronized (ring) {
            // EnumMap no tiene copyOf() — el constructor copia el mapa entero.
            snapshot = new EnumMap<>(counts);
        }
        for (Logger.Level level : LEVEL_ORDER) {
            CheckBox cb = levelChecks.get(level);
            if (cb != null) {
                cb.setText(key(level) + "(" + snapshot.getOrDefault(level, 0) + ")");
            }
        }
    }
}