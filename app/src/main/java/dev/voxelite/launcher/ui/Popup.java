package dev.voxelite.launcher.ui;

import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import dev.voxelite.launcher.state.LauncherContext;

/**
 * Popup del launcher (T4.4, `popup.js`): title/content/options con OK;
 * `color` 'red'/'var(--color)'; `background:false` → sin bloqueo del main;
 * `exit:true` → OK cierra el app (gate de splash). 2026-12-23: vive en su
 * propia ventana (DialogWindow) — ya no hay overlay sobre el main; la ventana
 * misma es el recuadro (surface del tema, alto computado).
 */
public final class Popup {

    private final DialogWindow window;
    private final VBox tab;
    private final Label titleLabel = new Label();
    private final Label contentLabel = new Label();
    private final HBox optionsRow = new HBox();
    private final Button okButton = new Button("OK");
    private Runnable onExit;

    private Popup(LauncherContext ctx) {
        window = new DialogWindow(ctx);

        titleLabel.getStyleClass().add("popup-title");
        contentLabel.getStyleClass().add("popup-content");
        contentLabel.setWrapText(true);
        okButton.getStyleClass().add("popup-button");
        okButton.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(okButton, Priority.ALWAYS); /* OK a ancho completo (.popup-options del original) */
        optionsRow.getStyleClass().add("popup-options");
        optionsRow.getChildren().add(okButton);

        // .popup-content del original es overflow auto → ScrollPane con
        // scrollbar fina (popup-scroll); max-height acota contenido largo.
        ScrollPane scroll = new ScrollPane(contentLabel);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("popup-scroll");
        scroll.setMaxHeight(260);
        VBox.setVgrow(scroll, Priority.ALWAYS);

        tab = new VBox(16, titleLabel, scroll, optionsRow);
        tab.getStyleClass().add("dialog-window");
        Motion.attachAll(tab);

        okButton.setOnAction(e -> {
            if (onExit != null) {
                onExit.run();
            } else {
                close();
            }
        });
    }

    public static Popup create(LauncherContext ctx) {
        return new Popup(ctx);
    }

    public Button okButton() {
        return okButton;
    }

    public boolean showing() {
        return window.showing();
    }

    /** Accessores para los smoke tests de UI (T7.2). */
    public Label titleLabel() {
        return titleLabel;
    }

    public Label contentLabel() {
        return contentLabel;
    }

    /** `openPopup(titulo, contenido, color, background, options, exit)`. */
    public void open(String title, String content, String color, boolean background,
        boolean options, boolean exit) {
        // El original tiñe SOLO .popup-content (info.color, default #e21212);
        // .popup-title hereda el var(--color) del body. El text-transform:
        // uppercase del CSS original va en código (JavaFX no lo tiene).
        String css = "red".equals(color) ? "#e21212"
            : ("var(--color)".equals(color) ? hex(Theme.paint("color")) : "#e21212");
        titleLabel.setText(title == null ? "" : title.toUpperCase());
        contentLabel.setText(htmlToText(content));
        contentLabel.setStyle("-fx-text-fill: " + css + ";");
        // V1 (PLAN-REPARACION batch 0): los popups de progreso ("Iniciando
        // sesion", flow de login Microsoft) no deben bloquear la UI; el modal
        // solo cuando hay fondo u opcion OK (salida garantizada).
        boolean blocksMouse = background || options;
        boolean showOptions = options || blocksMouse;
        optionsRow.setVisible(showOptions);
        optionsRow.setManaged(showOptions);
        onExit = exit ? () -> System.exit(0) : null;
        window.open(tab, title == null ? "" : title, 460, blocksMouse);
    }

    public void close() {
        titleLabel.setText("");
        contentLabel.setText("");
        onExit = null;
        window.close();
    }

    /** Contenido HTML del original → texto (`<br>` → \n, tags recortados). */
    public static String htmlToText(String html) {
        if (html == null) {
            return "";
        }
        String t = html.replace("</br>", "\n").replace("<br/>", "\n").replace("<br>", "\n");
        t = t.replaceAll("</div>", "\n").replaceAll("<div[^>]*>", "\n");
        t = t.replaceAll("</p>", "\n").replaceAll("<p[^>]*>", "\n");
        t = t.replaceAll("<span[^>]*>", "").replace("</span>", "");
        t = t.replace("<b>", "").replace("</b>", "");
        t = t.replace("&quot;", "\"").replace("&#39;", "'")
            .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">");
        t = t.replaceAll("\n{2,}", "\n");
        return t.trim();
    }

    /** Color → "#rrggbb" (toString() de JavaFX emite 0xRRGGBBAA, inválido en CSS). */
    private static String hex(javafx.scene.paint.Color c) {
        return String.format("#%02X%02X%02X", (int) (c.getRed() * 255),
            (int) (c.getGreen() * 255), (int) (c.getBlue() * 255));
    }
}