package dev.voxelite.launcher.ui;

import java.io.File;
import java.util.List;

import javafx.animation.FadeTransition;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;

import dev.voxelite.launcher.LauncherApp;
import dev.voxelite.launcher.core.config.ConfigException;
import dev.voxelite.launcher.core.config.LauncherConfig;
import dev.voxelite.launcher.state.LauncherContext;
import dev.voxelite.launcher.update.UpdateChecker;

/**
 * Splash (T4.2, `updateWindow.js`): 400x500 frameless; update check
 * (GitHub `semver` + `.msi` asset), descarga con barra, `msiexec` y exit;
 * gate de config: maintenance → shutdown con countdown, sin conexión → popup
 * `Error` + exit; luego `Inciando el launcher` → AppShell.
 */
public final class SplashWindow {

    private final Stage stage;
    private final LauncherContext ctx;
    private final Popup popup;
    private Label status;
    private ProgressBar bar;

    public SplashWindow(Stage stage, LauncherContext ctx) {
        this.stage = stage;
        this.ctx = ctx;
        ctx.splash = this;
        this.popup = Popup.create(ctx);
    }

    public void start() {
        stage.initStyle(StageStyle.UNDECORATED);
        stage.setTitle("VoxeliteLauncher");

        // logo.png viejo eliminado del repo (decision del usuario 2026-12-19):
        // el splash usa el icon.png del launcher.
        ImageView icon = new ImageView(new Image(SplashWindow.class.getResource("/images/icon.png").toExternalForm()));
        icon.setFitWidth(128);
        icon.setPreserveRatio(true);

        Label message = new Label("Voxelite Launcher");
        message.getStyleClass().add("splash-message");
        Label author = new Label("@SantiAgüero :)");
        author.getStyleClass().add("splash-author");

        status = new Label("Inciando el launcher");
        status.getStyleClass().add("splash-status");
        status.setAlignment(Pos.CENTER);
        status.setWrapText(true);
        status.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);

        bar = new ProgressBar(0);
        bar.setPrefWidth(189); /* .progress del original: 189x10 */
        bar.getStyleClass().add("splash-bar");

        VBox box = new VBox(12, icon, message, author, status, bar);
        box.setAlignment(Pos.CENTER);
        box.getStyleClass().add("splash-box");

        StackPane root = new StackPane(box);
        root.getStyleClass().add("splash-root");

        Scene scene = new Scene(root, 400, 500);
        // T5.1: base.css (GENERADO desde theme.json) va antes que app.css.
        scene.getStylesheets().add(SplashWindow.class.getResource("/css/base.css").toExternalForm());
        scene.getStylesheets().add(SplashWindow.class.getResource("/css/app.css").toExternalForm());
        stage.setScene(scene);
        stage.centerOnScreen();
        stage.show();
        // Puntas redondeadas como Win11 nativo (el splash es UNDECORATED, sin
        // barra → no hereda el frame redondeado; se aplica vía DWM). maxWidth
        // 700 desambigua el título compartido con la ventana principal.
        TitleBarTheme.roundCorners(stage, 700);
        // El splash/update también va al frente al lanzarse (feedback 2026-12-25:
        // quedaba detrás de las demás apps). Al abrirse la main aún no existe,
        // así FindWindow por título devuelve el splash.
        TitleBarTheme.bringToFront(stage);

        // T5.10: fade-in del splash (index.js startAnimation): icon opacity
        // 0→1 en 0.3s a los 100ms; message/author/status 1.5s a los 600ms;
        // barra 0.2s. El .translate (top 180→129) se omite: el port usa layout
        // VBox centrado, no posicionamiento absoluto.
        icon.setOpacity(0);
        fade(icon, 300, 100);
        for (Node node : new Node[] { message, author, status }) {
            node.setOpacity(0);
            fade(node, 1500, 600);
        }
        bar.setOpacity(0);
        fade(bar, 200, 600);

        ctx.exec(this::runFlow);
    }

    private static void fade(Node node, double millis, double delay) {
        FadeTransition f = new FadeTransition(Duration.millis(millis), node);
        f.setFromValue(0);
        f.setToValue(1);
        f.setDelay(Duration.millis(delay));
        f.play();
    }

    private void setStatus(String text) {
        ctx.runLater(() -> status.setText(text));
    }

    private void setBar(double value) {
        ctx.runLater(() -> bar.setProgress(value));
    }

    private void runFlow() {
        try {
            setStatus("Buscando actualizaciones...");
            setBar(0.1);

            // T1.1 (PLAN-OPTIMIZACION): update-check y config remota EN PARALELO
            // (antes eran dos red en serie: ~1 s evitable). El gate de config
            // (maintenance/conexión) se aplica cuando ambas terminan; el update
            // tiene prioridad (si hay update, se instala y se sale sin gate).
            // original: `app.isPackaged` guard → en dev manda `update-not-available`
            // sin red; el check nunca cierra el app.
            String current = LauncherApp.appVersion();
            boolean dev = UpdateChecker.isDev(current);
            java.util.concurrent.atomic.AtomicReference<UpdateChecker.Info> infoRef =
                new java.util.concurrent.atomic.AtomicReference<>();
            java.util.concurrent.atomic.AtomicReference<LauncherConfig> configRef =
                new java.util.concurrent.atomic.AtomicReference<>();
            java.util.concurrent.atomic.AtomicReference<ConfigException> configErrRef =
                new java.util.concurrent.atomic.AtomicReference<>();
            java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(2);
            ctx.exec(() -> {
                try {
                    if (!dev) {
                        infoRef.set(UpdateChecker.check(current));
                    }
                } catch (Exception e) {
                    // no-fatal: un fallo del check se loguea y se continúa (C3/X3)
                    ctx.launcherLog.error("update: fallo el check (" + e.getMessage() + ")");
                } finally {
                    gate.countDown();
                }
            });
            ctx.exec(() -> {
                try {
                    configRef.set(ctx.remote.getConfig());
                } catch (ConfigException e) {
                    configErrRef.set(e);
                } finally {
                    gate.countDown();
                }
            });
            gate.await();

            UpdateChecker.Info info = infoRef.get();
            if (info != null) {
                setStatus("Actualizacion disponible!");
                setBar(0.2);
                boolean launched = false;
                try {
                    UpdateChecker.downloadAndInstall(info.downloadUrl(), (read, total) -> {
                        if (total > 0) {
                            setBar(0.2 + 0.6 * ((double) read) / total);
                        }
                    });
                    launched = true;
                } catch (Exception e) {
                    // C3/X3: fallo de update NO cierra el launcher (contrato
                    // no-fatal del UpdateChecker; el original con electron-
                    // updater seguía arrancando ante fallo de descarga).
                    // Red inestable / GitHub 403 / descarga rota → loguear y
                    // CONTINUAR el arranque.
                    ctx.launcherLog.error("update: fallo la actualizacion (" + e.getMessage()
                        + ") — se continúa el arranque");
                }
                if (launched) {
                    // `quitAndInstall` del original: el instalador desacoplado
                    // ya está lanzado (espera a nuestro PID antes de msiexec —
                    // bug fix 2026-12-19) → salir YA; no esperar al MSI. El
                    // script relanza la versión nueva tras el install (pedido
                    // del usuario 2026-12-19; paridad runAfterFinish).
                    setBar(1.0);
                    ctx.runLater(() -> System.exit(0));
                    return;
                }
            }
            ctx.launcherLog.log(dev ? "update: dev — check omitido"
                : "update: no hay actualizaciones disponibles");

            setBar(0.6);

            ConfigException configErr = configErrRef.get();
            if (configErr != null) {
                // original: `console.error(e)` antes del shutdown — el popup
                // conserva el literal, pero la causa real (p.ej. HTTP 530 del
                // servidor) queda visible en la consola de juego (T4.16).
                ctx.launcherLog.error("config: fallo al obtener la configuracion remota ("
                    + configErr.getMessage() + ", codigo: " + configErr.code() + ")");
                popupOpen("No se detecto una conexion a internet,<br/>Intente de nuevo mas tarde.",
                    true, true);
                shutdown();
                return;
            }

            LauncherConfig config = configRef.get();
            ctx.config = config;
            setBar(1.0);

            if (config.maintenance()) {
                popupOpen(config.maintenanceMessage(), true, false);
                shutdown();
                return;
            }

            // T1.2: el theatre del arranque baja de 2.1 s (sleeps 100+500+500+1000)
            // a 400 ms — el ritmo lo marca la red real, no las esperas fijas.
            setStatus("Inciando el launcher");
            Thread.sleep(400);

            ctx.runLater(() -> {
                Stage main = new Stage();
                AppShell shell = new AppShell(main, ctx);
                shell.init();
                stage.close();
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void popupOpen(String content, boolean background, boolean exit) {
        ctx.runLater(() -> popup.open("Error", content, "red", background, true, exit));
    }

    /** Countdown `Finalizando en Ns` y `System.exit(0)`. */
    private void shutdown() {
        int seconds = 5;
        for (int i = seconds; i >= 0; i--) {
            setStatus("Finalizando en " + i + "s");
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                break;
            }
        }
        ctx.runLater(() -> System.exit(0));
    }
}
