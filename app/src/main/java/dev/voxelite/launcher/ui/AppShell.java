package dev.voxelite.launcher.ui;

import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

import javafx.beans.binding.Bindings;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.Background;
import javafx.scene.layout.BackgroundFill;
import javafx.scene.layout.CornerRadii;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.RadialGradient;
import javafx.scene.paint.Stop;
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
    private final Popup popup = Popup.create();

    final List<Panel> panelList = new ArrayList<>(); /* package-private: test seam T7.2 */
    final List<StackPane> panelRoots = new ArrayList<>();
    private StackPane panelsContainer;
    private Canvas glassOverlay; /* Fase 0.4: overlay de glass, opt-in por panel */
    String activePanel;

    LoginPanel loginPanel;
    HomePanel homePanel;
    SettingsPanel settingsPanel;

    // elementos compartidos registrados por los paneles
    private ImageView playerHeadImage;
    private Label playerHeadName;
    private FlowPane accountsList;

    public AppShell(Stage stage, LauncherContext ctx) {
        this.stage = stage;
        this.ctx = ctx;
        this.statusPoller = new StatusPoller(ctx);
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

        root.getChildren().addAll(bg, panelsContainer, popup.root());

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

    private StackPane backgroundLayer() {
        StackPane bg = new StackPane();
        bg.getStyleClass().add("background-layer");
        // T5.4: fill del token "background" via Theme.paint. app.css YA no
        // lista .background-layer como transparente: la sonda T5.4-B verificó
        // que el CSS gana a setBackground(), y la lista lo dejaba sin fill.
        // Top-left: el original usa background-position default (0% 0%).
        bg.setAlignment(Pos.TOP_LEFT);
        bg.setBackground(new Background(new BackgroundFill(Theme.paint("background"), CornerRadii.EMPTY, null)));

        ImageView photo = pickBackground(bg);
        if (photo != null) {
            bg.getChildren().add(photo);
        }

        Canvas overlay = new Canvas();
        overlay.setMouseTransparent(true);
        overlay.widthProperty().bind(bg.widthProperty());
        overlay.heightProperty().bind(bg.heightProperty());
        bg.getChildren().add(overlay);
        glassOverlay = overlay;
        overlay.widthProperty().addListener((obs, o, n) -> paintOverlay(overlay, bg.getWidth(), bg.getHeight()));
        // M4: también height — un resize que cambia solo la altura dejaba el
        // gradiente/stale (estirado) hasta el próximo cambio de width.
        // paintOverlay es idempotente (clearRect + repintado), el doble
        // disparo cuando cambian ambas dimensiones es inocuo.
        overlay.heightProperty().addListener((obs, o, n) -> paintOverlay(overlay, bg.getWidth(), bg.getHeight()));
        paintOverlay(overlay, 1280, 720);
        return bg;
    }

    /**
     * Fase 0.4 (PLAN-UI, op A): el overlay de glass (gradiente/sheen pintado en
     * Canvas, se repinta en cada resize) es costoso. Se vuelve opt-in por panel:
     * el login (hero glass) lo muestra; el main flat (home/settings) lo apaga →
     * superficie plana + ahorro de RAM/CPU. La foto de fondo se mantiene (imagen
     * única, no se repinta); su auditoría queda en Fase 6.3.
     */
    public void setGlassOverlay(boolean visible) {
        if (glassOverlay != null) {
            glassOverlay.setVisible(visible);
        }
    }

    /**
     * Capas de `setBackground()` (utils.js:39-78), pintadas de abajo hacia
     * arriba: linear 160deg (tokens), azul 82%/18% rgba(114,137,218,0.12) -> 0
     * al 45%, sheen 18%/22% rgba(255,255,255,0.05) -> 0 al 32% (en el CSS el
     * sheen es la capa superior). Sonda T5.4: geometría verificada — linear
     * por el centro con extent a la esquina más lejana, radiales concéntricas
     * farthest-corner, tokens parseados por Color.web (incluye rgba con espacios).
     */
    private void paintOverlay(Canvas c, double w, double h) {
        if (w <= 0 || h <= 0) {
            return;
        }
        GraphicsContext g = c.getGraphicsContext2D();
        g.clearRect(0, 0, w, h);

        // linear-gradient(160deg): CSS mide desde "hacia arriba" en sentido
        // horario -> vector (sin, -cos). Recta por el centro con extent a la
        // esquina más lejana (proportional=false, NO_CYCLE -> clamp en extremos).
        double theta = Math.toRadians(160);
        double dx = Math.sin(theta);
        double dy = -Math.cos(theta);
        double half = (Math.abs(w * dx) + Math.abs(h * dy)) / 2;
        g.setFill(new LinearGradient(w / 2 - dx * half, h / 2 - dy * half,
            w / 2 + dx * half, h / 2 + dy * half, false, CycleMethod.NO_CYCLE,
            new Stop(0, Theme.paint("background-overlay-start")),
            new Stop(1, Theme.paint("background-overlay-end"))));
        g.fillRect(0, 0, w, h);

        radialCircle(g, w, h, 0.82, 0.18, 0.45, Color.rgb(114, 137, 218, 0.12),
            Color.rgb(114, 137, 218, 0)); // azul: hardcoded en el JS original
        radialCircle(g, w, h, 0.18, 0.22, 0.32, Theme.paint("background-overlay-sheen"),
            Color.rgb(255, 255, 255, 0)); // sheen
    }

    /** `radial-gradient(circle at P, color, transparent)`: RadialGradient
     *  concéntrica (focusDistance=0, sonda T5.4-A) con radio a la esquina más
     *  lejana (farthest-corner = default del CSS). */
    private void radialCircle(GraphicsContext g, double w, double h, double px, double py,
        double fadeAt, Color color, Color fadeColor) {
        double cx = px * w;
        double cy = py * h;
        double r = Math.hypot(Math.max(cx, w - cx), Math.max(cy, h - cy));
        g.setFill(new RadialGradient(0, 0, cx, cy, r, false, CycleMethod.NO_CYCLE,
            new Stop(0, color), new Stop(fadeAt, fadeColor)));
        g.fillRect(0, 0, w, h);
    }

    /** Foto de fondo ÚNICA (T5.4). El original traía easterEgg/ con 0.5% de
     *  probabilidad, pero ambas carpetas tenían la MISMA imagen y la feature
     *  nunca se implementó -> el usuario pidió eliminarla. Top-left con escala
     *  cover (background-size: cover, sin background-position). */
    private ImageView pickBackground(StackPane bg) {
        URL url = AppShell.class.getResource("/images/background/dark/background.jpg");
        if (url == null) {
            return null;
        }
        Image img = new Image(url.toExternalForm());
        ImageView iv = new ImageView(img);
        iv.setPreserveRatio(true);
        iv.setSmooth(true);
        iv.setPickOnBounds(false);
        // cover: escala al max(w/iw, h/ih). Deps += img.widthProperty()/
        // heightProperty() porque la carga es asincrónica: sin ellas el
        // binding corre con 0x0 y deja la foto en escala 1 (race de T5.4).
        iv.scaleXProperty().bind(Bindings.createDoubleBinding(() -> {
            double w = bg.getWidth();
            double h = bg.getHeight();
            if (w <= 0 || h <= 0 || img.getWidth() <= 0 || img.getHeight() <= 0) {
                return 1.0;
            }
            return Math.max(w / img.getWidth(), h / img.getHeight());
        }, bg.widthProperty(), bg.heightProperty(), img.widthProperty(), img.heightProperty()));
        iv.scaleYProperty().bind(iv.scaleXProperty());
        return iv;
    }

    // ---------------------------------------------------------------- panels

    private void createPanels() {
        try {
            loginPanel = new LoginPanel();
            homePanel = new HomePanel();
            settingsPanel = new SettingsPanel();
            Panel[] panels = { loginPanel, homePanel, settingsPanel };
            String[] names = { "login", "home", "settings" };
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
            // Fase 0.4: glass overlay solo en el login (hero); main flat lo apaga.
            setGlassOverlay("login".equals(activePanel));
        });
        ctx.presence.setPage("home".equals(id) || "settings".equals(id) ? id : null);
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

    public void setAccountsList(FlowPane list) {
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

    /** `focusAccountSettingsTab()` de `home.js`: click en player-head abre tab Cuentas. */
    public void focusAccountSettingsTab() {
        for (Panel p : panelList) {
            if (p instanceof dev.voxelite.launcher.ui.panels.SettingsPanel sp) {
                sp.focusAccountTab();
                return;
            }
        }
    }

    /** Add row de Settings: `showLoginCancel()` muestra el cancel-home. */
    public void showLoginCancel() {
        for (Panel p : panelList) {
            if (p instanceof dev.voxelite.launcher.ui.panels.LoginPanel lp) {
                lp.showCancelHome();
                return;
            }
        }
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

    /** `addAccount(data)` de `utils.js`: fila con skin head, name, uuid y delete. */
    public void addAccount(JsonObject data) {
        int id = data.get("ID").getAsInt();
        String name = str(data, "name");
        String uuid = str(data, "uuid");
        String base64 = skinBase64(data);

        ImageView head = new ImageView();
        head.getStyleClass().add("profile-image");
        head.setFitWidth(70); /* T5.8: .profile-image 70px del original */
        head.setFitHeight(70);

        Label nameLabel = new Label(name);
        nameLabel.getStyleClass().add("profile-name");
        Label uuidLabel = new Label(uuid);
        uuidLabel.getStyleClass().add("profile-uuid");
        VBox infos = new VBox(2, nameLabel, uuidLabel);
        infos.getStyleClass().add("profile-infos");

        // T5.8: .delete-profile del original = 60x60 glass + glyph account-delete
        // rojo (CSS lo dimensiona/colorea); userData/id se conservan para el
        // handler y los tests e2e
        Label delete = Fonts.iconLabel("icon-account-delete");
        delete.getStyleClass().add("delete-profile");
        delete.setUserData("delete");
        delete.setId(String.valueOf(id));

        HBox row = new HBox(10, head, infos, delete);
        row.getStyleClass().add("account");
        row.setPrefWidth(385); /* .account width calc(400px - 15px) */
        row.setMaxWidth(385);
        row.setId(String.valueOf(id));
        row.setUserData(data);
        Motion.attachAll(row); /* T5.10: hover/press de .account/.delete-profile */
        row.setOnMouseClicked(e -> {
            Node t = e.getTarget() instanceof Node n ? n : null;
            if (t == delete && accountDeleteHandler != null) {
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

        ctx.runLater(() -> {
            Node row = findAccountRow(id);
            if (row == null) {
                return;
            }
            row.getStyleClass().add("account-select");
            for (Node other : accountsList.getChildren()) {
                if (other != row) {
                    other.getStyleClass().remove("account-select");
                }
            }
            if (playerHeadName != null && name != null && !name.isEmpty()) {
                playerHeadName.setText(name);
            }
        });

        ctx.presence.setPlayerName(name);

        if (base64 != null) {
            ctx.exec(() -> {
                String uri = headTexture(base64);
                if (uri != null) {
                    ctx.runLater(() -> headplayerImage(uri));
                }
            });
        }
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

    private String skinBase64(JsonObject account) {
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
            ctx.runLater(() -> changePanel("login"));
            return;
        }
        e2eMarker("sl-start accounts=" + accounts.size());

        if (accounts.isEmpty()) {
            popupClose();
            changePanel("login");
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
            changePanel("login");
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
            changePanel("login");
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
                + "\n\nRevisá la consola de juego (Ajustes → Mostrar consola) para más detalle.",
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
