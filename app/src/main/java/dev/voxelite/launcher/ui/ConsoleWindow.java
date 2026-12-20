package dev.voxelite.launcher.ui;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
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
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Line;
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
    // T2.1: el buffer se trima (ArrayDeque acotado) → el índice ya no sirve;
    // se drena por `seq` monotónico. T2.2: syncLog se coalesce (una sola
    // pasada FX por ráfaga de logs, no una por línea).
    private long lastSeenSeq;
    private final java.util.concurrent.atomic.AtomicBoolean syncQueued =
        new java.util.concurrent.atomic.AtomicBoolean();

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
        // T1.3: las fuentes de la consola se cargan acá (perezosa) — el
        // arranque ya no paga los 6 ttf (~480 KB) si la consola no se abre.
        Fonts.loadConsoleFonts();
        Stage window = new Stage();
        /* T5.12: el original titula la ventana "Voxelite Console"
           (console.html <title>); además desambigua la captura frente a la
           ventana principal, que comparte proceso. */
        window.setTitle("Voxelite Console");

        // T5.9: 1:1 de console.html/console.css — drag strip decorativo
        // (aria-hidden en el original; el drag lo gestiona la barra nativa),
        // header con pill uppercase + título + status-text, toolbar de iconos
        // (copy/clear; el close del original queda cubierto por la barra
        // nativa, decisión T5.3), meta chips, status con indicador y log.
        Label pill = new Label("VOXELITE"); /* text-transform del original */
        pill.getStyleClass().add("console-pill");
        Label header = new Label("Consola de juego");
        header.getStyleClass().add("console-title-strong");
        statusText = new Label("Esperando lanzamiento...");
        statusText.getStyleClass().add("console-status-text");
        VBox titleBlock = new VBox(header, statusText);
        HBox titleRow = new HBox(12, pill, titleBlock);
        titleRow.getStyleClass().add("console-title");

        // drag strip: pill 36px + grip 64x4 con dos edges 44x4 a ±7 (VBox(3))
        Region gripCenter = new Region();
        gripCenter.getStyleClass().add("console-grip");
        Region gripTop = new Region();
        gripTop.getStyleClass().addAll("console-grip", "console-grip-edge");
        Region gripBottom = new Region();
        gripBottom.getStyleClass().addAll("console-grip", "console-grip-edge");
        VBox gripStack = new VBox(3, gripTop, gripCenter, gripBottom);
        StackPane gripBox = new StackPane(gripStack);
        HBox dragStrip = new HBox(gripBox);
        dragStrip.getStyleClass().add("console-drag-strip");
        VBox.setMargin(dragStrip, new Insets(0, 0, 20, 0)); /* margin 20px */

        // T4.15: toolbar al estilo de la consola "game output" del oficial
        // (filtro/niveles); los botones copy/clear son icon-buttons 36px del
        // original (los iconos eran CSS ::before/::after → shapes JavaFX).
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

        Button copyBtn = new Button();
        copyBtn.setGraphic(copyIcon());
        copyBtn.setTooltip(new javafx.scene.control.Tooltip("Copiar todo"));
        copyBtn.getStyleClass().add("console-toolbar-btn");
        Button clearBtn = new Button();
        clearBtn.setGraphic(crossIcon());
        clearBtn.setTooltip(new javafx.scene.control.Tooltip("Limpiar"));
        clearBtn.getStyleClass().add("console-toolbar-btn");

        copyBtn.setOnAction(e -> {
            Clipboard clipboard = Clipboard.getSystemClipboard();
            clipboard.setContent(Map.of(DataFormat.PLAIN_TEXT, shim.ctx.consoleUi.copyText()));
            statusText.setText("Logs copiados al portapapeles");
            shim.ctx.schedule(() -> shim.ctx.runLater(
                () -> statusText.setText(shim.ctx.consoleUi.label())), 1500);
        });
        clearBtn.setOnAction(e -> shim.ctx.consoleUi.clear());

        HBox toolbar = new HBox(8, copyBtn, clearBtn);
        toolbar.getStyleClass().add("console-actions");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox headerRow = new HBox(16, titleRow, spacer, toolbar);
        headerRow.getStyleClass().add("console-header");
        headerRow.setAlignment(Pos.CENTER_LEFT);

        VBox filterCol = new VBox(4, colHead("FILTRO"), filter);
        VBox levelsCol = new VBox(4, colHead("NIVELES"), levelsRow);
        HBox cols = new HBox(24, filterCol, levelsCol);
        cols.getStyleClass().add("console-cols");

        indicator = new Region();
        indicator.setMinSize(14, 14); /* .status-indicator 14px */
        indicator.setPrefSize(14, 14);
        indicator.getStyleClass().add("console-indicator");
        statusLabel = new Label("Sin actividad");
        statusLabel.getStyleClass().add("console-status-label");
        HBox statusRow = new HBox(12, indicator, statusLabel);
        statusRow.getStyleClass().add("console-status");
        VBox.setMargin(statusRow, new Insets(0, 0, 18, 0));

        // .meta-chip del original: "Instancia — <b>valor</b>" → label muted +
        // valor con clase propia (syncState escribe solo el valor)
        metaInstance = metaChip("Instancia — ");
        metaVersion = metaChip("Versión — ");
        metaAccount = metaChip("Cuenta — ");
        HBox chipsRow = new HBox(12, metaInstance.getParent(), metaVersion.getParent(),
            metaAccount.getParent());
        chipsRow.getStyleClass().add("console-meta");
        VBox.setMargin(chipsRow, new Insets(18, 0, 8, 0));

        logBox = new VBox(2);
        logBox.getStyleClass().add("console-log");
        scroll = new ScrollPane(logBox);
        scroll.setFitToWidth(true);
        scroll.setPrefHeight(460);
        scroll.getStyleClass().add("console-scroll");
        // Ventana escalable: el log ocupa el espacio extra al agrandarla.
        VBox.setVgrow(scroll, Priority.ALWAYS);

        VBox root = new VBox(dragStrip, headerRow, cols, chipsRow, statusRow, scroll);
        root.getStyleClass().add("console-root");
        Motion.attachAll(root); /* T5.10: hover/press de los icon-buttons */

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

    /** .meta-chip: "Prefijo — " muted + valor bold-ish (el <b> del original).
     *  El prefix lleva clase propia: la regla genérica Label de app.css gana
     *  a la herencia del -fx-text-fill del chip. */
    private Label metaChip(String prefix) {
        Label muted = new Label(prefix);
        muted.getStyleClass().add("console-chip-muted");
        Label value = new Label("");
        value.getStyleClass().add("console-chip-value");
        HBox chip = new HBox(4, muted, value);
        chip.getStyleClass().add("console-chip");
        return value;
    }

    /** .icon-copy del original (dos boxes 2px superpuestos) → shapes JavaFX. */
    private static Node copyIcon() {
        Region outer = new Region();
        outer.getStyleClass().add("console-icon-copy-outer");
        outer.setTranslateX(2);
        outer.setTranslateY(-2);
        Region inner = new Region();
        inner.getStyleClass().add("console-icon-copy-inner");
        StackPane box = new StackPane(inner, outer);
        box.getStyleClass().add("console-icon");
        return box;
    }

    /** .icon-clear/.icon-close del original (dos líneas 2px cruzadas). */
    private static Node crossIcon() {
        Line a = new Line(2, 2, 12, 12);
        Line b = new Line(2, 12, 12, 2);
        a.getStyleClass().add("console-icon-line");
        b.getStyleClass().add("console-icon-line");
        StackPane box = new StackPane(a, b);
        box.getStyleClass().add("console-icon");
        return box;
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
        List<ConsoleUi.LogEntry> passing = new ArrayList<>();
        long maxSeq = 0;
        for (ConsoleUi.LogEntry entry : entries) {
            counts.merge(entry.level(), 1, Integer::sum);
            if (entry.seq() > maxSeq) {
                maxSeq = entry.seq();
            }
            if (passes(entry)) {
                passing.add(entry);
            }
        }
        lastSeenSeq = maxSeq;
        appendLines(passing);
        updateCounts();
        scroll.setVvalue(1.0);
    }

    /**
     * T2.2: syncLog se coalesce — una sola pasada FX por ráfaga de logs (antes
     * era una runLater POR línea). El CAS asegura que mientras hay un drain
     * encolado, los logs nuevos no encolan más; al correr el drain se re-arma
     * la bandera, así que lo llegado durante el drain se drena en la pasada
     * siguiente (idempotente por `seq`).
     */
    private void syncLog() {
        if (!syncQueued.compareAndSet(false, true)) {
            return;
        }
        shim.ctx.runLater(() -> {
            syncQueued.set(false);
            drainLog();
        });
    }

    private void drainLog() {
        List<ConsoleUi.LogEntry> entries = shim.ctx.consoleUi.entries();
        List<ConsoleUi.LogEntry> passing = new ArrayList<>();
        for (ConsoleUi.LogEntry entry : entries) {
            if (entry.seq() <= lastSeenSeq) {
                continue;
            }
            counts.merge(entry.level(), 1, Integer::sum);
            if (passes(entry)) {
                passing.add(entry);
            }
            lastSeenSeq = entry.seq();
        }
        if (passing.isEmpty()) {
            return;
        }
        appendLines(passing);
        updateCounts();
        scroll.setVvalue(1.0);
    }

    /**
     * T2.2: la animación logReveal (220 ms por línea) solo se aplica en
     * ráfagas chicas (≤ {@link #REVEAL_BATCH}); en append masivo (stdout del
     * juego) se agregan sin animar — evita el churn de timelines FX.
     */
    private static final int REVEAL_BATCH = 20;

    private void appendLines(List<ConsoleUi.LogEntry> passing) {
        boolean animate = passing.size() <= REVEAL_BATCH;
        for (ConsoleUi.LogEntry entry : passing) {
            addLine(entry, animate);
        }
    }

    /** .log-line del original: grid time(90px) + source(110px uppercase) +
     *  message; el color del nivel va SOLO al message (log-error/warn/stdout/
     *  status del original). El formatTime con ms es del port (T4.15). */
    private void addLine(ConsoleUi.LogEntry entry, boolean animate) {
        Label time = new Label(formatTimeMs(entry.timestamp()));
        time.getStyleClass().add("console-time");
        Label source = new Label(entry.source().toUpperCase()); /* text-transform */
        source.getStyleClass().add("console-source");
        Label message = new Label(entry.message());
        message.getStyleClass().add("console-message");
        message.setWrapText(true);
        message.setMaxWidth(Double.MAX_VALUE);
        HBox line = new HBox(12, time, source, message);
        line.getStyleClass().add("console-line");
        line.getStyleClass().add("console-line-" + entry.level());
        line.setAlignment(Pos.TOP_LEFT);
        HBox.setHgrow(message, Priority.ALWAYS);
        logBox.getChildren().add(line);
        if (animate) {
            Motion.reveal(line); /* logReveal 220ms del original */
        }
    }

    private void syncClear() {
        shim.ctx.runLater(() -> {
            logBox.getChildren().clear();
            counts.clear();
            lastSeenSeq = 0;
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
            statusText.setText(ui.label()); /* .status-text del original = label */
            // T5.12: las 3 referencias son el label del VALOR (el prefijo va
            // en el label muted del chip); repetir el prefijo duplicaba el texto.
            metaInstance.setText(ui.metaValue("instance"));
            metaVersion.setText(ui.metaValue("version"));
            metaAccount.setText(ui.metaValue("account"));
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