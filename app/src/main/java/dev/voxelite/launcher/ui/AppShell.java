package dev.voxelite.launcher.ui;

import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.Background;
import javafx.scene.layout.BackgroundFill;
import javafx.scene.layout.CornerRadii;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

import dev.voxelite.launcher.core.auth.AuthOutcome;
import dev.voxelite.launcher.core.auth.AuthUser;
import dev.voxelite.launcher.core.auth.Microsoft;
import dev.voxelite.launcher.core.auth.Mojang;
import dev.voxelite.launcher.core.config.LauncherConfig;
import dev.voxelite.launcher.core.config.RemoteConfig.InstanceEntry;
import dev.voxelite.launcher.core.skin.SkinHead;
import dev.voxelite.launcher.core.status.ExternalStatus;
import dev.voxelite.launcher.core.status.ServerStatus;
import dev.voxelite.launcher.core.status.StatusServer;
import dev.voxelite.launcher.state.LauncherContext;
import dev.voxelite.launcher.taskbar.TaskbarProgress;
import dev.voxelite.launcher.ui.panels.HomePanel;
import dev.voxelite.launcher.ui.panels.LoginPanel;
import dev.voxelite.launcher.ui.panels.Panel;
import dev.voxelite.launcher.ui.panels.SettingsPanel;

import static dev.voxelite.launcher.ui.panels.JsonUtil.intOrNull;
import static dev.voxelite.launcher.ui.panels.JsonUtil.str;

/**
 * Ventana principal + shell de UI (T4.1/T4.3/T4.4/T4.10/T4.12): stage
 * `VoxeliteLauncher` 1280x720 min 980x552 con barra de título nativa de
 * Windows (DECORATED; minimize/maximize/close/drag/resize los gestiona el SO),
 * atajo Ctrl+W, background (foto dark única + capas de overlay; el
 * easterEgg del original se eliminó: imagen idéntica, feature nunca
 * implementada), popup, paneles FXML y lógica compartida del original:
 * `addAccount`, `accountSelect`, `headplayer`, `setStatus`/`setStatusTarget`
 * (poll 3 s con samples locales + externo), `taskbarLoad/Progress/Reset` y
 * `startLauncher()` de `launcher.js`.
 */
public final class AppShell {

    private final Stage stage;
    final LauncherContext ctx;
    private final StatusPoller statusPoller;
    private final Popup popup;

    final List<Panel> panelList = new ArrayList<>(); /* package-private: test seam T7.2 */
    final List<StackPane> panelRoots = new ArrayList<>();
    private StackPane panelsContainer;
    String activePanel;

    /* login en ventana propia (2026-12-23): fuera del panel switch. El
       launcher ARRANCA sin cuentas (sin gate): el bubble muestra "Offline"
       y el login se pide solo al abrir una instancia o desde Cuentas. */
    private DialogWindow loginWindow;
    private StackPane loginRoot;

    /* settings en ventana propia (PLAN-SETTINGS S.1): fuera del panel switch —
       vive en su propio DialogWindow ("Configuración", no modal: el WebView MS
       de Cuentas debe poder abrir). El root se construye/engancha igual pero
       queda fuera de panelRoots/panelsContainer. */
    private DialogWindow settingsWindow;
    private StackPane settingsRoot;
    private Stage settingsCloseHooked;

    /* cuenta seleccionada (-1 = ninguna): gate del launch + bubble offline */
    private volatile int selectedAccountId = -1;

    LoginPanel loginPanel;
    HomePanel homePanel;
    SettingsPanel settingsPanel;

    // elementos compartidos registrados por los paneles
    private ImageView playerHeadImage;
    private Label playerHeadName;
    /* Lista de cuentas como filas verticales (rediseño 2026-12-23, layout del
       AccountListPage de Prism: lista de filas + acciones; antes un FlowPane
       de cards de 385px). */
    private VBox accountsList;

    public AppShell(Stage stage, LauncherContext ctx) {
        this.stage = stage;
        this.ctx = ctx;
        this.statusPoller = new StatusPoller(ctx);
        this.popup = Popup.create(ctx);
    }

    public Stage stage() {
        return stage;
    }

    public Popup popup() {
        return popup;
    }

    public void init() {
        ctx.shell = this;
        ctx.consoleWindow = new ConsoleWindow(ctx);

        stage.setTitle("VoxeliteLauncher");
        // Barra de título nativa de Windows (en lugar de la custom): el SO gestiona
        // minimize/maximize/close, el drag por la barra y el resize por los bordes.
        // Se setea el ícono para que aparezca en la barra de título y la taskbar.
        stage.initStyle(StageStyle.DECORATED);
        stage.setResizable(true);
        try {
            URL iconUrl = AppShell.class.getResource("/images/icon.png");
            if (iconUrl != null) {
                stage.getIcons().add(new Image(iconUrl.toExternalForm()));
            }
        } catch (Exception ignore) {
            // sin ícono no es fatal: Windows usa el default
        }
        // Con implicitExit(false) (C1) cerrar el stage NO termina la JVM: el ✕
        // nativo (y Alt+F4) deben salir explícitamente, igual que hacía el botón
        // close del frame custom (System.exit(0)). mainWindowHide() usa hide(),
        // no close(), así que el flow de juego no se ve afectado.
        // T7.4: cancelar el poll periódico de news antes de salir (sin residuos)
        stage.setOnCloseRequest(e -> {
            if (homePanel != null) {
                homePanel.cancelNewsPoll();
            }
            System.exit(0);
        });

        StackPane root = new StackPane();
        root.getStyleClass().add("app-root");

        StackPane bg = backgroundLayer();
        panelsContainer = new StackPane();
        panelsContainer.getStyleClass().add("panels");

        root.getChildren().addAll(bg, panelsContainer);

        Scene scene = new Scene(root, 1280, 720);
        // T5.1: base.css (GENERADO desde theme.json) va antes que app.css:
        // los tokens quedan disponibles y app.css gana en conflictos.
        scene.getStylesheets().add(AppShell.class.getResource("/css/base.css").toExternalForm());
        scene.getStylesheets().add(AppShell.class.getResource("/css/app.css").toExternalForm());
        scene.setFill(javafx.scene.paint.Color.TRANSPARENT);
        stage.setScene(scene);
        stage.setMinWidth(980);
        stage.setMinHeight(552);
        stage.centerOnScreen();
        stage.show();

        TaskbarProgress.init();
        // Barra de título nativa: seguir el dark/light mode del SO (Windows).
        TitleBarTheme.applyToStage(stage);
        // Al lanzarse, al frente de las demás apps (feedback 2026-12-25: desde
        // cmd quedaba detrás de todo). Solo en el arranque, no permanently.
        TitleBarTheme.bringToFront(stage);

        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.isControlDown() && e.getCode() == KeyCode.W) {
                System.exit(0);
                e.consume();
            }
        });

        ctx.exec(() -> {
            try {
                ctx.seedConfigClient();
            } catch (IOException e) {
                ctx.launcherLog.error("seed configClient: " + e.getMessage());
            }
            // createPanels debe completarse ANTES de startLauncher:
            // changePanel busca raíces en panelRoots; si está vacío,
            // `changePanel("home")` no muestra nada (condición de carrera)
            ui(this::createPanels);
            startLauncher();
        });

        String e2e = System.getProperty("app.e2e", "");
        if (!e2e.isEmpty()) {
            // M6 (PLAN-REPARACION batch 3): el harness vive en el sourceset `e2e`
            // (no se empaqueta en el jar de producción) → se carga por reflexión.
            // En producción esta propiedad nunca se setea; si se setea sin las
            // clases e2e, se loguea y se continúa (la app no se afecta).
            ctx.exec(() -> {
                try {
                    Class<?> harness = Class.forName("dev.voxelite.launcher.ui.E2eHarness");
                    harness.getMethod("run", AppShell.class, String.class).invoke(null, this, e2e);
                } catch (ReflectiveOperationException e) {
                    ctx.launcherLog.error("E2E: harness no disponible (" + e + ")");
                }
            });
        }
    }

    // ---------------------------------------------------------------- background

    /**
     * Fondo SÓLIDO dark (rework UI: fuera glass). Ya no hay foto ni overlay de
     * gradiente/sheen — solo el fill del token "background". Más simple y barato.
     */
    private StackPane backgroundLayer() {
        StackPane bg = new StackPane();
        bg.getStyleClass().add("background-layer");
        bg.setAlignment(Pos.TOP_LEFT);
        bg.setBackground(new Background(new BackgroundFill(Theme.paint("background"), CornerRadii.EMPTY, null)));
        return bg;
    }

    // ---------------------------------------------------------------- panels

    private void createPanels() {
        try {
            loginPanel = new LoginPanel();
            homePanel = new HomePanel();
            settingsPanel = new SettingsPanel();
            // Login (2026-12-23): ya NO es un panel — vive en su propia ventana
            // (openLoginWindow → DialogWindow). El root se construye/engancha
            // igual pero queda fuera de panelRoots/panelsContainer.
            StackPane loginRoot = loginPanel.build();
            loginRoot.getStyleClass().add("login-window-root");
            loginPanel.attach(ctx, this);
            Motion.attachAll(loginRoot); /* T5.10: hover/press 1:1 */
            this.loginRoot = loginRoot;
            // Settings (PLAN-SETTINGS S.1): ya NO es un panel — vive en su propia
            // ventana (openSettingsWindow → DialogWindow).
            StackPane settingsRoot = settingsPanel.build();
            settingsPanel.attach(ctx, this);
            Motion.attachAll(settingsRoot);
            this.settingsRoot = settingsRoot;
            Panel[] panels = { homePanel };
            String[] names = { "home" };
            for (int i = 0; i < panels.length; i++) {
                Panel panel = panels[i];
                StackPane panelRoot = panel.build();
                panelRoot.getStyleClass().addAll("panel", names[i]);
                panelRoot.setVisible(false);
                panelRoot.setPrefSize(1280, 690);
                panelsContainer.getChildren().add(panelRoot);
                panelList.add(panel);
                panelRoots.add(panelRoot);
                panel.attach(ctx, this);
                Motion.attachAll(panelRoot); /* T5.10: hover/press 1:1 */
            }
        } catch (Throwable t) {
            // M2: si un build() de panel lanzaba, el fallo moría en el FX
            // thread (solo stderr) y panelRoots quedaba vacío/parcial →
            // ventana EN BLANCO sin error visible. Ahora el error se
            // muestra en la propia ventana y queda en el log.
            ctx.launcherLog.error("createPanels: " + t);
            showPanelsError(t);
        }
    }

    /** M2: error visible en la ventana cuando falla la construcción de paneles. */
    private void showPanelsError(Throwable t) {
        Label title = new Label("Error al construir la interfaz");
        title.getStyleClass().add("popup-title");
        Label detail = new Label(String.valueOf(t));
        detail.setWrapText(true);
        detail.getStyleClass().add("popup-content");
        Label hint = new Label("Revisá la consola de juego para más detalle.");
        hint.getStyleClass().add("popup-content");
        VBox box = new VBox(10, title, detail, hint);
        box.setAlignment(Pos.CENTER);
        box.setPadding(new Insets(24));
        panelsContainer.getChildren().add(box);
    }

    /** `changePanel(id)`: toggle `.active` + `presence.setPage`. */
    public void changePanel(String id) {
        int index = -1;
        for (int i = 0; i < panelRoots.size(); i++) {
            StackPane p = panelRoots.get(i);
            if (p.getStyleClass().contains(id)) {
                index = i;
                break;
            }
        }
        final int target = index;
        ctx.runLater(() -> {
            if (target < 0) {
                return;
            }
            panelRoots.get(target).setVisible(true);
            for (int i = 0; i < panelRoots.size(); i++) {
                if (i != target) {
                    panelRoots.get(i).setVisible(false);
                }
            }
            activePanel = panelList.get(target).id();
        });
        // settings ya no es un panel (ventana propia) → presence solo "home"
        ctx.presence.setPage("home".equals(id) ? "home" : null);
    }

    // ---------------------------------------------------------------- settings window

    /* Tamaño FIJO de la ventana de settings (2026-12-23): todas las páginas
       comparten el mismo tamaño; el scroll de la página absorbe el excedente
       (Launcher es la más alta, ~850 de contenido → se ve con scroll). */
    private static final double SETTINGS_WIDTH = 1058;
    private static final double SETTINGS_HEIGHT = 720;

    /**
     * Settings (PLAN-SETTINGS S.1): ventana propia (DialogWindow, tamaño fijo
     * 1058x720, NO modal — el WebView MS de Cuentas se abre como Stage hijo del
     * main y una modality lo bloquearía). `pageId` selecciona la página del
     * sidebar (bubble de perfil → "account"); la X cierra y vuelve a "home".
     */
    public void openSettingsWindow(String pageId) {
        ctx.runLater(() -> {
            if (settingsRoot == null || settingsPanel == null) {
                return;
            }
            if (settingsWindow == null) {
                settingsWindow = new DialogWindow(ctx);
            }
            settingsWindow.open(settingsRoot, "Configuración", SETTINGS_WIDTH, SETTINGS_HEIGHT, false);
            /* La X nativa hide()ea el stage → hay que restaurar el presence page
               (DialogWindow.close() no dispara close request). */
            Stage s = settingsWindow.stage();
            if (s != null && settingsCloseHooked != s) {
                settingsCloseHooked = s;
                s.setOnCloseRequest(e -> ctx.presence.setPage("home"));
            }
            settingsPanel.selectPage(pageId == null || pageId.isEmpty() ? "launcher" : pageId);
            clampSettingsToScreen();
            ctx.presence.setPage("settings");
        });
    }

    public void closeSettingsWindow() {
        ctx.runLater(() -> {
            if (settingsWindow != null) {
                settingsWindow.close();
            }
            ctx.presence.setPage("home");
        });
    }

    public boolean settingsWindowVisible() {
        return settingsWindow != null && settingsWindow.showing();
    }

    /** La ventana puede quedar parcialmente off-screen (el peer la coloca
     *  arriba del borde, y las páginas altas crecen hacia abajo) → se ajusta
     *  dentro de los bounds visuales del monitor primario. */
    private void clampSettingsToScreen() {
        Stage s = settingsWindow == null ? null : settingsWindow.stage();
        if (s == null || !s.isShowing()) {
            return;
        }
        javafx.geometry.Rectangle2D vb = javafx.stage.Screen.getPrimary().getVisualBounds();
        double x = Math.max(vb.getMinX(), Math.min(s.getX(), vb.getMaxX() - s.getWidth()));
        double y = Math.max(vb.getMinY(), Math.min(s.getY(), vb.getMaxY() - s.getHeight()));
        if (x != s.getX() || y != s.getY()) {
            s.setX(x);
            s.setY(y);
        }
    }

    // ---------------------------------------------------------------- login window

    /**
     * Login (2026-12-23): su propia ventana (DialogWindow) en vez de cambio de
     * panel. NO modal: el login Microsoft abre el WebView embebido como Stage
     * propio y una modality lo bloquearía. El panel que queda detrás (home o
     * settings) sigue activo.
     */
    public void openLoginWindow() {
        ctx.runLater(() -> {
            if (loginWindow == null) {
                loginWindow = new DialogWindow(ctx);
            }
            loginWindow.open(loginRoot, "Iniciar sesión", 460, false);
        });
    }

    public void closeLoginWindow() {
        ctx.runLater(() -> {
            if (loginWindow != null) {
                loginWindow.close();
            }
        });
    }

    /** Re-mide tras cambio de pestaña (home → código) con la ventana abierta. */
    public void refitLoginWindow() {
        ctx.runLater(() -> {
            if (loginWindow != null) {
                loginWindow.refit();
            }
        });
    }

    public boolean loginVisible() {
        return loginWindow != null && loginWindow.showing();
    }

    /** Cuenta activa para el gate del launch (-1 = ninguna). */
    public boolean hasAccount() {
        return selectedAccountId >= 0;
    }

    /**
     * Sin cuentas (2026-12-23): el bubble del toolbar muestra steve default
     * desaturado (ColorAdjust saturation -1) + "Offline". El launcher arranca
     * igual, sin gate de login.
     */
    public void showOfflineBubble() {
        ctx.runLater(() -> {
            selectedAccountId = -1;
            /* sin cuenta seleccionada: fuera el borde verde y el chip de todas
               las filas (Prism "No Default") */
            if (accountsList != null) {
                for (Node other : accountsList.getChildren()) {
                    other.getStyleClass().remove("account-select");
                    Label chip = chipOf(other);
                    if (chip != null) {
                        chip.setVisible(false);
                        chip.setManaged(false);
                    }
                }
            }
            if (playerHeadImage != null) {
                playerHeadImage.setImage(ImageUtil.defaultHead());
                javafx.scene.effect.ColorAdjust gray = new javafx.scene.effect.ColorAdjust();
                gray.setSaturation(-1);
                playerHeadImage.setEffect(gray);
            }
            if (playerHeadName != null) {
                playerHeadName.setText("Offline");
            }
        });
        if (presenceBoardRefresh != null) {
            presenceBoardRefresh.accept(null);
        }
    }

    /** Popup thread-safe. */
    public void popupOpen(String title, String content, String color, boolean background,
        boolean options, boolean exit) {
        ctx.runLater(() -> popup.open(title, content, color, background, options, exit));
    }

    public void popupClose() {
        ctx.runLater(popup::close);
    }

    // ---------------------------------------------------------------- accounts

    public void setAccountsList(VBox list) {
        ctx.runLater(() -> accountsList = list);
    }

    private BiConsumer<Integer, Node> accountDeleteHandler;

    /** Handler de delete-profile registrado por SettingsPanel. */
    public void setAccountDeleteHandler(BiConsumer<Integer, Node> handler) {
        accountDeleteHandler = handler;
    }

    private java.util.function.Consumer<JsonObject> accountSelectHandler;

    /** Handler de fila de cuenta registrado por SettingsPanel (select + setInstance). */
    public void setAccountSelectHandler(java.util.function.Consumer<JsonObject> handler) {
        accountSelectHandler = handler;
    }

    /* Refresh del presence board (tarjeta de usuarios conectados del home):
       HomePanel lo registra y se dispara al cambiar la cuenta activa
       (accountSelect/showOfflineBubble). Lleva el account resuelto (null =
       offline): el configClient.account_selected se escribe DESPUES del
       select, así que releerlo daba el perfil viejo hasta reiniciar. */
    private java.util.function.Consumer<JsonObject> presenceBoardRefresh;

    public void setPresenceBoardRefresh(java.util.function.Consumer<JsonObject> refresh) {
        presenceBoardRefresh = refresh;
    }

    /** `focusAccountSettingsTab()` de `home.js`: click en player-head abre la
     *  ventana de settings directo en la página Cuentas. */
    public void focusAccountSettingsTab() {
        openSettingsWindow("account");
    }

    /** Botón Microsoft de Cuentas: el flow actual (WebView embebido). */
    public void loginMicrosoft() {
        ctx.runLater(() -> loginPanel.loginMicrosoft());
    }

    /** Botón offline de Cuentas: field del nombre → cuenta offline. */
    public void createOfflineAccount(String name) {
        ctx.runLater(() -> loginPanel.createOffline(name));
    }

    /** `status` del entry: objeto `{ip, port, nameServer}` del raw; null si string. */
    public static JsonObject statusJson(InstanceEntry entry) {
        JsonObject raw = entry.raw();
        if (raw != null && raw.has("status") && raw.get("status").isJsonObject()) {
            return raw.getAsJsonObject("status");
        }
        return null;
    }

    /** Creditos (T4.8): `openExternal(url)` del original. */
    public void openExternal(String url) {
        if (url == null || url.isEmpty()) {
            return;
        }
        try {
            if (java.awt.Desktop.isDesktopSupported()) {
                java.awt.Desktop.getDesktop().browse(java.net.URI.create(url));
            }
        } catch (Exception ignore) {
        }
    }

    /**
     * Fila de cuenta (rediseño 2026-12-23, AccountListPage de Prism): fila
     * vertical de ancho completo — head 48, nombre + uuid, badge del tipo
     * (Microsoft/Offline), chip "Predeterminada" (visible solo en la fila
     * seleccionada) y delete a la derecha. La fila completa selecciona la
     * cuenta (click = Set Default de Prism); el glyph borra (Remove).
     */
    public void addAccount(JsonObject data) {
        int id = data.get("ID").getAsInt();
        String name = str(data, "name");
        String uuid = str(data, "uuid");
        String base64 = skinBase64(data);

        ImageView head = new ImageView();
        head.getStyleClass().add("profile-image");
        head.setFitWidth(48);
        head.setFitHeight(48);

        Label nameLabel = new Label(name);
        nameLabel.getStyleClass().add("profile-name");
        Label uuidLabel = new Label(uuid);
        uuidLabel.getStyleClass().add("profile-uuid");
        VBox infos = new VBox(2, nameLabel, uuidLabel);
        infos.getStyleClass().add("profile-infos");

        /* badge del tipo (meta.type del .vdb): Xbox → Microsoft, Mojang → Offline */
        JsonObject meta = data.get("meta") instanceof JsonObject m ? m : null;
        String type = strSafe(meta, "type");
        Label typeBadge = new Label("Xbox".equals(type) ? "Microsoft"
            : "Mojang".equals(type) ? "Offline" : "");
        typeBadge.getStyleClass().add("account-type");
        typeBadge.setVisible(!typeBadge.getText().isEmpty());
        typeBadge.setManaged(!typeBadge.getText().isEmpty());

        /* chip de cuenta predeterminada: lo pinta accountSelect/showOfflineBubble */
        Label defaultChip = new Label("Predeterminada");
        defaultChip.getStyleClass().add("account-default-chip");
        defaultChip.setVisible(false);
        defaultChip.setManaged(false);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        // .delete-profile: glyph account-delete rojo (CSS lo dimensiona/colorea);
        // userData/id se conservan para el handler y los tests e2e
        Label delete = Fonts.iconLabel("icon-account-delete");
        delete.getStyleClass().add("delete-profile");
        delete.setUserData("delete");
        delete.setId(String.valueOf(id));

        HBox row = new HBox(12, head, infos, spacer, typeBadge, defaultChip, delete);
        row.getStyleClass().add("account");
        row.setId(String.valueOf(id));
        row.setUserData(data);
        Motion.attachAll(row); /* T5.10: hover/press de .account/.delete-profile */
        row.setOnMouseClicked(e -> {
            /* El click sobre el glyph cae en el LabeledText interno del Label
               (no en el Label) → se sube por los padres hasta la fila para
               detectar si el target es (o descendió de) el boton delete. */
            boolean onDelete = false;
            for (Node n = e.getTarget() instanceof Node n0 ? n0 : null; n != null && n != row; n = n.getParent()) {
                if (n == delete) {
                    onDelete = true;
                    break;
                }
            }
            if (onDelete && accountDeleteHandler != null) {
                accountDeleteHandler.accept(id, row);
            } else if (accountSelectHandler != null) {
                accountSelectHandler.accept(data);
            } else {
                accountSelect(data);
            }
        });

        ctx.runLater(() -> {
            head.setImage(skinImage(base64));
            if (accountsList != null) {
                accountsList.getChildren().add(row);
            }
        });
        if (base64 != null) {
            ctx.exec(() -> {
                String uri = headTexture(base64);
                if (uri != null) {
                    ctx.runLater(() -> head.setImage(ImageUtil.fromDataUri(uri)));
                }
            });
        }
    }

    /** `accountSelect(data)`: payload número → readData, toggle `.account-select`, head, name, presence. */
    public void accountSelect(JsonElement payload) {
        JsonObject accountData = resolveAccountPayload(payload);
        if (accountData == null || !accountData.has("ID")) {
            return;
        }
        int id = accountData.get("ID").getAsInt();
        String base64 = skinBase64(accountData);
        String name = str(accountData, "name");
        selectedAccountId = id;

        ctx.runLater(() -> {
            Node row = findAccountRow(id);
            if (row == null) {
                return;
            }
            /* selección = borde verde + chip "Predeterminada" (Prism: la cuenta
               default se marca en la lista) */
            for (Node other : accountsList.getChildren()) {
                boolean on = other == row;
                if (on) {
                    other.getStyleClass().add("account-select");
                } else {
                    other.getStyleClass().remove("account-select");
                }
                Label chip = chipOf(other);
                if (chip != null) {
                    chip.setVisible(on);
                    chip.setManaged(on);
                }
            }
            if (playerHeadImage != null) {
                playerHeadImage.setEffect(null); /* quita el gris del bubble offline */
            }
            if (playerHeadName != null && name != null && !name.isEmpty()) {
                playerHeadName.setText(name);
            }
        });

        ctx.presence.setPlayerName(name);

        if (presenceBoardRefresh != null) {
            presenceBoardRefresh.accept(accountData);
        }

        if (base64 != null) {
            ctx.exec(() -> {
                String uri = headTexture(base64);
                if (uri != null) {
                    ctx.runLater(() -> headplayerImage(uri));
                }
            });
        } else {
            /* cuenta offline (sin skin): el head pasa al steve default — si no,
               al intercambiar MS -> offline se queda la skin anterior. */
            ctx.runLater(() -> {
                if (playerHeadImage != null) {
                    playerHeadImage.setEffect(null);
                    playerHeadImage.setImage(ImageUtil.defaultHead());
                }
            });
        }
    }

    /** Chip "Predeterminada" de una fila (null si la fila no lo tiene). */
    private static Label chipOf(Node row) {
        if (!(row instanceof Parent parent)) {
            return null;
        }
        for (Node n : parent.getChildrenUnmodifiable()) {
            if (n instanceof Label label && label.getStyleClass().contains("account-default-chip")) {
                return label;
            }
        }
        return null;
    }

    private Node findAccountRow(int id) {
        if (accountsList == null) {
            return null;
        }
        for (Node n : accountsList.getChildren()) {
            if (String.valueOf(id).equals(n.getId())) {
                return n;
            }
        }
        return null;
    }

    private JsonObject resolveAccountPayload(JsonElement payload) {
        if (payload == null) {
            return null;
        }
        if (payload.isJsonPrimitive()) {
            try {
                int id = payload.getAsInt();
                return ctx.db.readData("accounts", id).orElse(null);
            } catch (IOException e) {
                ctx.launcherLog.error("[accountSelect] Failed to read account " + payload);
                return null;
            }
        }
        return payload.getAsJsonObject();
    }

    /** `headplayer(skinBase64)`. */
    public void headplayer(String skinBase64) {
        ctx.exec(() -> {
            String uri = headTexture(skinBase64);
            if (uri != null) {
                ctx.runLater(() -> headplayerImage(uri));
            }
        });
    }

    private void headplayerImage(String dataUri) {
        if (playerHeadImage != null) {
            playerHeadImage.setEffect(null); /* skin real: fuera el gris offline */
            playerHeadImage.setImage(ImageUtil.fromDataUri(dataUri));
        }
    }

    private String headTexture(String base64) {
        try {
            return SkinHead.createHeadTexture(base64);
        } catch (Exception e) {
            // M5: SkinHead podía lanzar NPE (ImageIO.read null) e
            // IllegalArgumentException (base64 inválido) — RuntimeExceptions
            // que escapaban al worker en silencio. Con el catch ensanchado
            // (defensa en profundidad; X6 ya las convierte en IOException),
            // una skin rota devuelve null y el caller salta el setImage:
            // queda la head default, como el fallback del original.
            return null;
        }
    }

    /** Base64 de la skin del account (`profile.skins[0].base64`); null si no tiene. */
    public static String skinBase64(JsonObject account) {
        try {
            JsonObject profile = account.getAsJsonObject("profile");
            if (profile == null || !profile.has("skins")) {
                return null;
            }
            JsonArray skins = profile.getAsJsonArray("skins");
            if (skins.size() == 0) {
                return null;
            }
            JsonObject first = skins.get(0).getAsJsonObject();
            if (first.has("base64")) {
                return first.get("base64").getAsString();
            }
        } catch (Exception ignore) {
        }
        return null;
    }

    private Image skinImage(String base64) {
        return ImageUtil.defaultHead();
    }

    // ---------------------------------------------------------------- status

    /** `setStatusTarget(instanceName)` (guard) — delegate a StatusPoller (Batch 3 #38). */
    public void setStatusTarget(String instanceName) {
        statusPoller.setStatusTarget(instanceName);
    }

    /** `setStatus(opt, displayNameOverride)` con poll de 3 s — delegate a StatusPoller (Batch 3 #38). */
    public void setStatus(JsonObject opt, String displayNameOverride) {
        statusPoller.setStatus(opt, displayNameOverride);
    }

    public void registerHomeStatusElements(Label name, Label text, Region container, Label players,
        ImageView icon) {
        statusPoller.registerHomeStatusElements(name, text, container, players, icon);
    }

    public void registerPlayerHead(ImageView image, Label name) {
        ctx.runLater(() -> {
            playerHeadImage = image;
            playerHeadName = name;
        });
    }

    public void mainWindowHide() {
        ctx.runLater(() -> stage.hide());
    }

    public void mainWindowShow() {
        ctx.runLater(() -> stage.show());
    }

    public void taskbarLoad() {
        TaskbarProgress.indeterminate(stage);
    }

    public void taskbarProgress(long completed, long total) {
        TaskbarProgress.progress(stage, completed, total);
    }

    public void taskbarReset() {
        TaskbarProgress.reset(stage);
    }

    // ---------------------------------------------------------------- startLauncher

    /**
     * `startLauncher()` de `launcher.js` — T1.5 (PLAN-OPTIMIZACION): el panel
     * home se muestra YA con los datos cacheados de las cuentas (sin esperar
     * red); el refresh de tokens corre en background y actualiza las filas en
     * su lugar. Rompe la paridad serie del original (antes: N round-trips antes
     * de mostrar home) por arranque optimista — el refresh sigue ocurriendo,
     * solo no bloquea el panel.
     */
    public void startLauncher() {
        List<JsonObject> accounts;
        JsonObject configClient;
        try {
            accounts = ctx.db.readAllData("accounts");
            configClient = ctx.readConfigClient();
        } catch (IOException e) {
            ctx.launcherLog.error("startLauncher: " + e.getMessage());
            ctx.runLater(() -> {
                showOfflineBubble();
                changePanel("home");
            });
            return;
        }
        e2eMarker("sl-start accounts=" + accounts.size());

        if (accounts.isEmpty()) {
            popupClose();
            changePanel("home");
            showOfflineBubble();
            return;
        }

        // T1.5 fase A: render cacheado + selección + home SIN esperar red.
        // C2: cuentas corruptas (ID/meta.type missing) se saltean + popup de
        // error con salida; las `error` se borran.
        List<Integer> validIds = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (JsonObject account : accounts) {
            Integer idElement = intOrNull(account, "ID");
            if (idElement == null) {
                ctx.launcherLog.error("startLauncher: cuenta sin ID válido; se omite");
                skipped.add("una cuenta sin ID válido");
                continue;
            }
            int accountId = idElement;
            if (account.has("error") && !account.get("error").isJsonNull()) {
                try {
                    ctx.db.deleteData("accounts", accountId);
                } catch (IOException e) {
                    ctx.launcherLog.error("deleteData: " + e.getMessage());
                }
                continue;
            }
            JsonElement metaEl = account.get("meta");
            JsonObject meta = metaEl instanceof JsonObject m ? m : null;
            if (strSafe(meta, "type") == null) {
                ctx.launcherLog.error("startLauncher: la cuenta ID " + accountId
                    + " no tiene meta.type válido; se omite");
                skipped.add("la cuenta ID " + accountId + " sin meta.type válido");
                continue;
            }
            validIds.add(accountId);
            addAccount(account); /* render cacheado (nombre/skin; los tokens se refrescan en fase B) */
        }

        if (validIds.isEmpty()) {
            popupClose();
            changePanel("home");
            showOfflineBubble();
            popupSkipped(skipped);
            return;
        }

        Integer accountSelected = intOrNull(configClient, "account_selected");
        if (accountSelected == null || !validIds.contains(accountSelected)) {
            accountSelected = validIds.get(0);
            configClient.addProperty("account_selected", accountSelected);
            try {
                ctx.updateConfigClient(configClient);
            } catch (IOException e) {
                ctx.launcherLog.error("updateData: " + e.getMessage());
            }
        }
        accountSelectById(accountSelected);
        e2eMarker("sl-set uuid=" + accountSelected);
        popupClose();
        changePanel("home");
        popupSkipped(skipped);

        // T1.5 fase B: refresh de tokens en background (no bloquea el panel).
        refreshAccountsBackground(accounts, validIds, accountSelected);
    }

    /** Selecciona una cuenta por ID (lee del .vdb; tokens frescos si ya se refrescó). */
    private void accountSelectById(int id) {
        try {
            JsonObject data = ctx.db.readData("accounts", id).orElse(null);
            if (data != null) {
                accountSelect(data);
            }
        } catch (IOException e) {
            ctx.launcherLog.error("accountSelect: " + e.getMessage());
        }
    }

    /** Actualiza el userData de la fila de una cuenta (tokens frescos; nombre
     *  y skin no cambian en un refresh, así que no se re-renderiza la fila). */
    private void updateAccountRowData(int id, JsonObject data) {
        ctx.runLater(() -> {
            if (accountsList == null) {
                return;
            }
            for (Node n : accountsList.getChildren()) {
                if (String.valueOf(id).equals(n.getId())) {
                    n.setUserData(data);
                }
            }
        });
    }

    private void removeAccountRow(int id) {
        ctx.runLater(() -> {
            if (accountsList == null) {
                return;
            }
            accountsList.getChildren().removeIf(n -> String.valueOf(id).equals(n.getId()));
        });
    }

    /**
     * T1.5 fase B: refresh de cada cuenta válida en background. Éxito → update
     * del .vdb + userData de la fila. Fallo/tipo inválido → se borra la cuenta,
     * se quita la fila y, si era la seleccionada, se preselecciona otra (o se
     * vuelve a login si no queda ninguna).
     */
    private void refreshAccountsBackground(List<JsonObject> accounts, List<Integer> validIds, int selectedId) {
        java.util.concurrent.atomic.AtomicInteger currentSelected =
            new java.util.concurrent.atomic.AtomicInteger(selectedId);
        LauncherConfig config = ctx.config;
        for (JsonObject account : accounts) {
            Integer idElement = intOrNull(account, "ID");
            if (idElement == null || !validIds.contains(idElement)) {
                continue;
            }
            int accountId = idElement;
            JsonElement metaEl = account.get("meta");
            JsonObject meta = metaEl instanceof JsonObject m ? m : null;
            String type = strSafe(meta, "type");
            Boolean online = boolOrNull(meta, "online");
            String name = str(account, "name");

            AuthOutcome outcome = null;
            try {
                AuthUser user = LauncherContext.toUser(account);
                if ("Xbox".equals(type)) {
                    ctx.launcherLog.log("Tipo de cuenta: " + type + " | Username: " + name);
                    outcome = new Microsoft(config.clientId(), Microsoft.DEFAULT_REDIRECT_URI).refresh(user);
                } else if ("Mojang".equals(type)) {
                    ctx.launcherLog.log("Account Type: " + type + " | Username: " + name);
                    if (online != null && !online) {
                        outcome = new Mojang().login(name, null);
                    } else {
                        outcome = new Mojang().refresh(user);
                    }
                } else {
                    ctx.launcherLog.error("[Account] " + name + ": Account Type Not Found");
                    dropAccount(accountId, currentSelected, validIds);
                    continue;
                }
            } catch (RuntimeException e) {
                // T1.5: los métodos de auth no tiran checked (devuelven Failure);
                // el IOException del original venía de las llamadas .vdb (ahora en
                // dropAccount). catch RuntimeException = red defensiva por cuenta.
                ctx.launcherLog.error("[Account] " + name + ": " + e.getMessage());
                continue;
            }

            boolean isOfflineLogin = "Mojang".equals(type) && online != null && !online;
            if (!isOfflineLogin && !(outcome instanceof AuthOutcome.Success)) {
                String errMsg = outcome instanceof AuthOutcome.Failure
                    ? ((AuthOutcome.Failure) outcome).error().message() : "Unknown Error";
                ctx.launcherLog.error("[Account] " + name + ": " + errMsg);
                dropAccount(accountId, currentSelected, validIds);
                continue;
            }
            if (!(outcome instanceof AuthOutcome.Success)) {
                // offline login fallido: no se borra la cuenta (paridad con la
                // condición de arriba) pero tampoco se castea a ciegas (C2).
                ctx.launcherLog.error("[Account] " + name + ": login offline sin resultado válido");
                continue;
            }
            JsonObject refreshed = LauncherContext.toJson(((AuthOutcome.Success) outcome).user());
            refreshed.addProperty("ID", accountId);
            try {
                ctx.db.updateData("accounts", refreshed, accountId);
                updateAccountRowData(accountId, refreshed);
            } catch (IOException e) {
                ctx.launcherLog.error("updateData accounts: " + e.getMessage());
            }
        }
    }

    /** Borra una cuenta inválida: .vdb + fila + reselección si era la activa. */
    private void dropAccount(int id, java.util.concurrent.atomic.AtomicInteger currentSelected,
        List<Integer> validIds) {
        try {
            ctx.db.deleteData("accounts", id);
        } catch (IOException e) {
            ctx.launcherLog.error("deleteData: " + e.getMessage());
        }
        removeAccountRow(id);
        validIds.remove(Integer.valueOf(id));
        if (currentSelected.get() != id) {
            return;
        }
        if (validIds.isEmpty()) {
            currentSelected.set(-1);
            try {
                JsonObject cc = ctx.readConfigClient();
                cc.add("account_selected", com.google.gson.JsonNull.INSTANCE);
                ctx.updateConfigClient(cc);
            } catch (IOException e) {
                ctx.launcherLog.error("updateData: " + e.getMessage());
            }
            popupClose();
            showOfflineBubble();
            return;
        }
        int next = validIds.get(0);
        currentSelected.set(next);
        try {
            JsonObject cc = ctx.readConfigClient();
            cc.addProperty("account_selected", next);
            ctx.updateConfigClient(cc);
        } catch (IOException e) {
            ctx.launcherLog.error("updateData: " + e.getMessage());
        }
        accountSelectById(next);
    }

    private static Boolean boolOrNull(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        try {
            return obj.get(key).getAsBoolean();
        } catch (Exception e) {
            return null;
        }
    }

    /** Como {@link #str} pero nunca lanza: valores no textuales (objeto/array) → null (C2). */
    private static String strSafe(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        try {
            return obj.get(key).getAsString();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * C2 (PLAN-REPARACION batch 0): si hubo cuentas corruptas salteadas en
     * startLauncher, popup de error CON SALIDA (OK) — el flow ya llegó a su
     * panel final, así que el usuario ve el error y puede dismissarlo.
     */
    private void popupSkipped(List<String> skipped) {
        if (skipped.isEmpty()) {
            return;
        }
        popupOpen("Error",
            "Algunas cuentas no se pudieron cargar y fueron omitidas:\n"
                + String.join("\n", skipped)
                + "\n\nRevisá la consola de juego (Ajustes → Mostrar en ventana) para más detalle.",
            "red", true, true, false);
    }

    // ---------------------------------------------------------------- E2E
    //
    // M6 (PLAN-REPARACION batch 3): el harness E2E completo (runE2e/e2eRun1/
    // e2eRun2, robot, clickFX, shotWin) vive en el sourceset `e2e`
    // (E2eHarness, mismo paquete) → no se empaqueta en el jar de producción.
    // AppShell lo carga por reflexión cuando `-Dapp.e2e` está setea; aquí
    // quedan solo los helpers que también usa el flujo normal (e2eMarker en
    // startLauncher, ui() en init) con visibilidad package-private.

    void e2eMarker(String msg) {
        ctx.launcherLog.log("E2E " + msg);
    }

    <T> T ui(java.util.function.Supplier<T> s) {
        java.util.concurrent.atomic.AtomicReference<T> ref = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        ctx.runLater(() -> {
            try {
                ref.set(s.get());
            } finally {
                // M2: si s.get() lanzaba, el latch nunca contaba → el
                // caller esperaba 15 s y recibía null sin señal del error.
                latch.countDown();
            }
        });
        try {
            latch.await(15, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return ref.get();
    }

    void ui(Runnable r) {
        ui(() -> {
            r.run();
            return null;
        });
    }

}
