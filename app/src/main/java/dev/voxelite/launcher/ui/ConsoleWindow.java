package dev.voxelite.launcher.ui;

import java.util.Map;

import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.input.DataFormat;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

/**
 * Ventana de consola (T4.9): 880x560 min 540x360 frameless; estados
 * preparing/download/verifying/running/closed/error con color e indicador,
 * meta chips, append + auto-scroll, copy/clear/close; al abrir restaura el
 * estado del buffer (`ConsoleUi`).
 */
public final class ConsoleWindow {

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
        window.initStyle(StageStyle.UNDECORATED);
        window.setTitle("Voxelite Launcher");

        Label pill = new Label("Voxelite");
        pill.getStyleClass().add("console-pill");
        Label header = new Label("Consola de juego");
        header.getStyleClass().add("console-header");
        statusText = new Label("Esperando lanzamiento...");
        statusText.getStyleClass().add("console-status-text");

        Button copyBtn = new Button("Copiar todo");
        copyBtn.getStyleClass().add("console-btn");
        Button clearBtn = new Button("Limpiar");
        clearBtn.getStyleClass().add("console-btn");
        Button closeBtn = new Button("Cerrar");
        closeBtn.getStyleClass().add("console-btn");

        copyBtn.setOnAction(e -> {
            javafx.scene.input.Clipboard clipboard = javafx.scene.input.Clipboard.getSystemClipboard();
            clipboard.setContent(Map.of(DataFormat.PLAIN_TEXT, shim.ctx.consoleUi.copyText()));
            statusText.setText("Logs copiados al portapapeles");
            shim.ctx.schedule(() -> shim.ctx.runLater(
                () -> statusText.setText("Esperando lanzamiento...")), 1500);
        });
        clearBtn.setOnAction(e -> {
            shim.ctx.consoleUi.clear();
            logBox.getChildren().clear();
        });
        closeBtn.setOnAction(e -> closeWindow());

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

        VBox headerRow = new VBox(2, pill, header, statusText);
        headerRow.getStyleClass().add("console-head");
        javafx.scene.layout.HBox toolbar = new javafx.scene.layout.HBox(8, copyBtn, clearBtn, closeBtn);
        toolbar.getStyleClass().add("console-toolbar");
        javafx.scene.layout.HBox statusRow = new javafx.scene.layout.HBox(6, indicator, statusLabel);
        javafx.scene.layout.HBox chipsRow = new javafx.scene.layout.HBox(12, metaInstance, metaVersion, metaAccount);

        VBox root = new VBox(8, headerRow, toolbar, statusRow, chipsRow, scroll);
        root.getStyleClass().add("console-root");

        Scene scene = new Scene(root, 880, 560);
        scene.getStylesheets().add(ConsoleWindow.class.getResource("/css/app.css").toExternalForm());
        window.setScene(scene);
        window.setMinWidth(540);
        window.setMinHeight(360);
        return window;
    }

    private void rebuildLog() {
        logBox.getChildren().clear();
        for (ConsoleUi.LogEntry entry : shim.ctx.consoleUi.entries()) {
            addLine(entry);
        }
    }

    private void syncLog() {
        shim.ctx.runLater(() -> {
            int size = logBox.getChildren().size();
            var entries = shim.ctx.consoleUi.entries();
            for (int i = size; i < entries.size(); i++) {
                addLine(entries.get(i));
            }
            scroll.setVvalue(1.0);
        });
    }

    private void addLine(ConsoleUi.LogEntry entry) {
        Label line = new Label(ConsoleUi.formatTime(entry.timestamp()) + " (" + entry.source() + ") "
            + entry.message());
        line.getStyleClass().add("console-line");
        line.getStyleClass().add("console-line-" + entry.level());
        line.setWrapText(true);
        line.setMaxWidth(Double.MAX_VALUE);
        logBox.getChildren().add(line);
    }

    private void syncClear() {
        shim.ctx.runLater(() -> logBox.getChildren().clear());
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
