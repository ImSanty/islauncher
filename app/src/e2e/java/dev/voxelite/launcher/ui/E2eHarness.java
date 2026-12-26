package dev.voxelite.launcher.ui;

import java.awt.Robot;
import java.awt.event.InputEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import com.google.gson.JsonObject;

import javafx.event.ActionEvent;
import javafx.geometry.Bounds;
import javafx.geometry.Point3D;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TextField;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.PickResult;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;

import dev.voxelite.launcher.state.LauncherContext;
import dev.voxelite.launcher.ui.panels.HomePanel;
import dev.voxelite.launcher.ui.panels.LoginPanel;
import dev.voxelite.launcher.ui.panels.SettingsPanel;

/**
 * M6 (PLAN-REPARACION batch 3): harness E2E de la Verificación Fase 4,
 * gateado por `-Dapp.e2e=run1|run2`. Vive en el sourceset `e2e` → NO se
 * empaqueta en el jar de producción (app.jar/jpackage); AppShell lo carga
 * por reflexión cuando la property está setea (AppShell.init).
 *
 * Un robot clickea la UI real (centro de `getBoundsOnScreen`) y el shell
 * emite markers `E2E <stage>` en stdout para el orquestador (tools/e2e.sh).
 */
public final class E2eHarness {

    private final AppShell shell;
    private final LauncherContext ctx;

    private E2eHarness(AppShell shell) {
        this.shell = shell;
        this.ctx = shell.ctx;
    }

    /** Entrada por reflexión desde AppShell (la clase vive en otro sourceset). */
    public static void run(AppShell shell, String mode) {
        new E2eHarness(shell).runE2e(mode);
    }

    private void runE2e(String mode) {
        try {
            Robot robot = new Robot();
            robot.setAutoWaitForIdle(true);
            if ("shots".equals(mode)) {
                e2eShots();
            } else if ("dlshot".equals(mode)) {
                e2eDlShot();
            } else if ("statusshot".equals(mode)) {
                e2eStatusShot();
            } else if ("switchshot".equals(mode)) {
                e2eSwitchShot();
            } else if ("formshot".equals(mode)) {
                e2eFormShot();
            } else if ("editshot".equals(mode)) {
                e2eEditShot();
            } else if ("aboutshot".equals(mode)) {
                e2eAboutShot();
            } else if ("importshot".equals(mode)) {
                e2eImportShot();
            } else if ("importlogshot".equals(mode)) {
                e2eImportLogShot();
            } else if ("deletetwo".equals(mode)) {
                e2eDeleteTwo();
            } else if ("menutwo".equals(mode)) {
                e2eMenuTwo();
            } else if ("run2".equals(mode)) {
                e2eRun2();
            } else {
                e2eRun1(robot);
            }
            e2eMarker("done");
            ctx.runLater(() -> System.exit(0));
        } catch (Throwable t) {
            ctx.launcherLog.error("E2E: " + t);
            ctx.runLater(() -> System.exit(1));
        }
    }

    /** aboutshot (2026-12-26, pedido usuario): captura de "Acerca de esta
     *  app" (version real + logo a sangre) sin login ni lanzamiento. */
    private void e2eAboutShot() throws Exception {
        if (!waitFor(() -> ui(() -> panelVisible("home")), 60000)) {
            e2eMarker("FAIL home-visible");
            return;
        }
        Thread.sleep(1200); /* fades de splash terminados */
        ui(() -> shell.openSettingsWindow(null));
        if (waitFor(() -> ui(() -> shell.settingsWindowVisible()), 8000)) {
            clickFX(shell.settingsPanel.navItemById("credits"));
            Thread.sleep(600);
            shotWin("Configuración", "13-settings-credits.png");
            /* check manual (2026-12-26): sin popup — en dev el check devuelve
               null → el boton pasa a "Sin actualizaciones" por 2.5s. */
            clickFX(shell.settingsPanel.updateButton());
            if (waitFor(() -> ui(() -> "Sin actualizaciones"
                    .equals(shell.settingsPanel.updateButton().getText())), 8000)) {
                Thread.sleep(300);
                shotWin("Configuración", "15-update-noupdate.png");
            }
        }
        e2eMarker("aboutshot-ok");
    }

    /**
     * T5.12: modo `shots` — navegación + capturas de paridad (e2e-shots/),
     * SIN lanzar el juego y SIN mutar config (la consola se abre vía
     * `consoleWindow.open`, no vía consoleWindowBtn que escribe consoleMode).
     * El original se captura aparte (CDP sobre electron + shotwin).
     */
    private void e2eShots() throws Exception {
        Robot robot = new Robot();
        robot.setAutoWaitForIdle(true);
        if (!waitFor(() -> ui(() -> panelVisible("home")), 60000)) {
            e2eMarker("FAIL home-visible");
            return;
        }
        Thread.sleep(1200); /* fades de splash/T5.10 terminados */
        shotWin("VoxeliteLauncher", "12-home.png");

        /* Novedades (rediseño 2026-12-23): accordion en ventana propia → shot
           del dialog con la primera card expandeda y las demás colapsadas. */
        clickFX(shell.homePanel.newsPill());
        if (waitFor(() -> ui(() -> shell.homePanel.newsDialog() != null
            && shell.homePanel.newsDialog().showing()), 8000)) {
            Thread.sleep(600);
            shotWin("Novedades", "20-news.png");
            ui(() -> shell.homePanel.newsDialog().close());
            Thread.sleep(300);
        }

        ui(() -> shell.openLoginWindow());
        if (waitFor(() -> ui(() -> shell.loginVisible()), 8000)) {
            Thread.sleep(600);
            shotWin("Iniciar sesión", "11-login.png"); /* login es su propia ventana */
        }
        ui(() -> shell.closeLoginWindow());

        /* Diagnóstico MS (2026-12-23): el usuario reportó que el popup de
           "paciente" reemplazaba al webview → probe: fire Microsoft y leer el
           log para saber si el load del WebView cae al fallback. */
        Path log = Path.of(System.getenv("APPDATA"), "voxelite-launcher", "logs",
            "launcher-" + java.time.LocalDate.now() + ".log");
        long before = Files.exists(log) ? Files.size(log) : 0;
        ui(() -> shell.loginPanel.microsoftButton().fire());
        Thread.sleep(6000);
        shotWin("Iniciar sesion", "ms-webview.png"); /* ventana del WebView embebido */
        String tail = "";
        try {
            String all = Files.readString(log);
            tail = all.substring((int) Math.min(before, all.length()));
        } catch (Exception ignore) {
        }
        String flat = tail.replaceAll("\\s+", " ");
        e2eMarker("ms-probe fallback=" + tail.contains("WebEngine no cargo")
            + " exception=" + tail.contains("webview load exception")
            + " detail=" + flat.substring(0, Math.min(300, flat.length())));


        /* settings en ventana propia (PLAN-SETTINGS S.1/S.2): titulo propio
           "Configuración" → shotWin por Contains; cada página re-mide la
           ventana (refit) antes de capturar. */
        ui(() -> shell.openSettingsWindow(null));
        if (waitFor(() -> ui(() -> shell.settingsWindowVisible()), 8000)) {
            Thread.sleep(600);
            for (String page : new String[] { "account", "launcher", "java", "credits" }) {
                clickFX(shell.settingsPanel.navItemById(page));
                Thread.sleep(600);
                shotWin("Configuración", "13-settings-" + page + ".png");
            }
        }
        ui(() -> shell.closeSettingsWindow());
        Thread.sleep(400);

        ui(() -> ctx.consoleWindow.open(true, null));
        if (waitFor(() -> ui(() -> ctx.consoleWindow.isOpen()), 8000)) {
            Thread.sleep(600);
            shotWin("Voxelite Console", "14-console.png");
        }
        ui(() -> ctx.consoleWindow.closeWindow());

        ui(() -> shell.popupOpen("Prueba", "Contenido de prueba para la captura de paridad.",
            "var(--color)", true, true, false)); /* dim + OK como el original */
        if (waitFor(() -> ui(() -> shell.popup().showing()), 8000)) {
            Thread.sleep(600);
            shotWin("Prueba", "15-popup.png"); /* el popup es su propia ventana */
            clickFX(shell.popup().okButton());
        }

        // Fase 1 (PLAN-UI): la lista de instancias es un view persistente en el
        // centro (no hay popup); se captura el home tal cual.
        Thread.sleep(600);
        shotWin("VoxeliteLauncher", "16-instance-view.png");

        // form redesign (2026-12-22): captura del form de creacion abierto
        clickFX(shell.homePanel.newInstanceButton());
        Thread.sleep(1500); /* loadVersions (worker) resuelve antes del shot */
        shotWin("Nueva instancia", "18-instance-form.png");
        /* loader custom: la fila de build aparece y la ventana debe re-medir
           (footer visible) — regresion del sizeToScene. */
        ui(() -> shell.homePanel.instanceForm().loaderCombo().getSelectionModel().select("NeoForge"));
        Thread.sleep(1500);
        shotWin("Nueva instancia", "19-instance-form-loader.png");
        clickFX(shell.homePanel.instanceForm().cancelButton());
        Thread.sleep(400);

        // rework v4: flyout de descargas (icono ↓ abre/cierra)
        clickFX(shell.homePanel.dlBtn());
        Thread.sleep(400);
        shotWin("VoxeliteLauncher", "17-dlpop.png");
        clickFX(shell.homePanel.dlBtn());

        e2eMarker("shots-done");
    }

    /**
     * Flyout de descargas (rediseño 2026-12-25): captura idle + estados activos
     * simulados (dlSimulate) — sin lanzar el juego ni mutar config.
     */
    private void e2eDlShot() throws Exception {
        if (!waitFor(() -> ui(() -> panelVisible("home")), 60000)) {
            e2eMarker("FAIL home-visible");
            return;
        }
        Thread.sleep(1200); /* fades de splash terminados */
        clickFX(shell.homePanel.dlBtn()); /* abre el flyout real */
        Thread.sleep(400);
        shotWin("VoxeliteLauncher", "dl-idle.png");

        ui(() -> shell.homePanel.dlSimulate("download", 45, false,
            12.4 * 1024 * 1024, "Snapshot", new String[][] {
                {"optifine/OptiFine_1.20.1.jar", "Listo"},
                {"forge-1.20.1-installer.jar", "Listo"},
                {"config/fabricmc/loader/metadata.json", "Verificado"},
                {"libraries/com/electronmc/core.dll", "Verificado"},
                {"assets/objects/aa/bbccdd...", "Descargando"},
            }));
        Thread.sleep(500);
        shotWin("VoxeliteLauncher", "dl-active.png");

        ui(() -> shell.homePanel.dlSimulate("preparing", 100, true, 0, "Snapshot",
            new String[][] {
                {"forge-1.20.1-installer.jar", "Listo"},
                {"loader/metadata.json", "Verificado"},
            }));
        Thread.sleep(500);
        shotWin("VoxeliteLauncher", "dl-playing.png");

        e2eMarker("dlshot-done");
    }

    /**
     * Estabilidad del status (feedback 2026-12-25): selecciona la instancia con
     * server online (Vanilla → Hypixel) y captura dos shots separados para
     * comparar ping/icono entre ciclos (el flash de fuente única y el icono
     * stale eran los bugs reportados).
     */
    private void e2eStatusShot() throws Exception {
        if (!waitFor(() -> ui(() -> panelVisible("home")), 60000)) {
            e2eMarker("FAIL home-visible");
            return;
        }
        Thread.sleep(1200); /* fades de splash terminados */
        List<Node> tiles = ui(() -> shell.homePanel.instanceTiles());
        if (tiles.size() < 2) {
            e2eMarker("FAIL tiles " + tiles.size());
            return;
        }
        clickFX(tiles.get(1)); /* segunda tile: instancia con server online */
        Thread.sleep(5000); /* el primer poll resuelve antes del shot A */
        shotWin("VoxeliteLauncher", "st-a.png");
        Thread.sleep(6000); /* dos ciclos más entre A y B */
        shotWin("VoxeliteLauncher", "st-b.png");
        e2eMarker("statusshot-done");
    }

    /**
     * Transición offline→online (feedback 2026-12-25): el esquema rojo de la
     * instancia offline quedaba pegado sobre texto online. Frames de la
     * transición para ver qué clase/texto pisa a qué.
     */
    private void e2eSwitchShot() throws Exception {
        if (!waitFor(() -> ui(() -> panelVisible("home")), 60000)) {
            e2eMarker("FAIL home-visible");
            return;
        }
        Thread.sleep(1200);
        List<Node> tiles = ui(() -> shell.homePanel.instanceTiles());
        if (tiles.size() < 2) {
            e2eMarker("FAIL tiles " + tiles.size());
            return;
        }
        clickFX(tiles.get(0)); /* Modpack: server offline → rojo resuelto */
        Thread.sleep(5000);
        shotWin("VoxeliteLauncher", "sw-0.png"); /* baseline rojo */
        clickFX(tiles.get(1)); /* Vanilla: server online */
        Thread.sleep(120);
        shotWin("VoxeliteLauncher", "sw-1.png"); /* fase neutra forzada */
        Thread.sleep(330);
        shotWin("VoxeliteLauncher", "sw-2.png");
        Thread.sleep(1100);
        shotWin("VoxeliteLauncher", "sw-3.png");
        Thread.sleep(2500);
        shotWin("VoxeliteLauncher", "sw-4.png");
        Thread.sleep(4000);
        shotWin("VoxeliteLauncher", "sw-5.png");
        e2eMarker("switchshot-done");
    }

    /**
     * Modo edicion (2026-12-26): el item "Editar" del menu de la tile prellena
     * el form desde instance.json (version/loader/java/memoria/icono).
     */
    private void e2eEditShot() throws Exception {
        if (!waitFor(() -> ui(() -> panelVisible("home")), 60000)) {
            e2eMarker("FAIL home-visible");
            return;
        }
        Thread.sleep(1200);
        String name = ui(() -> shell.homePanel.firstLocalInstanceName());
        if (name == null) {
            e2eMarker("FAIL no-local-instance");
            return;
        }
        ContextMenu menu = ui(() -> shell.homePanel.menuFor(name));
        MenuItem edit = null;
        for (MenuItem item : menu.getItems()) {
            if ("Editar".equals(item.getText())) {
                edit = item;
            }
        }
        if (edit == null) {
            e2eMarker("FAIL edit-item");
            return;
        }
        final MenuItem editItem = edit;
        ui(() -> editItem.fire());
        Thread.sleep(1500);
        shotWin("Editar instancia", "edit-form.png");
        clickFX(shell.homePanel.instanceForm().cancelButton());
        e2eMarker("editshot-done");
    }

    /**
     * Form de creacion redisenado (2026-12-26): captura idle + los 4 overrides
     * java activados (columna derecha completa) + loader custom (la ventana
     * re-mide con la fila de build).
     */
    private void e2eFormShot() throws Exception {
        if (!waitFor(() -> ui(() -> panelVisible("home")), 60000)) {
            e2eMarker("FAIL home-visible");
            return;
        }
        Thread.sleep(1200);
        clickFX(shell.homePanel.newInstanceButton());
        Thread.sleep(1500); /* loadVersions (worker) resuelve antes del shot */
        shotWin("Nueva instancia", "form-idle.png");
        /* validacion por field: memoria no numerica marca el field (sin
           popup); el nombre ya es opcional (vacio → placeholder + dedupe). */
        ui(() -> {
            var form = shell.homePanel.instanceForm();
            form.memoryCustom().setSelected(true);
            form.memField().setText("abc");
        });
        clickFX(shell.homePanel.instanceForm().createButton());
        Thread.sleep(400);
        shotWin("Nueva instancia", "form-error.png");
        ui(() -> {
            var form = shell.homePanel.instanceForm();
            form.nameField().setText("Mi Pack");
            form.memField().setText("4");
            form.javaCustom().setSelected(true);
            form.javaPathField().setText("C:/java-21/javaw.exe");
            form.argsCustom().setSelected(true);
            form.argsField().setText("-XX:+UseG1GC -Dtest=1");
            form.envCustom().setSelected(true);
            form.envField().setText("KEY=VALUE");
        });
        Thread.sleep(400);
        shotWin("Nueva instancia", "form-java.png");
        ui(() -> shell.homePanel.instanceForm().loaderCombo().getSelectionModel().select("NeoForge"));
        Thread.sleep(1500);
        shotWin("Nueva instancia", "form-loader.png");
        /* Icono desde ruta de disco (ImageUtil.file): "C:/..." como URL cae en
           unknown protocol c → se verifica el load file:// con un png real. */
        java.net.URL url = ImageUtil.class.getResource("/images/default/snapshot.png");
        String iconPath = url == null ? null : new java.io.File(url.toURI()).getAbsolutePath();
        boolean iconOk = iconPath != null
            && ui(() -> !ImageUtil.file(iconPath).isError());
        e2eMarker("icon-file-load=" + iconOk);
        clickFX(shell.homePanel.instanceForm().cancelButton());
        e2eMarker("formshot-done");
    }

    /**
     * Import picker (redesign 2026-12-25): dialog idle + primera card en hover
     * (-surface-hover + lift). El hover es FX-level: el robot no registra
     * MOUSE_ENTERED en contexto automatizado (ver feedback tilehover).
     */
    private void e2eImportShot() throws Exception {
        if (!waitFor(() -> ui(() -> panelVisible("home")), 60000)) {
            e2eMarker("FAIL home-visible");
            return;
        }
        Thread.sleep(1200);
        clickFX(shell.homePanel.importButton());
        if (!waitFor(() -> ui(() -> shell.homePanel.importCards().size() == 2), 8000)) {
            e2eMarker("FAIL picker-open");
            return;
        }
        Thread.sleep(500);
        shotWin("Importar", "20-import.png");
        ui(() -> {
            Node card = shell.homePanel.importCards().get(0);
            if (card.getOnMouseEntered() != null) {
                card.getOnMouseEntered().handle(new MouseEvent(
                    MouseEvent.MOUSE_ENTERED, 0, 0, 0, 0, MouseButton.PRIMARY, 1,
                    false, false, false, false, false, false, false, false, false, false,
                    new PickResult(card, new Point3D(0, 0, 0), 0)));
            }
        });
        Thread.sleep(600);
        shotWin("Importar", "21-import-hover.png");
        e2eMarker("importshot-done");
    }

    /**
     * Log de importacion (2026-12-25): categoria propia del flyout de
     * descargas — fase activa (Importando X%) y log final con duracion total.
     */
    private void e2eImportLogShot() throws Exception {
        if (!waitFor(() -> ui(() -> panelVisible("home")), 60000)) {
            e2eMarker("FAIL home-visible");
            return;
        }
        Thread.sleep(1200);
        clickFX(shell.homePanel.dlBtn()); /* abre el flyout real */
        Thread.sleep(300);
        ui(() -> shell.homePanel.dlSimulateImport(true, 40, "Copiando", "NeoForge 1.21.1", new String[][] {
            {"Origen: Carpeta", "Listo"},
            {"Version y loader", "Listo"},
            {"Copiar a instancia", "Copiando 40%"},
        }));
        Thread.sleep(400);
        shotWin("VoxeliteLauncher", "dl-import-active.png");
        ui(() -> shell.homePanel.dlSimulateImport(false, 100, "Descargando", "NeoForge 1.21.1", new String[][] {
            {"Origen: Carpeta", "Listo"},
            {"Version y loader", "Listo"},
            {"Copiar a instancia", "Listo"},
            {"Descargar 14 archivos", "Listo"},
            {"Verificar hashes", "Verificado"},
            {"Duración total", "50.6 s"},
        }));
        Thread.sleep(400);
        shotWin("VoxeliteLauncher", "dl-import-done.png");
        e2eMarker("importlogshot-done");
    }

    /**
     * Confirm dos-clicks de Eliminar (feedback 2026-12-26): el primer click
     * arma el estado (item → "Confirmar eliminación" + menu re-mostrado). El
     * marker verifica el estado; el segundo click NO se dispara (borraría
     * datos reales del instance store).
     */
    private void e2eDeleteTwo() throws Exception {
        if (!waitFor(() -> ui(() -> panelVisible("home")), 60000)) {
            e2eMarker("FAIL home-visible");
            return;
        }
        Thread.sleep(1200);
        String name = ui(() -> shell.homePanel.firstLocalInstanceName());
        if (name == null) {
            e2eMarker("FAIL no-local-instance");
            return;
        }
        ui(() -> {
            MenuItem item = shell.homePanel.deleteItem(name);
            if (item != null && item.getOnAction() != null) {
                item.getOnAction().handle(new ActionEvent(item, item));
            }
        });
        Thread.sleep(500);
        e2eMarker("delete-arm name=" + name + " text=" + ui(() -> {
            MenuItem item = shell.homePanel.deleteItem(name);
            return item == null ? "null" : item.getText();
        }));
        /* probe: las style classes del MenuItem (.danger) llegan a la celda
           del skin? sin propagacion el rojo del texto no aplica. */
        String probe = ui(() -> {
            ContextMenu menu = shell.homePanel.menuFor(name);
            StringBuilder sb = new StringBuilder();
            if (menu != null && menu.getScene() != null) {
                collectMenuCells(menu.getScene().getRoot(), sb);
            }
            return sb.toString();
        });
        e2eMarker("delete-cell-classes " + probe);
        e2eMarker("deletetwo-done");
    }

    /**
     * Swap sin blink (feedback 2026-12-26): el select cierra el menu con
     * hide() en el mismo dispatch que el action; el reshow del onHidden debe
     * dejarlo showing con el item en "Confirmar" (mismo frame, sin gap). El
     * robot no alcanza la UI en contexto automatizado → se simula la secuencia
     * show → action → hide a nivel FX.
     */
    private void e2eMenuTwo() throws Exception {
        if (!waitFor(() -> ui(() -> panelVisible("home")), 60000)) {
            e2eMarker("FAIL home-visible");
            return;
        }
        Thread.sleep(1200);
        String name = ui(() -> shell.homePanel.firstLocalInstanceName());
        Region tile = ui(() -> shell.homePanel.tileFor(name));
        if (tile == null) {
            e2eMarker("FAIL no-tile");
            return;
        }
        ui(() -> {
            ContextMenu menu = shell.homePanel.menuFor(name);
            if (menu != null && tile.getScene() != null) {
                menu.show(tile, 200, 200); /* posicion fija; el test mira estado */
            }
        });
        Thread.sleep(300);
        /* un solo lambda = un solo dispatch: el action arma y hideAllMenus
           emite sus DOS hide() en el mismo evento (como en el click real);
           el runLater de limpieza corre despues de todo. */
        ui(() -> {
            MenuItem item = shell.homePanel.deleteItem(name);
            if (item == null || item.getOnAction() == null) {
                return;
            }
            item.getOnAction().handle(new ActionEvent(item, item));
            ContextMenu menu = shell.homePanel.menuFor(name);
            if (menu != null) {
                menu.hide();
                menu.hide();
            }
        });
        Thread.sleep(400);
        e2eMarker("menu-two showing=" + ui(() -> {
            ContextMenu menu = shell.homePanel.menuFor(name);
            return menu != null && menu.isShowing();
        }) + " text=" + ui(() -> {
            MenuItem item = shell.homePanel.deleteItem(name);
            return item == null ? "null" : item.getText();
        }));
        /* segundo hide (auto-hide normal tras el bloqueo) cierra de verdad. */
        ui(() -> {
            ContextMenu menu = shell.homePanel.menuFor(name);
            if (menu != null) {
                menu.hide();
            }
        });
        Thread.sleep(300);
        e2eMarker("menu-two closed=" + ui(() -> {
            ContextMenu menu = shell.homePanel.menuFor(name);
            return menu != null && !menu.isShowing();
        }));
        e2eMarker("menutwo-done");
    }

    private void collectMenuCells(Node n, StringBuilder sb) {
        if (n.getStyleClass().contains("menu-item")) {
            sb.append('[').append(String.join(",", n.getStyleClass())).append("] ");
        }
        if (n instanceof Parent p) {
            for (Node c : p.getChildrenUnmodifiable()) {
                collectMenuCells(c, sb);
            }
        }
    }

    private void e2eMarker(String msg) {
        shell.e2eMarker(msg);
    }

    private <T> T ui(Supplier<T> s) {
        return shell.ui(s);
    }

    private void ui(Runnable r) {
        shell.ui(r);
    }

    private boolean waitFor(BooleanSupplier cond, long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            try {
                if (cond.getAsBoolean()) {
                    return true;
                }
            } catch (RuntimeException ignore) {
            }
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    private void click(Robot robot, Node node) {
        Bounds b = ui(() -> node.localToScreen(node.getBoundsInLocal()));
        if (b == null) {
            return;
        }
        int cx = (int) (b.getMinX() + b.getWidth() / 2);
        int cy = (int) (b.getMinY() + b.getHeight() / 2);
        e2eMarker("click " + node.getStyleClass() + " xy=" + cx + "," + cy);
        robot.mouseMove(cx, cy);
        robot.delay(150);
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
        robot.delay(40);
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
        robot.delay(250);
    }

    /** Click a nivel FX para el harness: Button.fire() o handler onMouseClicked. */
    private void clickFX(Node node) {
        ui(() -> {
            if (node instanceof Button b) {
                b.fire();
            } else if (node.getOnMouseClicked() != null) {
                // handlers reales usan `e` (e.consume()); MouseEvent sintético
                node.getOnMouseClicked().handle(new MouseEvent(
                    MouseEvent.MOUSE_CLICKED,
                    0, 0, 0, 0, MouseButton.PRIMARY, 1,
                    false, false, false, false, false, false, false, false, false, false,
                    new PickResult(node, new Point3D(0, 0, 0), 0)));
            }
            return null;
        });
    }

    /** shotwin.ps1 desde el propio proceso: captura la ventana por título. */
    private void shotWin(String title, String file) {
        // `run` tiene workingDir=app/ → rutas absolutas desde la raíz del repo
        Path root = Paths.get(System.getProperty("user.dir")).getParent();
        // T5.12: SÍNCRONO en el hilo del harness — encolarlo a ctx.exec hacía
        // que la captura corriera DESPUÉS del siguiente click (shots desfasados).
        try {
            Process p = new ProcessBuilder("powershell", "-NoProfile", "-ExecutionPolicy",
                "Bypass", "-File", root.resolve("tools/shotwin.ps1").toString(), "-Title", title, "-Out",
                root.resolve("e2e-shots/" + file).toString()).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes());
            p.waitFor();
            ctx.launcherLog.log("E2E shotwin " + file + " " + out.trim());
        } catch (Exception e) {
            ctx.launcherLog.error("shotwin: " + e.getMessage());
        }
    }

    private boolean panelVisible(String id) {
        for (StackPane p : shell.panelRoots) {
            if (p.getStyleClass().contains(id)) {
                return p.isVisible();
            }
        }
        return false;
    }

    private void e2eRun1(Robot robot) {
        HomePanel homePanel = shell.homePanel;
        SettingsPanel settingsPanel = shell.settingsPanel;
        LoginPanel loginPanel = shell.loginPanel;
        Popup popup = shell.popup();
        if (!waitFor(() -> ui(() -> panelVisible("home")), 60000)) {
            e2eMarker("FAIL home-visible roots=" + ui(() -> shell.panelRoots.size())
                + " active=" + shell.activePanel);
            return;
        }
        e2eMarker("home-visible");
        shotWin("VoxeliteLauncher", "01-home.png");

        int news = 0;
        if (waitFor(() -> ui(() -> homePanel.newsList().getChildren().size()) > 0, 20000)) {
            news = ui(() -> homePanel.newsList().getChildren().size());
        }
        e2eMarker("news-rendered " + news + " " + storedAcc());

        clickFX(homePanel.settingsBtn());
        if (!waitFor(() -> ui(() -> shell.settingsWindowVisible()), 8000)) {
            e2eMarker("FAIL settings-open popup=" + ui(() -> popup.showing())
                + " btn=" + ui(() -> homePanel.settingsBtn().isVisible()));
            return;
        }
        e2eMarker("settings-open");
        clickFX(settingsPanel.navItemById("launcher"));
        if (!waitFor(() -> ui(() -> settingsPanel.pageVisible("launcher")), 5000)) {
            e2eMarker("FAIL settings-launcher-page");
            return;
        }
        e2eMarker("settings-launcher-page");
        /* consoleMode queda "window" de run1 previo → el click en "Mostrar"
           es no-op; primero hidden para que el open sea real. */
        clickFX(settingsPanel.consoleHiddenButton());
        if (!waitFor(() -> storedLauncher("consoleMode", "hidden"), 8000)) {
            e2eMarker("FAIL console-hidden-stored");
            return;
        }
        clickFX(settingsPanel.consoleWindowBtn());
        if (waitFor(() -> ui(() -> ctx.consoleWindow.isOpen()), 8000)) {
            e2eMarker("console-open");
            shotWin("VoxeliteLauncher", "05-console.png");
        } else {
            e2eMarker("FAIL console-open");
            return;
        }
        // serializa: la write de consoleMode es async (ctx.exec) y compite con las
        // demás sobre el configClient completo → esperar a que quede guardado
        if (waitFor(() -> storedLauncher("consoleMode", "window"), 8000)) {
            e2eMarker("console-stored " + storedAcc());
        } else {
            e2eMarker("FAIL console-stored");
            return;
        }
        // V5: el campo commitea con Enter (setOnAction) o blur (focusedProperty)
        // — setText a secas no dispara ningún evento (FAIL maxfiles-stored el
        // 2026-12-08; también 5 en el run2 del 2026-11-29). Se invoca el handler
        // real que enganchó SettingsPanel.commitOnEdit, mismo criterio que
        // clickFX con onMouseClicked.
        ui(() -> {
            TextField f = settingsPanel.maxFilesInput();
            f.setText("7");
            if (f.getOnAction() != null) {
                f.getOnAction().handle(new ActionEvent(f, f));
            }
        });
        if (waitFor(() -> storedLauncher("download_multi", "7"), 8000)) {
            e2eMarker("maxfiles-stored " + storedAcc());
        } else {
            e2eMarker("FAIL maxfiles-stored");
            return;
        }

        clickFX(settingsPanel.navItemById("account"));
        int rows = -1;
        if (waitFor(() -> ui(() -> settingsPanel.accountsList().getChildren().size()) >= 2, 8000)) {
            rows = ui(() -> settingsPanel.accountsList().getChildren().size());
        }
        e2eMarker("accounts-rows " + rows + " " + storedAcc());

        clickFX(settingsPanel.offlineAccountButton());
        if (waitFor(() -> ui(() -> settingsPanel.offlineRowVisible()), 8000)) {
            e2eMarker("offline-field-visible");
        } else {
            e2eMarker("FAIL offline-field-visible");
            return;
        }
        clickFX(settingsPanel.offlineCancelButton());
        if (waitFor(() -> ui(() -> !settingsPanel.offlineRowVisible()), 8000)) {
            e2eMarker("offline-row-hidden");
        } else {
            e2eMarker("FAIL offline-row-hidden");
            return;
        }

        /* fuera el nav "Guardar" (S.3): la X cierra la ventana → presence home */
        ui(() -> shell.closeSettingsWindow());
        if (!waitFor(() -> ui(() -> panelVisible("home")), 8000)) {
            e2eMarker("FAIL back-home");
            return;
        }
        e2eMarker("settings-closed " + storedAcc());
        // Fase 1: la lista es un view persistente; se espera que renderice y se
        // elige la primera fila clicable (las que llevan userData = nombre).
        javafx.scene.Node row = null;
        for (int i = 0; i < 40; i++) {
            row = ui(() -> homePanel.firstInstanceTile());
            if (row != null) {
                break;
            }
            try {
                Thread.sleep(250);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        e2eMarker("instance-view " + (row != null ? 1 : 0));
        if (row != null) {
            javafx.scene.Node chosen = row;
            clickFX(chosen);
            try {
                Thread.sleep(400);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
            e2eMarker("instance-chosen " + ui(() -> homePanel.instanceSelectLabel().getText()));
            // el poll de status (3 s) arranca con la instancia seleccionada
            waitFor(() -> {
                String t = ui(() -> homePanel.serverStatusText().getText());
                return t != null && !t.startsWith("Estatus");
            }, 20000);
            e2eMarker("status-text [" + ui(() -> homePanel.serverStatusText().getText()) + "] "
                + storedAcc());
        }

        // el handler de JUGAR está en el HBox playInstance, no en el Label playButton
        clickFX(homePanel.playInstance());
        e2eMarker("play-clicked");
        if (!ui(() -> shell.hasAccount())) {
            /* gate (2026-12-23): sin cuenta activa, JUGAR abre la ventana de
               settings en la seccion Cuentas; no se lanza el juego. */
            if (waitFor(() -> ui(() -> shell.settingsWindowVisible()), 8000)) {
                e2eMarker("play-gate-settings");
                ui(() -> shell.closeSettingsWindow());
            } else {
                e2eMarker("FAIL play-gate-settings");
                return;
            }
            shotWin("Configuración", "11-play.png");
            return;
        }
        shotWin("VoxeliteLauncher", "11-play.png");
        if (waitFor(() -> "running".equals(ctx.consoleUi.phase()), 180000)) {
            e2eMarker("game-running");
            e2eMarker("close-game-window");
            /* Automatizado (2026-12-23): el harness cierra el juego el mismo
               (closeGame destroy) — no depende de que el usuario cierre la
               ventana a mano, así el run1 continua sin supervision. */
            homePanel.stopGame();
        } else {
            e2eMarker("FAIL game-running phase=" + ctx.consoleUi.phase());
            return;
        }
        if (waitFor(() -> ctx.consoleUi.entries().stream()
            .anyMatch(e -> e.message().contains("finalizado")), 120000)) {
            e2eMarker("game-closed [" + ui(() -> homePanel.infoStartingText().getText()) + "]");
        } else {
            e2eMarker("FAIL game-closed");
            return;
        }
        if (waitFor(() -> ui(() -> homePanel.playInstance().isVisible()), 20000)) {
            e2eMarker("ui-reset");
        }
        try {
            JsonObject cc = ctx.readConfigClient();
            JsonObject lc = cc.has("launcher_config") && !cc.get("launcher_config").isJsonNull()
                ? cc.getAsJsonObject("launcher_config") : null;
            e2eMarker("config " + (lc == null ? "null" : lc.get("download_multi")) + "|"
                + (lc == null ? "null" : lc.get("consoleMode"))
                + "|" + cc.get("instance_selct") + "|" + cc.get("account_selected"));
        } catch (IOException e) {
            e2eMarker("FAIL config " + e.getMessage());
        }
    }

    /** `launcher_config.<key>` == valor en el .vdb. */
    private boolean storedLauncher(String key, String value) {
        try {
            JsonObject cc = ctx.readConfigClient();
            if (!cc.has("launcher_config") || cc.get("launcher_config").isJsonNull()) {
                return false;
            }
            JsonObject lc = cc.getAsJsonObject("launcher_config");
            return lc.has(key) && value.equals(lc.get(key).getAsString());
        } catch (IOException e) {
            return false;
        }
    }

    /** Snapshot de `account_selected` en el .vdb para trazar el writer. */
    private String storedAcc() {
        try {
            return "acc=" + ctx.readConfigClient().get("account_selected");
        } catch (IOException e) {
            return "acc?";
        }
    }

    private void e2eRun2() {
        if (!waitFor(() -> ui(() -> panelVisible("home")), 60000)) {
            e2eMarker("FAIL r2-home");
            return;
        }
        e2eMarker("r2-home");
        e2eMarker("r2-player " + ui(() -> shell.homePanel.playerHeadName().getText()));
        e2eMarker("r2-instance " + ui(() -> shell.homePanel.instanceSelectLabel().getText()));
        e2eMarker("r2-maxfiles " + ui(() -> shell.settingsPanel.maxFilesInput().getText()));
        e2eMarker("r2-console-active " + ui(() ->
            shell.settingsPanel.consoleWindowBtn().getStyleClass().contains("active-console")));
        e2eMarker("r2-accounts " + ui(() -> shell.settingsPanel.accountsList().getChildren().size()));
        try {
            JsonObject cc = ctx.readConfigClient();
            JsonObject lc = cc.has("launcher_config") && !cc.get("launcher_config").isJsonNull()
                ? cc.getAsJsonObject("launcher_config") : null;
            e2eMarker("r2-config " + (lc == null ? "null" : lc.get("download_multi")) + "|"
                + (lc == null ? "null" : lc.get("consoleMode"))
                + "|" + cc.get("instance_selct") + "|" + cc.get("account_selected"));
        } catch (IOException e) {
            e2eMarker("FAIL r2-config " + e.getMessage());
        }
    }
}