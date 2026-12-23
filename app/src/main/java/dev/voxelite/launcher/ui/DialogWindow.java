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

    public DialogWindow(LauncherContext ctx) {
        this.ctx = ctx;
    }

    public void open(Region content, String title, double width, boolean modal) {
        if (stage == null) {
            stage = new Stage();
            stage.initOwner(ctx.shell != null ? ctx.shell.stage() : null);
            stage.setResizable(false);
            Scene scene = new Scene(content, width, Region.USE_COMPUTED_SIZE);
            scene.getStylesheets().add(DialogWindow.class.getResource("/css/base.css").toExternalForm());
            scene.getStylesheets().add(DialogWindow.class.getResource("/css/app.css").toExternalForm());
            stage.setScene(scene);
        }
        if (!stage.isShowing()) {
            stage.initModality(modal ? Modality.WINDOW_MODAL : Modality.NONE);
            stage.show();
        }
        stage.setTitle(title);
        stage.toFront();
        TitleBarTheme.applyToStage(stage);
        stage.sizeToScene();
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