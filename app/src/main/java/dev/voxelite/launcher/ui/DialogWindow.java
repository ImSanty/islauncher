package dev.voxelite.launcher.ui;

import javafx.scene.Scene;
import javafx.scene.layout.Region;
import javafx.stage.Modality;
import javafx.stage.Stage;

import dev.voxelite.launcher.state.LauncherContext;

/**
 * Ventana modal propia para los popups del launcher (2026-12-23): fuera los
 * overlays sobre el main — cada popup es un Stage con barra nativa tematizada
 * (TitleBarTheme despues del setTitle), surface del tema como fondo y alto
 * computado (la ventana abraza el contenido). Owner = ventana principal;
 * modal=false deja el Stage sin bloqueo (notificaciones de progreso, login).
 */
public final class DialogWindow {

    private final LauncherContext ctx;
    private Stage stage;
    /* initModality solo puede correr antes del PRIMER show; cerrar con la X
       nativa y reabrir re-showeaba con modality seteada → IllegalStateException
       ("Cannot set modality once stage has been set visible", feedback del
       usuario en el picker de importar). La modality se fija una sola vez. */
    private boolean shown;

    public DialogWindow(LauncherContext ctx) {
        this.ctx = ctx;
    }

    public void open(Region content, String title, double width, boolean modal) {
        open(content, title, width, Region.USE_COMPUTED_SIZE, modal);
    }

    /**
     * Variante de alto fijo (settings, 2026-12-23): la ventana NO abraza el
     * contenido — todas las páginas comparten un mismo tamaño fijo y el scroll
     * de la página absorbe el excedente (la más alta se ve casi completa con
     * apenas scroll). `height <= 0` → alto computado (como {@link #open}).
     */
    public void open(Region content, String title, double width, double height, boolean modal) {
        if (stage == null) {
            stage = new Stage();
            stage.initOwner(ctx.shell != null ? ctx.shell.stage() : null);
            stage.setResizable(false);
            Scene scene = new Scene(content, width, height <= 0 ? Region.USE_COMPUTED_SIZE : height);
            scene.getStylesheets().add(DialogWindow.class.getResource("/css/base.css").toExternalForm());
            scene.getStylesheets().add(DialogWindow.class.getResource("/css/app.css").toExternalForm());
            stage.setScene(scene);
        }
        if (!shown) {
            stage.initModality(modal ? Modality.WINDOW_MODAL : Modality.NONE);
            shown = true;
        }
        if (!stage.isShowing()) {
            stage.show();
        }
        stage.setTitle(title);
        stage.toFront();
        TitleBarTheme.applyToStage(stage);
        if (height <= 0) {
            stage.sizeToScene();
        } else {
            stage.setWidth(width);
            stage.setHeight(height);
        }
    }

    /** Re-mide tras cambios de contenido (visibilidad de filas). */
    public void refit() {
        if (stage != null && stage.isShowing()) {
            stage.sizeToScene();
        }
    }

    public void close() {
        if (stage != null) {
            stage.hide();
        }
    }

    public boolean showing() {
        return stage != null && stage.isShowing();
    }

    public Stage stage() {
        return stage;
    }
}