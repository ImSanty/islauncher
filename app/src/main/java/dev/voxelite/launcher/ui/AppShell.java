package dev.voxelite.launcher.ui;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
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
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

import dev.voxelite.launcher.core.auth.AZauth;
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

/**
 * Ventana principal + shell de UI (T4.1/T4.3/T4.4/T4.10/T4.12): stage
 * `VoxeliteLauncher` 1280x720 min 980x552 con barra de título nativa de
 * Windows (DECORATED; minimize/maximize/close/drag/resize los gestiona el SO),
 * atajos Ctrl+W / Ctrl+Shift+I, background (dark + 0.5% easterEgg con
 * capas de overlay), popup, paneles FXML y lógica compartida del original:
 * `addAccount`, `accountSelect`, `headplayer`, `setStatus`/`setStatusTarget`
 * (poll 3 s con samples locales + externo), `taskbarLoad/Progress/Reset` y
 * `startLauncher()` de `launcher.js`.
 */
public final class AppShell {

    private final Stage stage;
    private final LauncherContext ctx;
    private final Popup popup = Popup.create();

    private final List<Panel> panelList = new ArrayList<>();
    private final List<StackPane> panelRoots = new ArrayList<>();
    private StackPane panelsContainer;
    private String activePanel;

    private LoginPanel loginPanel;
    private HomePanel homePanel;
    private SettingsPanel settingsPanel;

    // elementos compartidos registrados por los paneles
    private Label serverStatusName;
    private Label serverStatusText;
    private Region statusPlayerContainer;
    private Label playerCountLabel;
    private ImageView serverStatusIcon;
    private ImageView playerHeadImage;
    private Label playerHeadName;
    private VBox accountsList;

    // estado del poll de status (cierre por token, como statusPollToken)
    // M1: setStatus se llama desde FX y workers, e isCurrent se lee en los
    // workers del poll — sin volatile/atómico, un lost-update de ++token
    // dejaba dos sesiones "current" con el MISMO token (doble poll cada 3 s
    // + fights de UI) y el worker podía no ver el statusGuard nuevo
    // (status de la instancia vieja pisaba al nuevo).
    private volatile String statusGuard;
    private final java.util.concurrent.atomic.AtomicInteger statusToken = new java.util.concurrent.atomic.AtomicInteger();
    private StatusSession currentSession;

    /** Snapshot de `setStatus` (`lastGoodSnapshot`). */
    private record Snapshot(int ping, int players, String icon) {
    }

    /** Sesión de poll de una instancia (`consecutiveFailures`, `lastGoodSnapshot`, `isFirstPoll`). */
    private final class StatusSession {
        int token;
        String ip;
        int port;
        String displayLabel;
        String normalized;
        int failures;
        Snapshot lastGood;
        String resolvedExternalIcon;
        boolean isFirstPoll = true;
        String lastAppliedIcon;
        ServerStatus external;
        boolean uiUpdated;
        // C4: muestras SLP del ciclo ACTUAL (el original las crea locales por
        // pollStatus, utils.js:340-341). Se limpian al inicio de cada pollCycle
        // y las leen refreshUI (mediana de ping, players locales, fallback de
        // ícono). Thread-safe: el fetch externo (worker) y el loop SLP corren
        // en paralelo, igual que el .then() del original sobre el event loop.
        final List<Integer> pingSamples = new java.util.concurrent.CopyOnWriteArrayList<>();
        final List<ServerStatus> successfulSamples = new java.util.concurrent.CopyOnWriteArrayList<>();
    }

    public AppShell(Stage stage, LauncherContext ctx) {
        this.stage = stage;
        this.ctx = ctx;
    }

    public Stage stage() {
        return stage;
    }

    public Popup popup() {
        return popup;
    }

    public void init() {
        ctx.shell = this;
        ctx.debugWindow = new DebugWindow(ctx);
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
        stage.setOnCloseRequest(e -> System.exit(0));

        StackPane root = new StackPane();
        root.getStyleClass().add("app-root");

        StackPane bg = backgroundLayer();
        panelsContainer = new StackPane();
        panelsContainer.getStyleClass().add("panels");

        root.getChildren().addAll(bg, panelsContainer, popup.root());

        Scene scene = new Scene(root, 1280, 720);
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
            if (e.isControlDown() && e.isShiftDown() && e.getCode() == KeyCode.I) {
                ctx.debugWindow.toggle();
                e.consume();
            } else if (e.isControlDown() && e.getCode() == KeyCode.W) {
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
            ctx.exec(() -> runE2e(e2e));
        }
    }

    // ---------------------------------------------------------------- background

    private StackPane backgroundLayer() {
        StackPane bg = new StackPane();
        bg.getStyleClass().add("background-layer");
        bg.setBackground(new Background(new BackgroundFill(Color.web("#292929"), CornerRadii.EMPTY, null)));

        String file = pickBackground();
        if (file != null) {
            Image img = new Image(AppShell.class.getResource(file).toExternalForm());
            ImageView iv = new ImageView(img);
            iv.setPreserveRatio(true);
            iv.setSmooth(true);
            iv.setPickOnBounds(false);
            iv.scaleXProperty().bind(Bindings.createDoubleBinding(() -> {
                double w = bg.getWidth();
                double h = bg.getHeight();
                if (w <= 0 || h <= 0 || img.getWidth() <= 0) {
                    return 1.0;
                }
                return Math.max(w / img.getWidth(), h / img.getHeight());
            }, bg.widthProperty(), bg.heightProperty()));
            iv.scaleYProperty().bind(iv.scaleXProperty());
            bg.getChildren().add(iv);
        }

        Canvas overlay = new Canvas();
        overlay.setMouseTransparent(true);
        overlay.widthProperty().bind(bg.widthProperty());
        overlay.heightProperty().bind(bg.heightProperty());
        bg.getChildren().add(overlay);
        overlay.widthProperty().addListener((obs, o, n) -> paintOverlay(overlay, bg.getWidth(), bg.getHeight()));
        // M4: también height — un resize que cambia solo la altura dejaba el
        // gradiente/stale (estirado) hasta el próximo cambio de width.
        // paintOverlay es idempotente (clearRect + repintado), el doble
        // disparo cuando cambian ambas dimensiones es inocuo.
        overlay.heightProperty().addListener((obs, o, n) -> paintOverlay(overlay, bg.getWidth(), bg.getHeight()));
        paintOverlay(overlay, 1280, 720);
        return bg;
    }

    /** Capas de `setBackground()`: sheen 18% 22%, azul 82% 18% 0.12, linear 160deg. */
    private void paintOverlay(Canvas c, double w, double h) {
        GraphicsContext g = c.getGraphicsContext2D();
        g.clearRect(0, 0, w, h);
        double angle = Math.toRadians(160);
        double dx = Math.sin(angle);
        double dy = -Math.cos(angle);
        g.setFill(new LinearGradient(0, 0, dx * 0.6, dy * 0.6, true, CycleMethod.NO_CYCLE,
            new Stop(0, Color.rgb(3, 4, 10, 0.5)),
            new Stop(1, Color.rgb(2, 3, 6, 0.78))));
        g.fillRect(0, 0, w, h);
        radial(g, 0.18 * w, 0.22 * h, Math.min(w, h) * 0.32, Color.rgb(255, 255, 255, 0.05));
        radial(g, 0.82 * w, 0.18 * h, Math.min(w, h) * 0.45, Color.rgb(114, 137, 218, 0.12));
    }

    private void radial(GraphicsContext g, double cx, double cy, double r, Color col) {
        int steps = 6;
        for (int i = steps; i >= 1; i--) {
            double t = i / (double) steps;
            g.setFill(Color.rgb((int) (col.getRed() * 255), (int) (col.getGreen() * 255),
                (int) (col.getBlue() * 255), col.getOpacity() * (1 - t)));
            g.fillOval(cx - r * t, cy - r * t, 2 * r * t, 2 * r * t);
        }
    }

    /** `setBackground()`: easterEgg con `Math.random() < 0.005`, si no dark. */
    private String pickBackground() {
        String dir = "/images/background/easterEgg/";
        if (Math.random() >= 0.005) {
            dir = "/images/background/dark/";
        }
        List<String> files = listDir(dir);
        if (files.isEmpty()) {
            files = listDir("/images/background/dark/");
            dir = "/images/background/dark/";
        }
        if (files.isEmpty()) {
            return null;
        }
        return dir + files.get(new Random().nextInt(files.size()));
    }

    /** Manifesto `list.txt` (listar archivos dentro de un jar no es posible de otra forma). */
    private List<String> listDir(String dir) {
        URL url = AppShell.class.getResource(dir + "list.txt");
        if (url == null) {
            return List.of();
        }
        try (InputStream in = url.openStream()) {
            List<String> out = new ArrayList<>();
            for (String line : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
                String t = line.trim();
                if (!t.isEmpty()) {
                    out.add(t);
                }
            }
            return out;
        } catch (IOException e) {
            return List.of();
        }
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
        Label hint = new Label("Revisá los logs (Ctrl+Shift+I) para más detalle.");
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
        head.setFitWidth(40);
        head.setFitHeight(40);

        Label nameLabel = new Label(name);
        nameLabel.getStyleClass().add("profile-name");
        Label uuidLabel = new Label(uuid);
        uuidLabel.getStyleClass().add("profile-uuid");
        VBox infos = new VBox(2, nameLabel, uuidLabel);
        infos.getStyleClass().add("profile-infos");

        Region delete = new Region();
        delete.getStyleClass().addAll("delete-profile");
        delete.setMinSize(18, 18);
        delete.setPrefSize(18, 18);
        delete.setUserData("delete");
        delete.setId(String.valueOf(id));

        HBox row = new HBox(10, head, infos, delete);
        row.getStyleClass().add("account");
        row.setId(String.valueOf(id));
        row.setUserData(data);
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

    private static String str(JsonObject obj, String key) {
        return obj != null && obj.has(key) && !obj.get(key).isJsonNull() ? obj.get(key).getAsString() : null;
    }

    // ---------------------------------------------------------------- status

    /** `setStatusTarget(instanceName)` (guard). */
    public void setStatusTarget(String instanceName) {
        if (instanceName != null && !instanceName.trim().isEmpty()) {
            statusGuard = instanceName.trim();
        } else {
            statusGuard = null;
        }
    }

    /** `setStatus(opt, displayNameOverride)` con poll de 3 s. */
    public void setStatus(JsonObject opt, String displayNameOverride) {
        String normalized = displayNameOverride == null ? null : displayNameOverride.trim();
        if (statusGuard != null && normalized != null && !statusGuard.equals(normalized)) {
            return;
        }

        int token = statusToken.incrementAndGet(); // M1: atómico
        String displayLabel = displayNameOverride != null ? displayNameOverride
            : (opt != null && opt.has("nameServer") ? opt.get("nameServer").getAsString() : "Server");
        String ip = opt != null && opt.has("ip") ? opt.get("ip").getAsString() : null;
        int port = opt != null && opt.has("port") && !opt.get("port").isJsonNull()
            ? opt.get("port").getAsInt() : 25565;

        ctx.runLater(() -> {
            if (serverStatusName != null && displayLabel != null && !displayLabel.isEmpty()) {
                serverStatusName.setText(displayLabel);
            }
        });

        StatusSession session = new StatusSession();
        session.token = token;
        session.ip = ip;
        session.port = port;
        session.displayLabel = displayLabel;
        session.normalized = normalized;
        currentSession = session;

        if (ip == null || ip.isEmpty()) {
            ctx.runLater(() -> applyOffline(session));
            return;
        }

        ctx.exec(() -> pollCycle(session));
    }

    private boolean isCurrent(StatusSession s) {
        // M1: statusToken es AtomicInteger (incremento atómico) y statusGuard
        // volatile — ambos se leen desde los workers del poll.
        return s.token == statusToken.get()
            && (statusGuard == null || s.normalized == null || statusGuard.equals(s.normalized));
    }

    private void pollCycle(StatusSession s) {
        if (!isCurrent(s)) {
            return;
        }
        int attempts = s.isFirstPoll ? 1 : 2;
        // C4: las muestras son por ciclo (original: locales en pollStatus) —
        // limpiar los campos de sesión que lee refreshUI, no crear locales
        // (antes nunca se asignaban → mediana/players/ícono locales vacíos
        // siempre, y el SLP directo no sostenía el estado online).
        s.pingSamples.clear();
        s.successfulSamples.clear();

        ctx.exec(() -> {
            try {
                ServerStatus ext = ExternalStatus.fetch(s.ip, s.port);
                if (ext != null && ext.icon() != null) {
                    s.resolvedExternalIcon = ext.icon();
                }
                if (isCurrent(s)) {
                    s.external = ext;
                    refreshUI(s);
                }
            } catch (Exception e) {
                s.external = null;
            }
        });

        for (int attempt = 0; attempt < attempts; attempt++) {
            if (!isCurrent(s)) {
                break;
            }
            try {
                ServerStatus sample = new StatusServer(s.ip, s.port).getStatus();
                s.successfulSamples.add(sample);
                if (sample.ping() != null && sample.ping() >= 0) {
                    s.pingSamples.add(sample.ping());
                }
                if (isCurrent(s)) {
                    refreshUI(s);
                }
            } catch (Exception e) {
                // sample falló, igual que .catch(() => ({error}))
            }
            if (attempt < attempts - 1) {
                try {
                    Thread.sleep(s.isFirstPoll ? 50 : 120);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }

        s.isFirstPoll = false;

        if (!s.uiUpdated && isCurrent(s)) {
            s.failures += 1;
            if (s.lastGood != null && s.failures <= 2) {
                ctx.runLater(() -> applyOnline(s, s.lastGood));
            } else {
                ctx.runLater(() -> applyOffline(s));
            }
        }

        if (isCurrent(s)) {
            ctx.schedule(() -> pollCycle(s), 3000);
        }
    }

    private void refreshUI(StatusSession s) {
        Integer currentLocalPing = null;
        List<Integer> sorted = new ArrayList<>(s.pingSamples);
        if (!sorted.isEmpty()) {
            Collections.sort(sorted);
            currentLocalPing = sorted.get(sorted.size() / 2);
        }
        Integer currentLocalPlayers = s.successfulSamples.isEmpty()
            ? null : normalizePlayerCount(s.successfulSamples.get(s.successfulSamples.size() - 1));

        Integer externalPing = s.external != null ? s.external.ping() : null;
        Integer externalPlayers = s.external != null ? s.external.players() : null;

        int finalPing = choosePing(s, currentLocalPing, externalPing);
        int finalPlayers = choosePlayers(s, currentLocalPlayers, externalPlayers);

        String iconCandidate = s.external != null && s.external.icon() != null ? s.external.icon() : null;
        if (iconCandidate == null) {
            for (ServerStatus sample : s.successfulSamples) {
                if (sample.icon() != null) {
                    iconCandidate = sample.icon();
                    break;
                }
            }
        }
        if (iconCandidate == null) {
            iconCandidate = s.resolvedExternalIcon;
        }
        if (iconCandidate == null && s.lastGood != null) {
            iconCandidate = s.lastGood.icon();
        }
        if (iconCandidate != null) {
            s.resolvedExternalIcon = iconCandidate;
        }

        boolean hasEvidenceOfLife = (currentLocalPing != null && currentLocalPing >= 0)
            || (s.external != null && s.external.online())
            || (currentLocalPlayers != null && currentLocalPlayers > 0)
            || (s.external != null && s.external.players() != null && s.external.players() > 0);

        if (hasEvidenceOfLife) {
            s.failures = 0;
            Snapshot snapshot = new Snapshot((int) Math.max(0, Math.round(finalPing * 0.35)),
                finalPlayers, s.resolvedExternalIcon);
            s.lastGood = snapshot;
            s.uiUpdated = true;
            ctx.runLater(() -> applyOnline(s, snapshot));
            return;
        }
        s.uiUpdated = false;
    }


    private int choosePing(StatusSession s, Integer localPing, Integer externalPing) {
        Integer previous = s.lastGood != null ? s.lastGood.ping() : null;
        List<String> sources = new ArrayList<>();
        List<Integer> values = new ArrayList<>();
        if (localPing != null && localPing >= 0) {
            sources.add("local");
            values.add(localPing);
        }
        if (externalPing != null && externalPing >= 0) {
            sources.add("external");
            values.add(externalPing);
        }
        if (sources.isEmpty()) {
            return previous != null ? previous : 0;
        }
        if (sources.size() == 1) {
            return Math.max(0, Math.round(values.get(0)));
        }
        if (previous != null) {
            int bestIdx = 0;
            double bestDelta = Integer.MAX_VALUE;
            for (int i = 0; i < sources.size(); i++) {
                double delta = Math.abs(values.get(i) - previous);
                if (delta < bestDelta) {
                    bestDelta = delta;
                    bestIdx = i;
                }
            }
            if (!"external".equals(sources.get(bestIdx))) {
                for (int i = 0; i < sources.size(); i++) {
                    if ("external".equals(sources.get(i)) && values.get(i) <= values.get(bestIdx) * 0.8) {
                        int bestExt = Integer.MAX_VALUE;
                        for (int j = 0; j < sources.size(); j++) {
                            if ("external".equals(sources.get(j))) {
                                bestExt = Math.min(bestExt, values.get(j));
                            }
                        }
                        return Math.max(0, Math.round(bestExt));
                    }
                }
            }
            return Math.max(0, Math.round(values.get(bestIdx)));
        }
        // sin prev: external primero, luego menor valor
        int ext = Integer.MAX_VALUE;
        int local = Integer.MAX_VALUE;
        for (int i = 0; i < sources.size(); i++) {
            if ("external".equals(sources.get(i))) {
                ext = Math.min(ext, values.get(i));
            } else {
                local = Math.min(local, values.get(i));
            }
        }
        int chosen = ext != Integer.MAX_VALUE ? ext : local;
        return Math.max(0, Math.round(chosen));
    }

    private int choosePlayers(StatusSession s, Integer localPlayers, Integer externalPlayers) {
        Integer previous = s.lastGood != null ? s.lastGood.players() : null;
        boolean validLocal = localPlayers != null && localPlayers >= 0;
        boolean validExternal = externalPlayers != null && externalPlayers >= 0;
        if (validLocal && validExternal) {
            if (previous == null) {
                return Math.max(0, Math.round(Math.max(localPlayers, externalPlayers)));
            }
            double localDelta = Math.abs(localPlayers - previous);
            double externalDelta = Math.abs(externalPlayers - previous);
            if (externalDelta <= localDelta * 1.5) {
                return Math.max(0, Math.round(externalPlayers));
            }
            return Math.max(0, Math.round(localPlayers));
        }
        if (validLocal) {
            return Math.max(0, Math.round(localPlayers));
        }
        if (validExternal) {
            return Math.max(0, Math.round(externalPlayers));
        }
        return previous != null ? Math.max(0, Math.round(previous)) : 0;
    }

    private int normalizePlayerCount(ServerStatus sample) {
        return sample.players() != null ? Math.max(0, Math.round(sample.players())) : 0;
    }

    private void applyOnline(StatusSession s, Snapshot snapshot) {
        if (!isCurrent(s)) {
            return;
        }
        if (serverStatusText != null) {
            serverStatusText.setText("Online - " + snapshot.ping() + " ms");
            serverStatusText.getStyleClass().remove("offline");
        }
        if (playerCountLabel != null) {
            playerCountLabel.setText(String.valueOf(snapshot.players()));
        }
        if (statusPlayerContainer != null) {
            statusPlayerContainer.getStyleClass().remove("offline");
        }
        applyServerIcon(s, snapshot.icon() != null ? snapshot.icon() : s.resolvedExternalIcon);
    }

    private void applyOffline(StatusSession s) {
        if (!isCurrent(s)) {
            return;
        }
        if (serverStatusText != null) {
            serverStatusText.getStyleClass().add("offline");
            serverStatusText.setText("Server - 0 ms");
        }
        if (playerCountLabel != null) {
            playerCountLabel.setText("0");
        }
        if (statusPlayerContainer != null) {
            statusPlayerContainer.getStyleClass().add("offline");
        }
        applyServerIcon(s, null);
    }

    private void applyServerIcon(StatusSession s, String src) {
        if (serverStatusIcon == null) {
            return;
        }
        String next = src != null ? src : "default";
        if (next.equals(s.lastAppliedIcon)) {
            return;
        }
        s.lastAppliedIcon = next;
        ctx.runLater(() -> {
            if (src == null) {
                serverStatusIcon.setImage(ImageUtil.defaultIcon());
            } else {
                serverStatusIcon.setImage(ImageUtil.fromDataUri(src));
            }
        });
    }

    public void registerHomeStatusElements(Label name, Label text, Region container, Label players,
        ImageView icon) {
        ctx.runLater(() -> {
            serverStatusName = name;
            serverStatusText = text;
            statusPlayerContainer = container;
            playerCountLabel = players;
            serverStatusIcon = icon;
        });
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

    /** `startLauncher()` de `launcher.js`. */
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
        Integer accountSelected = intOrNull(configClient, "account_selected");
        e2eMarker("sl-start accounts=" + accounts.size() + " selected=" + accountSelected);

        if (!accounts.isEmpty()) {
            LauncherConfig config = ctx.config;
            // C2 (PLAN-REPARACION batch 0): cuentas corruptas (ID/meta.type
            // missing, null o no textuales) ya no matan el flow con una
            // excepción sin log; se saltean y al final se muestra un popup de
            // error con salida (OK) — nunca un dead-end.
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
                String type = strSafe(meta, "type");
                if (type == null) {
                    ctx.launcherLog.error("startLauncher: la cuenta ID " + accountId
                        + " no tiene meta.type válido; se omite");
                    skipped.add("la cuenta ID " + accountId + " sin meta.type válido");
                    continue;
                }
                Boolean online = boolOrNull(meta, "online");
                String name = str(account, "name");

                popupOpen("Iniciando sesión",
                    "Cargardo datos de la cuenta: " + type + " | Username: " + name,
                    "var(--color)", false, false, false);

                AuthOutcome outcome = null;
                try {
                    AuthUser user = LauncherContext.toUser(account);
                    if ("Xbox".equals(type)) {
                        ctx.launcherLog.log("Tipo de cuenta: " + type + " | Username: " + name);
                        outcome = new Microsoft(config.clientId(), Microsoft.DEFAULT_REDIRECT_URI).refresh(user);
                    } else if ("AZauth".equals(type)) {
                        ctx.launcherLog.log("Tipo de cuenta: " + type + " | Username: " + name);
                        outcome = new AZauth(config.azauthUrl()).verify(user);
                    } else if ("Mojang".equals(type)) {
                        ctx.launcherLog.log("Account Type: " + type + " | Username: " + name);
                        if (online != null && !online) {
                            outcome = new Mojang().login(name, null);
                        } else {
                            outcome = new Mojang().refresh(user);
                        }
                    } else {
                        ctx.launcherLog.error("[Account] " + name + ": Account Type Not Found");
                        ctx.db.deleteData("accounts", accountId);
                        if (accountSelected != null && accountSelected == accountId) {
                            configClient.add("account_selected", com.google.gson.JsonNull.INSTANCE);
                            ctx.updateConfigClient(configClient);
                        }
                        continue;
                    }
                } catch (IOException e) {
                    ctx.launcherLog.error("[Account] " + name + ": " + e.getMessage());
                    continue;
                }

                boolean isOfflineLogin = "Mojang".equals(type) && online != null && !online;

                if (!isOfflineLogin && !(outcome instanceof AuthOutcome.Success)) {
                    try {
                        ctx.db.deleteData("accounts", accountId);
                        if (accountSelected != null && accountSelected == accountId) {
                            configClient.add("account_selected", com.google.gson.JsonNull.INSTANCE);
                            ctx.updateConfigClient(configClient);
                        }
                    } catch (IOException e) {
                        ctx.launcherLog.error("deleteData: " + e.getMessage());
                    }
                    String errMsg = outcome instanceof AuthOutcome.Failure
                        ? ((AuthOutcome.Failure) outcome).error().message() : "Unknown Error";
                    ctx.launcherLog.error("[Account] " + name + ": " + errMsg);
                    continue;
                }

                if (!(outcome instanceof AuthOutcome.Success)) {
                    // offline login fallido: no se borra la cuenta (paridad con
                    // la condición de arriba) pero tampoco se castea a ciegas (C2).
                    ctx.launcherLog.error("[Account] " + name + ": login offline sin resultado válido");
                    continue;
                }
                JsonObject refreshed = LauncherContext.toJson(((AuthOutcome.Success) outcome).user());
                refreshed.addProperty("ID", accountId);
                try {
                    ctx.db.updateData("accounts", refreshed, accountId);
                    addAccount(refreshed);
                    if (accountSelected != null && accountSelected == accountId) {
                        accountSelect(refreshed);
                    }
                } catch (IOException e) {
                    ctx.launcherLog.error("updateData accounts: " + e.getMessage());
                }
            }

            try {
                accounts = ctx.db.readAllData("accounts");
                configClient = ctx.readConfigClient();
            } catch (IOException e) {
                ctx.launcherLog.error("startLauncher re-read: " + e.getMessage());
                accounts = List.of();
            }
            accountSelected = intOrNull(configClient, "account_selected");

            if (accountSelected == null && !accounts.isEmpty()) {
                Integer uuid = intOrNull(accounts.get(0), "ID");
                if (uuid == null) {
                    ctx.launcherLog.error("startLauncher: la primera cuenta no tiene ID válido; no se preselecciona");
                    skipped.add("no se pudo preseleccionar cuenta (ID inválido)");
                } else {
                    configClient.addProperty("account_selected", uuid);
                    try {
                        ctx.updateConfigClient(configClient);
                    } catch (IOException e) {
                        ctx.launcherLog.error("updateData: " + e.getMessage());
                    }
                    accountSelect(accounts.get(0).get("ID"));
                    e2eMarker("sl-set uuid=" + uuid);
                }
            }

            if (accounts.isEmpty()) {
                configClient.add("account_selected", com.google.gson.JsonNull.INSTANCE);
                try {
                    ctx.updateConfigClient(configClient);
                } catch (IOException e) {
                    ctx.launcherLog.error("updateData: " + e.getMessage());
                }
                popupClose();
                changePanel("login");
                popupSkipped(skipped);
                return;
            }

            popupClose();
            changePanel("home");
            popupSkipped(skipped);
        } else {
            popupClose();
            changePanel("login");
        }
    }

    private static Integer intOrNull(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        try {
            return obj.get(key).getAsInt();
        } catch (Exception e) {
            return null;
        }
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
                + "\n\nRevisá los logs (Ctrl+Shift+I) para más detalle.",
            "red", true, true, false);
    }

    // ---------------------------------------------------------------- E2E

    /**
     * Harness E2E de la Verificación Fase 4, gateado por `-Dapp.e2e=run1|run2`:
     * un robot clickea la UI real (centro de `getBoundsOnScreen`) y el shell
     * emite markers `E2E <stage>` en stdout para el orquestador (tools/e2e.sh).
     */
    private void runE2e(String mode) {
        try {
            java.awt.Robot robot = new java.awt.Robot();
            robot.setAutoWaitForIdle(true);
            if ("run2".equals(mode)) {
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

    private void e2eMarker(String msg) {
        ctx.launcherLog.log("E2E " + msg);
    }

    private <T> T ui(java.util.function.Supplier<T> s) {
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

    private void ui(Runnable r) {
        ui(() -> {
            r.run();
            return null;
        });
    }

    private boolean waitFor(java.util.function.BooleanSupplier cond, long timeoutMs) {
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

    private void click(java.awt.Robot robot, Node node) {
        javafx.geometry.Bounds b = ui(() -> node.localToScreen(node.getBoundsInLocal()));
        if (b == null) {
            return;
        }
        int cx = (int) (b.getMinX() + b.getWidth() / 2);
        int cy = (int) (b.getMinY() + b.getHeight() / 2);
        e2eMarker("click " + node.getStyleClass() + " xy=" + cx + "," + cy);
        robot.mouseMove(cx, cy);
        robot.delay(150);
        robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
        robot.delay(40);
        robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
        robot.delay(250);
    }

    /** Click a nivel FX para el harness: Button.fire() o handler onMouseClicked. */
    private void clickFX(Node node) {
        ui(() -> {
            if (node instanceof Button b) {
                b.fire();
            } else if (node.getOnMouseClicked() != null) {
                // handlers reales usan `e` (e.consume()); MouseEvent sintético
                node.getOnMouseClicked().handle(new javafx.scene.input.MouseEvent(
                    javafx.scene.input.MouseEvent.MOUSE_CLICKED,
                    0, 0, 0, 0, javafx.scene.input.MouseButton.PRIMARY, 1,
                    false, false, false, false, false, false, false, false, false, false,
                    new javafx.scene.input.PickResult(node,
                        new javafx.geometry.Point3D(0, 0, 0), 0)));
            }
            return null;
        });
    }

    /** shotwin.ps1 desde el propio proceso: captura la ventana por título. */
    private void shotWin(String title, String file) {
        // `run` tiene workingDir=app/ → rutas absolutas desde la raíz del repo
        java.nio.file.Path root = java.nio.file.Paths.get(System.getProperty("user.dir")).getParent();
        ctx.exec(() -> {
            try {
                Process p = new ProcessBuilder("powershell", "-NoProfile", "-ExecutionPolicy",
                    "Bypass", "-File", root.resolve("tools/shotwin.ps1").toString(), "-Title", title, "-Out",
                    root.resolve("e2e-shots/" + file).toString()).redirectErrorStream(true).start();
                String out = new String(p.getInputStream().readAllBytes());
                ctx.launcherLog.log("E2E shotwin " + file + " " + out.trim());
            } catch (Exception e) {
                ctx.launcherLog.error("shotwin: " + e.getMessage());
            }
        });
    }

    private boolean panelVisible(String id) {
        for (StackPane p : panelRoots) {
            if (p.getStyleClass().contains(id)) {
                return p.isVisible();
            }
        }
        return false;
    }

    private void e2eRun1(java.awt.Robot robot) {
        if (!waitFor(() -> ui(() -> panelVisible("home")), 60000)) {
            e2eMarker("FAIL home-visible roots=" + ui(() -> panelRoots.size())
                + " active=" + activePanel);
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
        if (!waitFor(() -> ui(() -> panelVisible("settings")), 8000)) {
            e2eMarker("FAIL settings-open popup=" + ui(() -> popup.root().isVisible())
                + " btn=" + ui(() -> homePanel.settingsBtn().isVisible()));
            return;
        }
        e2eMarker("settings-open");
        clickFX(settingsPanel.navLabelById("launcher"));
        if (!waitFor(() -> ui(() -> settingsPanel.tabVisible("launcher")), 5000)) {
            e2eMarker("FAIL settings-launcher-tab");
            return;
        }
        e2eMarker("settings-launcher-tab");
        clickFX(settingsPanel.consoleWindowBtn());
        if (waitFor(() -> ui(() -> ctx.consoleWindow.isOpen()), 8000)) {
            e2eMarker("console-open");
            shotWin("Voxelite Launcher", "05-console.png");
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
        ui(() -> settingsPanel.maxFilesInput().setText("7"));
        if (waitFor(() -> storedLauncher("download_multi", "7"), 8000)) {
            e2eMarker("maxfiles-stored " + storedAcc());
        } else {
            e2eMarker("FAIL maxfiles-stored");
            return;
        }

        clickFX(settingsPanel.navLabelById("account"));
        int rows = -1;
        if (waitFor(() -> ui(() -> settingsPanel.accountsList().getChildren().size()) >= 2, 8000)) {
            rows = ui(() -> settingsPanel.accountsList().getChildren().size());
        }
        e2eMarker("accounts-rows " + rows + " " + storedAcc());

        clickFX(settingsPanel.addRow());
        if (waitFor(() -> ui(() -> panelVisible("login") && loginPanel.cancelHome().isVisible()), 8000)) {
            e2eMarker("addrow-login-visible");
        } else {
            e2eMarker("FAIL addrow-login-visible");
            return;
        }
        clickFX(popup.okButton());
        if (waitFor(() -> ui(() -> !popup.root().isVisible()), 5000)) {
            e2eMarker("popup-ok-closed");
        }
        clickFX(loginPanel.cancelHome());
        if (waitFor(() -> ui(() -> panelVisible("settings")), 8000)) {
            e2eMarker("addrow-cancelled " + storedAcc());
        } else {
            e2eMarker("FAIL addrow-cancelled");
            return;
        }

        clickFX(settingsPanel.navLabelById("save"));
        if (!waitFor(() -> ui(() -> panelVisible("home")), 8000)) {
            e2eMarker("FAIL back-home");
            return;
        }
        e2eMarker("back-home " + storedAcc());
        clickFX(homePanel.instanceSelectControl());
        if (!waitFor(() -> ui(() -> homePanel.instancePopup().isVisible()), 5000)) {
            e2eMarker("FAIL instance-popup");
            return;
        }
        int instRows = ui(() -> homePanel.instancesList().getChildren().size());
        e2eMarker("instance-popup " + instRows);
        if (instRows >= 1) {
            // rows filtradas por whitelist: puede haber una sola fila
            int idx = instRows >= 2 ? 1 : 0;
            clickFX(ui(() -> homePanel.instancesList().getChildren().get(idx)));
            waitFor(() -> ui(() -> !homePanel.instancePopup().isVisible()), 4000);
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
        shotWin("VoxeliteLauncher", "11-play.png");
        if (waitFor(() -> "running".equals(ctx.consoleUi.phase()), 180000)) {
            e2eMarker("game-running");
            e2eMarker("close-game-window");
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
        e2eMarker("r2-player " + ui(() -> homePanel.playerHeadName().getText()));
        e2eMarker("r2-instance " + ui(() -> homePanel.instanceSelectLabel().getText()));
        e2eMarker("r2-maxfiles " + ui(() -> settingsPanel.maxFilesInput().getText()));
        e2eMarker("r2-console-active " + ui(() ->
            settingsPanel.consoleWindowBtn().getStyleClass().contains("active-console")));
        e2eMarker("r2-accounts " + ui(() -> settingsPanel.accountsList().getChildren().size()));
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
