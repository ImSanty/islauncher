package dev.voxelite.launcher.ui;

import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * Popup del launcher (T4.4, `popup.js`): title/content/options con OK;
 * `color` 'red'/'var(--color)'; `background:false` → overlay transparente;
 * `exit:true` → OK cierra el app (gate de splash). T5.5: visual 1:1 del
 * `.popup` original (tab solida 24px, title uppercase con underline, content
 * scrolleable, botón verde con glow; gradientes/blur = aproximación; rework UI
 * solid-dark: overlay modal opaco #121212 en vez del velo rgba original).
 */
public final class Popup {

    private final StackPane overlay = new StackPane();
    private final Label titleLabel = new Label();
    private final Label contentLabel = new Label();
    private final HBox optionsRow = new HBox();
    private final Button okButton = new Button("OK");
    private Runnable onExit;

    private Popup() {
    }

    public static Popup create() {
        Popup p = new Popup();
        p.overlay.getStyleClass().add("popup");
        p.overlay.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
        p.overlay.setAlignment(Pos.CENTER);
        p.overlay.setVisible(false);
        p.overlay.setMouseTransparent(true);
        p.overlay.setStyle("-fx-background-color: #121212;");

        p.titleLabel.getStyleClass().add("popup-title");
        p.contentLabel.getStyleClass().add("popup-content");
        p.contentLabel.setWrapText(true);
        p.okButton.getStyleClass().add("popup-button");
        p.okButton.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(p.okButton, Priority.ALWAYS); /* OK a ancho completo (.popup-options del original) */
        p.optionsRow.getStyleClass().add("popup-options");
        p.optionsRow.getChildren().add(p.okButton);

        // .popup-content del original es overflow auto → ScrollPane con
        // scrollbar fina (popup-scroll); crece hasta el max-height 520 del tab.
        ScrollPane scroll = new ScrollPane(p.contentLabel);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("popup-scroll");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        VBox tab = new VBox(16, p.titleLabel, scroll, p.optionsRow);
        tab.getStyleClass().add("popup-tab");
        p.overlay.getChildren().add(tab);

        p.okButton.setOnAction(e -> {
            if (p.onExit != null) {
                p.onExit.run();
            } else {
                p.close();
            }
        });
        return p;
    }

    public StackPane root() {
        Motion.attachAll(overlay); /* T5.10: hover/press del OK button */
        return overlay;
    }

    public Button okButton() {
        return okButton;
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
        // V1 (PLAN-REPARACION batch 0): un popup transparente SIN botones no
        // debe bloquear el mouse — los popups de progreso ("Iniciando sesión",
        // flow de login Microsoft) dejaban la UI colgada sin salida. El mouse
        // solo se bloquea cuando hay una salida garantizada: fondo modal
        // oscuro u opción OK. Si se pide fondo modal sin options (no ocurre en
        // los call sites actuales), se fuerza la fila OK para no dead-endear.
        boolean blocksMouse = background || options;
        boolean showOptions = options || blocksMouse;
        optionsRow.setVisible(showOptions);
        optionsRow.setManaged(showOptions);
        overlay.setStyle(background
            ? "-fx-background-color: #121212;"
            : "-fx-background-color: transparent;");
        overlay.setVisible(true);
        overlay.setMouseTransparent(!blocksMouse);
        onExit = exit ? () -> System.exit(0) : null;
    }

    public void close() {
        titleLabel.setText("");
        contentLabel.setText("");
        overlay.setVisible(false);
        overlay.setMouseTransparent(true);
        onExit = null;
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
