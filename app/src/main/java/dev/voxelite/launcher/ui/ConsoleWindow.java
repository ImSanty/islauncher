package dev.voxelite.launcher.ui;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.DataFormat;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * Ventana de consola de juego (T4.9, T4.15): 880x560 min 540x360 con barra
 * de título nativa de Windows (minimizar/maximizar/cerrar) y escalable;
 * estados preparing/download/verifying/running/closed/error con color e
 * indicador, meta chips, append + auto-scroll, copy/clear; al abrir
 * restaura el estado del buffer (`ConsoleUi`).
 *
 * T4.15: UI al estilo de la consola "game output" del launcher oficial de
 * MC — columnas FILTRO (filtro de texto), NIVELES (checkboxes con contador
 * vivo por nivel) y ACCIONES — y líneas `hh:mm:ss.SSS (fuente) mensaje`
 * con color por nivel. El filtro y los checkboxes reconstruyen la vista
 * desde el buffer de `ConsoleUi` sin perder estado/meta.
 *
 * T4.16: además de los logs del launch, esta es la única consola del
 * launcher — los `Logger` del backend (update, config remota, workers,
 * Discord IPC) llegan acá vía el puente Logger→ConsoleUi registrado en
 * `LauncherContext`; el historial es ilimitado y sobrevive ocultar/mostrar.
 */
public final class ConsoleWindow {

    /**
     * Niveles que emite la consola de juego: los del launch
     * (HomePanel.consoleLog: status/info/stdout) más los del backend
     * (puente Logger→ConsoleUi en LauncherContext: warn/error/info).
     */
    private static final String[] LEVEL_KEYS = { "status", "info", "stdout", "warn", "error" };

    private final LauncherContextShim shim;
    private Stage stage;
    private Label statusText;
    private Label statusLabel;
    private Region indicator;
    private Label metaInstance;
    private Label metaVersion;
    private Label metaAccount;
    private VBox logBox;
    private ScrollPane scroll;

    // T4.15: toolbar estilo oficial. counts/levelChecks/lastSeen solo se
    // tocan desde el hilo FX (hooks, listeners y botones); filterText lo
    // escribe el listener del TextField.
    private final Map<String, CheckBox> levelChecks = new HashMap<>();
    private final Map<String, Integer> counts = new HashMap<>();
    private volatile String filterText = "";
    private int lastSeen = 0;

    public ConsoleWindow(dev.voxelite.launcher.state.LauncherContext ctx) {
        this.shim = new LauncherContextShim(ctx);
    }

    /** Ventana de consola visible (para el harness E2E). */
    public boolean isOpen() {
        return stage != null && stage.isShowing();
    }

    /** `ensureConsoleWindow(meta)` + `openConsole(focus:true)`. */
    public void open(boolean focus, Map<String, String> meta) {
        shim.ctx.runLater(() -> {
            if (meta != null) {
                shim.ctx.consoleUi.state(null, null, meta);
            }
            if (stage == null) {
                stage = build();
            }
            shim.ctx.consoleUi.hooks(this::syncLog, this::syncState, this::syncClear);
            statusText.setText("Esperando lanzamiento...");
            rebuildLog();
            syncState();
            stage.show();
            if (focus) {
                stage.requestFocus();
            }
        });
    }

    public void closeWindow() {
        shim.ctx.runLater(() -> {
            shim.ctx.consoleUi.clearHooks();
            if (stage != null) {
                stage.hide();
            }
        });
    }

    private Stage build() {
        Stage window = new Stage();
        window.setTitle("Voxelite Launcher");

        Label pill = new Label("Voxelite");
        pill.getStyleClass().add("console-pill");
        Label header = new Label("Consola de juego");
        header.getStyleClass().add("console-header");
        statusText = new Label("Esperando lanzamiento...");
        statusText.getStyleClass().add("console-status-text");

        // T4.15: toolbar al estilo de la consola "game output" del oficial.
        TextField filter = new TextField();
        filter.setPromptText("Filtrar por texto...");
        filter.getStyleClass().add("console-filter");
        filter.textProperty().addListener((o, oldV, newV) -> {
            filterText = newV == null ? "" : newV.toLowerCase(Locale.ROOT);
            rebuildLog();
        });

        HBox levelsRow = new HBox(10);
        for (String key : LEVEL_KEYS) {
            CheckBox cb = new CheckBox(key + "(0)");
            cb.setSelected(true);
            cb.getStyleClass().add("console-level");
            cb.selectedProperty().addListener((o, was, now) -> rebuildLog());
            levelChecks.put(key, cb);
            levelsRow.getChildren().add(cb);
        }

        Button copyBtn = new Button("Copiar todo");
        copyBtn.getStyleClass().add("console-btn");
        Button clearBtn = new Button("Limpiar");
        clearBtn.getStyleClass().add("console-btn");

        copyBtn.setOnAction(e -> {
            Clipboard clipboard = Clipboard.getSystemClipboard();
            clipboard.setContent(Map.of(DataFormat.PLAIN_TEXT, shim.ctx.consoleUi.copyText()));
            statusText.setText("Logs copiados al portapapeles");
            shim.ctx.schedule(() -> shim.ctx.runLater(
                () -> statusText.setText("Esperando lanzamiento...")), 1500);
        });
        clearBtn.setOnAction(e -> shim.ctx.consoleUi.clear());

        VBox filterCol = new VBox(4, colHead("FILTRO"), filter);
        VBox levelsCol = new VBox(4, colHead("NIVELES"), levelsRow);
        VBox actionsCol = new VBox(4, colHead("ACCIONES"),
            new HBox(8, copyBtn, clearBtn));
        HBox.setHgrow(filterCol, Priority.ALWAYS);
        HBox cols = new HBox(24, filterCol, levelsCol, actionsCol);
        cols.getStyleClass().add("console-cols");

        indicator = new Region();
        indicator.setMinSize(12, 12);
        indicator.setPrefSize(12, 12);
        indicator.getStyleClass().add("console-indicator");
        statusLabel = new Label("Sin actividad");
        statusLabel.getStyleClass().add("console-status-label");

        metaInstance = new Label("Instancia — -");
        metaVersion = new Label("Versión — -");
        metaAccount = new Label("Cuenta — -");
        for (Label chip : new Label[] { metaInstance, metaVersion, metaAccount }) {
            chip.getStyleClass().add("console-chip");
        }

        logBox = new VBox(2);
        logBox.getStyleClass().add("console-log");
        scroll = new ScrollPane(logBox);
        scroll.setFitToWidth(true);
        scroll.setPrefHeight(460);
        scroll.getStyleClass().add("console-scroll");
        // Ventana escalable: el log ocupa el espacio extra al agrandarla.
        VBox.setVgrow(scroll, Priority.ALWAYS);

        VBox headerRow = new VBox(2, pill, header, statusText);
        headerRow.getStyleClass().add("console-head");
        HBox statusRow = new HBox(6, indicator, statusLabel);
        HBox chipsRow = new HBox(12, metaInstance, metaVersion, metaAccount);

        VBox root = new VBox(8, headerRow, cols, statusRow, chipsRow, scroll);
        root.getStyleClass().add("console-root");

        Scene scene = new Scene(root, 880, 560);
        // T5.1: base.css (GENERADO desde theme.json) va antes que app.css.
        scene.getStylesheets().add(ConsoleWindow.class.getResource("/css/base.css").toExternalForm());
        scene.getStylesheets().add(ConsoleWindow.class.getResource("/css/app.css").toExternalForm());
        window.setScene(scene);
        window.setMinWidth(540);
        window.setMinHeight(360);
        // Barra de título nativa con el tema del SO — misma lógica que la
        // ventana principal (TitleBarTheme); vale para cualquier ventana nueva.
        TitleBarTheme.applyToStage(window);
        // La X de la barra de título nativa oculta la ventana: se limpian
        // los hooks igual que en closeWindow() para que los logs no sigan
        // encolando runLater contra una ventana oculta.
        window.setOnHidden(e -> shim.ctx.consoleUi.clearHooks());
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

    /** Filtro activo = nivel encendido + texto presente en mensaje/fuente. */
    private boolean passes(ConsoleUi.LogEntry entry) {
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

    private void rebuildLog() {
        if (logBox == null) {
            return;
        }
        counts.clear();
        List<ConsoleUi.LogEntry> entries = shim.ctx.consoleUi.entries();
        logBox.getChildren().clear();
        for (ConsoleUi.LogEntry entry : entries) {
            counts.merge(entry.level(), 1, Integer::sum);
            if (passes(entry)) {
                addLine(entry);
            }
        }
        lastSeen = entries.size();
        updateCounts();
        scroll.setVvalue(1.0);
    }

    private void syncLog() {
        shim.ctx.runLater(() -> {
            List<ConsoleUi.LogEntry> entries = shim.ctx.consoleUi.entries();
            for (int i = lastSeen; i < entries.size(); i++) {
                ConsoleUi.LogEntry entry = entries.get(i);
                counts.merge(entry.level(), 1, Integer::sum);
                if (passes(entry)) {
                    addLine(entry);
                }
            }
            lastSeen = entries.size();
            updateCounts();
            scroll.setVvalue(1.0);
        });
    }

    private void addLine(ConsoleUi.LogEntry entry) {
        Label line = new Label(formatTimeMs(entry.timestamp()) + " (" + entry.source() + ") "
            + entry.message());
        line.getStyleClass().add("console-line");
        line.getStyleClass().add("console-line-" + entry.level());
        line.setWrapText(true);
        line.setMaxWidth(Double.MAX_VALUE);
        logBox.getChildren().add(line);
    }

    private void syncClear() {
        shim.ctx.runLater(() -> {
            logBox.getChildren().clear();
            counts.clear();
            lastSeen = 0;
            updateCounts();
        });
    }

    /** Contadores `nivel(cantidad)` de los checkbox, como la consola oficial. */
    private void updateCounts() {
        for (String key : LEVEL_KEYS) {
            CheckBox cb = levelChecks.get(key);
            if (cb != null) {
                cb.setText(key + "(" + counts.getOrDefault(key, 0) + ")");
            }
        }
    }

    private void syncState() {
        shim.ctx.runLater(() -> {
            ConsoleUi ui = shim.ctx.consoleUi;
            String color = ui.color();
            indicator.setStyle("-fx-background-color: " + color + "; -fx-background-radius: 8;"
                + " -fx-effect: dropshadow(gaussian, " + color + ", 18, 0.3, 0, 0);");
            statusLabel.setText(ui.label());
            statusLabel.setStyle("-fx-text-fill: " + color + ";");
            metaInstance.setText("Instancia — " + ui.metaValue("instance"));
            metaVersion.setText("Versión — " + ui.metaValue("version"));
            metaAccount.setText("Cuenta — " + ui.metaValue("account"));
        });
    }

    /** Refringido para no importar state desde el paquete ui (circularidad). */
    private static final class LauncherContextShim {
        final dev.voxelite.launcher.state.LauncherContext ctx;

        LauncherContextShim(dev.voxelite.launcher.state.LauncherContext ctx) {
            this.ctx = ctx;
        }
    }
}