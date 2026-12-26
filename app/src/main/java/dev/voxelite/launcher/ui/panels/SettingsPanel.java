package dev.voxelite.launcher.ui.panels;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.sun.management.OperatingSystemMXBean;

import javafx.animation.PauseTransition;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Slider;
import javafx.scene.control.TextField;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.util.Duration;

import dev.voxelite.launcher.LauncherApp;
import dev.voxelite.launcher.core.config.RemoteConfig.InstanceEntry;
import dev.voxelite.launcher.state.LauncherContext;
import dev.voxelite.launcher.ui.AppShell;
import dev.voxelite.launcher.ui.Fonts;
import dev.voxelite.launcher.ui.ImageUtil;
import dev.voxelite.launcher.ui.Motion;
import dev.voxelite.launcher.update.UpdateChecker;

import static dev.voxelite.launcher.ui.panels.JsonUtil.doubleOrNull;
import static dev.voxelite.launcher.ui.panels.JsonUtil.ensureObj;
import static dev.voxelite.launcher.ui.panels.JsonUtil.intOrNull;
import static dev.voxelite.launcher.ui.panels.JsonUtil.obj;
import static dev.voxelite.launcher.ui.panels.JsonUtil.str;

/**
 * Settings en ventana propia (PLAN-SETTINGS S.1/S.2, T4.7/T4.8): el panel sale
 * de `panelRoots` y vive en un `DialogWindow` ("Configuración", no modal), con
 * el layout del `PageDialog` de PrismLauncher adaptado al estilo solid-dark de
 * Voxelite: sidebar izquierda (fila icono + label, activa con acento verde) +
 * header con el nombre de la página + páginas apiladas (visible/managed) con sus
 * group boxes; la ventana es de tamaño FIJO — el scroll de la página absorbe
 * el excedente de la más alta.
 * Cuentas/Launcher/Java/Créditos conservan el contenido y la semántica de
 * escritura (commit-on-blur/Enter, slider en release, worker `ctx.exec`).
 *
 * Desviaciones de port documentadas: (1) sin footer OK/Cancel — los cambios
 * siguen escribiendo al `.vdb` en vivo (Prism bufferiza hasta OK; nuestra
 * semántica ya está testeada y bufferizar arriesga perder cambios si el proceso
 * muere); (2) el `alert()` del original se muestra con el popup del shell
 * (texto reescrito corto, 2026-12-23) porque JavaFX no tiene alert nativo.
 */
public final class SettingsPanel implements Panel {

    private Button accountItem;
    private Button launcherItem;
    private Button javaItem;
    private Button creditsItem;
    private Button[] navItems;

    private Label pageTitle;
    private VBox accountPage;
    private VBox launcherPage;
    private VBox javaPage;
    private VBox creditsPage;
    private VBox[] pages;

    /* Lista de cuentas como filas verticales (rediseño 2026-12-23, layout del
       AccountListPage de Prism: lista + barra de acciones). */
    private VBox accountsList;
    /* Gestión de cuentas (2026-12-23): fuera el addRow único → dos accesos
       (Microsoft / offline con field del nombre inline) + "Quitar selección"
       (= No Default de Prism: el launcher sigue sin cuenta hasta loguearse). */
    private Button msAccountBtn;
    private Button offlineAccountBtn;
    private Button clearSelectionBtn;
    private TextField offlineNameField;
    private Button offlineCreateBtn;
    private Button offlineCancelBtn;
    private HBox offlineRow;

    private TextField maxFilesInput;
    private Label maxFilesReset;
    private Label consoleHiddenBtn;
    private Label consoleWindowBtn;
    private Label rpcOnBtn;
    private Label rpcOffBtn;
    private ComboBox<String> resolutionCombo;
    private Label sizeReset;
    private Label closeLauncherBtn;
    private Label closeNoneBtn;
    private Label closeAllBtn;

    private Label totalRamLabel;
    private Label freeRamLabel;
    private Slider memorySlider;
    private Label sliderMaxLabel;
    private Label javaPathTxt;
    private TextField javaPathInput;
    private Label javaPathSet;
    private Label javaPathReset;
    private TextField javaArgsInput;
    private String lastJavaArgs;
    private TextField javaEnvInput;
    private String lastJavaEnv;

    private VBox creditsList;

    private LauncherContext ctx;
    private AppShell shell;

    private boolean programmatic;
    private boolean ramReady;
    private double minAttr;
    private double maxAttr;
    // V4: commit del slider de RAM una vez por drag (en el release), no por tick
    private boolean ramDragging;
    // V5: último valor commiteado de cada input (el original usa el evento
    // 'change' = blur/Enter con dedupe del navegador; acá se replica a mano)
    private String lastMaxFiles;

    // Accesorios para el harness E2E (Verificación Fase 4)
    /** Fila del sidebar por id (Button): el harness/test clickea y selecciona. */
    public Node navItemById(String id) {
        switch (id) {
            case "account":
                return accountItem;
            case "launcher":
                return launcherItem;
            case "java":
                return javaItem;
            case "credits":
                return creditsItem;
            default:
                return null;
        }
    }

    public boolean pageVisible(String id) {
        String want = id + "-page";
        for (VBox page : pages) {
            if (want.equals(page.getId())) {
                return page.isVisible();
            }
        }
        return false;
    }

    public Button offlineAccountButton() {
        return offlineAccountBtn;
    }

    public TextField offlineNameField() {
        return offlineNameField;
    }

    public boolean offlineRowVisible() {
        return offlineRow.isVisible();
    }

    public Button offlineCancelButton() {
        return offlineCancelBtn;
    }

    public VBox accountsList() {
        return accountsList;
    }

    public TextField maxFilesInput() {
        return maxFilesInput;
    }

    public Label consoleWindowBtn() {
        return consoleWindowBtn;
    }

    public Label consoleHiddenButton() {
        return consoleHiddenBtn;
    }

    @Override
    public String id() {
        return "settings";
    }


    @Override
    public StackPane build() {
        StackPane root = new StackPane();
        root.getStyleClass().add("settings-window-root");

        // ---- sidebar (PageDialog de Prism): filas icono + label ----
        accountItem = navItem("account", "user", "Cuentas");
        launcherItem = navItem("launcher", "sliders", "Launcher");
        javaItem = navItem("java", "coffee", "Java");
        creditsItem = navItem("credits", "heart", "Acerca de");
        navItems = new Button[] { launcherItem, accountItem, javaItem, creditsItem };
        VBox navBox = new VBox(4, navItems);
        navBox.getStyleClass().add("settings-nav-box");
        VBox sidebar = new VBox(navBox);
        sidebar.getStyleClass().add("settings-nav");

        // ---- columna derecha: header de página + páginas apiladas ----
        pageTitle = new Label("Launcher");
        pageTitle.getStyleClass().add("settings-page-title");

        accountPage = buildAccountPage();
        launcherPage = buildLauncherPage();
        javaPage = buildJavaPage();
        creditsPage = buildCreditsPage();
        pages = new VBox[] { accountPage, launcherPage, javaPage, creditsPage };

        StackPane pagesStack = new StackPane(pages);
        ScrollPane scroll = new ScrollPane(pagesStack);
        scroll.setFitToWidth(true);
        scroll.setPannable(false);
        /* Ventana de tamaño FIJO: el scroll llena el alto disponible y absorbe
           el excedente de la página más alta (Launcher, ~850 de contenido). */
        scroll.getStyleClass().add("settings-scroll");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        VBox content = new VBox(14, pageTitle, scroll);
        content.getStyleClass().add("settings-content");

        HBox body = new HBox(sidebar, content);
        body.getStyleClass().add("settings-body");
        HBox.setHgrow(content, Priority.ALWAYS);
        root.getChildren().add(body);
        return root;
    }

    @Override
    public void attach(LauncherContext ctx, AppShell shell) {
        this.ctx = ctx;
        this.shell = shell;

        shell.setAccountsList(accountsList);
        shell.setAccountDeleteHandler(this::deleteAccount);
        shell.setAccountSelectHandler(this::selectAccount);

        wireAccounts();
        wireLauncher();
        wireJava();
        wireCredits();

        // V2: el init leía/escribe la DB (.vdb completo) en el hilo FX. Ahora
        // corre en el worker y los setText/setStyleClass se marshallan a FX.
        this.minAttr = memorySlider.getMin();
        this.maxAttr = memorySlider.getMax();
        ctx.exec(() -> {
            try {
                JsonObject configClient = ctx.readConfigClient();
                initRam(configClient);
                initJavaPath(configClient);
                initLauncherSettings(configClient);
            } catch (Exception e) {
                ctx.launcherLog.error("settings init: " + e.getMessage());
            }
        });
    }

    /** Selecciona la página del sidebar (bubble de perfil → "account"). */
    public void selectPage(String id) {
        ctx.runLater(() -> applyPage(id));
    }

    private void applyPage(String id) {
        for (Button item : navItems) {
            item.getStyleClass().remove("active");
            if (item.getId().equals(id)) {
                item.getStyleClass().add("active");
            }
        }
        for (VBox page : pages) {
            boolean active = page.getId().equals(id + "-page");
            page.setVisible(active);
            page.setManaged(active);
        }
        pageTitle.setText(pageTitleOf(id));
    }

    private static String pageTitleOf(String id) {
        switch (id) {
            case "launcher":
                return "Launcher";
            case "java":
                return "Java";
            case "credits":
                return "Acerca de esta app";
            default:
                return "Cuentas";
        }
    }

    // ---------------------------------------------------------------- cuentas

    private VBox buildAccountPage() {
        VBox page = new VBox(14);
        page.setId("account-page");
        page.getStyleClass().add("settings-page");
        /* Lista de filas de ancho completo (Prism: list view). El scroll de la
           página absorbe el excedente cuando hay muchas cuentas. */
        accountsList = new VBox(10);
        accountsList.getStyleClass().add("accounts-list");

        msAccountBtn = styleButton(new Button("Iniciar con Microsoft"), true);
        offlineAccountBtn = styleButton(new Button("Cuenta offline"), true);
        clearSelectionBtn = styleButton(new Button("Quitar selección"), false);
        HBox actionRow = new HBox(10, msAccountBtn, offlineAccountBtn, clearSelectionBtn);
        actionRow.getStyleClass().add("account-actions");
        actionRow.setAlignment(Pos.CENTER_LEFT);
        offlineNameField = new TextField();
        offlineNameField.setPromptText("Nombre de la cuenta");
        HBox.setHgrow(offlineNameField, Priority.ALWAYS);
        offlineCreateBtn = styleButton(new Button("Crear"), true);
        offlineCancelBtn = styleButton(new Button("Cancelar"), false);
        offlineRow = new HBox(10, offlineNameField, offlineCreateBtn, offlineCancelBtn);
        offlineRow.getStyleClass().add("account-offline-row");
        offlineRow.setAlignment(Pos.CENTER_LEFT);
        offlineRow.setVisible(false);
        offlineRow.setManaged(false);
        page.getChildren().addAll(accountsList, actionRow, offlineRow);
        return page;
    }

    private void wireAccounts() {
        msAccountBtn.setOnAction(e -> shell.loginMicrosoft());
        offlineAccountBtn.setOnAction(e -> toggleOfflineRow(!offlineRow.isVisible()));
        offlineCreateBtn.setOnAction(e -> {
            String name = offlineNameField.getText() == null ? "" : offlineNameField.getText().trim();
            offlineNameField.clear();
            toggleOfflineRow(false);
            shell.createOfflineAccount(name);
        });
        offlineCancelBtn.setOnAction(e -> {
            offlineNameField.clear();
            toggleOfflineRow(false);
        });
        clearSelectionBtn.setOnAction(e -> clearAccountSelection());
    }

    /**
     * "Quitar selección" (= No Default de Prism): la cuenta deja de ser la
     * predeterminada — `account_selected` queda null, el bubble pasa a Offline
     * y las filas pierden el borde/chip. El launcher sigue normal sin cuenta
     * hasta que se elija otra o se intente iniciar una instancia (gate → Cuentas).
     */
    private void clearAccountSelection() {
        ctx.exec(() -> {
            try {
                JsonObject configClient = ctx.readConfigClient();
                configClient.add("account_selected", JsonNull.INSTANCE);
                ctx.updateConfigClient(configClient);
                ctx.runLater(shell::showOfflineBubble);
            } catch (Exception e) {
                ctx.launcherLog.error("clearAccountSelection: " + e.getMessage());
            }
        });
    }

    private void toggleOfflineRow(boolean visible) {
        offlineRow.setVisible(visible);
        offlineRow.setManaged(visible);
    }

    /** Click de fila de cuenta: popup, readData, `setInstance`, select y `account_selected`. */
    private void selectAccount(JsonObject data) {
        shell.popupOpen("Cuentas", "Cambiando de cuenta...", "var(--color)", false, false, false);
        ctx.exec(() -> {
            try {
                int id = data.get("ID").getAsInt();
                JsonObject accountData = ctx.db.readData("accounts", id).orElse(null);
                if (accountData == null) {
                    ctx.runLater(shell::popupClose);
                    return;
                }
                JsonObject configClient = ctx.readConfigClient();
                setInstance(configClient, str(accountData, "name"));
                shell.accountSelect(accountData);
                configClient.addProperty("account_selected", id);
                ctx.updateConfigClient(configClient);
                ctx.runLater(shell::popupClose);
            } catch (Exception e) {
                ctx.launcherLog.error("selectAccount: " + e.getMessage());
                ctx.runLater(shell::popupClose);
            }
        });
    }

    /** `delete-profile`: deleteData, quitar fila, y si era la seleccionada re-seleccionar la primera. */
    private void deleteAccount(int id, Node row) {
        shell.popupOpen("Cuentas", "Eliminando cuenta...", "var(--color)", false, false, false);
        ctx.exec(() -> {
            try {
                ctx.db.deleteData("accounts", id);
                ctx.runLater(() -> accountsList.getChildren().remove(row));
                JsonObject configClient = ctx.readConfigClient();
                List<JsonObject> remaining = ctx.db.readAllData("accounts");
                Integer selected = intOrNull(configClient, "account_selected");
                /* la seleccion queda invalida si se borro la activa o ya no existe */
                boolean selectedGone = selected == null || selected == id;
                for (JsonObject r : remaining) {
                    if (selected != null && r.get("ID").getAsInt() == selected) {
                        selectedGone = false;
                    }
                }
                if (!selectedGone) {
                    ctx.runLater(shell::popupClose);
                    return;
                }
                if (!remaining.isEmpty()) {
                    /* queda otra cuenta: se selecciona la primera (sin popup de login) */
                    JsonObject first = remaining.get(0);
                    configClient.addProperty("account_selected", first.get("ID").getAsInt());
                    ctx.updateConfigClient(configClient);
                    shell.accountSelect(first);
                    setInstance(configClient, str(first, "name"));
                } else {
                    /* no queda ninguna: el launcher sigue normal sin cuenta
                       (bubble offline) hasta que se intente iniciar una instancia */
                    configClient.add("account_selected", JsonNull.INSTANCE);
                    ctx.updateConfigClient(configClient);
                    shell.showOfflineBubble();
                }
                ctx.runLater(shell::popupClose);
            } catch (Exception e) {
                ctx.launcherLog.error("deleteAccount: " + e.getMessage());
                ctx.runLater(shell::popupClose);
            }
        });
    }

    /** `setInstance(auth)`: re-check de whitelist del `instance_selct` y presence. */
    private void setInstance(JsonObject configClient, String accountName) {
        try {
            List<InstanceEntry> instances = ctx.remote.getInstanceList();
            String instanceSelect = str(configClient, "instance_selct");
            for (InstanceEntry instance : instances) {
                if (Boolean.TRUE.equals(instance.whitelistActive())) {
                    boolean allowed = instance.whitelist() != null && instance.whitelist().contains(accountName);
                    if (!allowed && instance.name() != null && instance.name().equals(instanceSelect)) {
                        InstanceEntry next = LoginPanel.firstNonWhitelist(instances);
                        if (next != null) {
                            configClient.addProperty("instance_selct", next.name());
                            shell.setStatusTarget(next.name());
                            shell.setStatus(AppShell.statusJson(next), next.name());
                        }
                    }
                }
            }
            ctx.presence.setInstanceName(str(configClient, "instance_selct"));
        } catch (Exception e) {
            ctx.launcherLog.error("setInstance: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- launcher

    private VBox buildLauncherPage() {
        VBox page = new VBox(12);
        page.setId("launcher-page");
        page.getStyleClass().add("settings-page");

        maxFilesInput = new TextField();
        maxFilesInput.getStyleClass().add("max-files");
        maxFilesInput.getStyleClass().add("input-max-files");
        maxFilesReset = new Label("Por defecto");
        maxFilesReset.getStyleClass().addAll("max-files-btn", "reset", "settings-btn");
        consoleHiddenBtn = new Label("Ocultar");
        consoleHiddenBtn.getStyleClass().addAll("console-btn", "settings-btn");
        consoleWindowBtn = new Label("Mostrar en ventana");
        consoleWindowBtn.getStyleClass().addAll("console-btn", "settings-btn");
        rpcOnBtn = new Label("Activar");
        rpcOnBtn.getStyleClass().addAll("rpc-btn", "settings-btn");
        rpcOffBtn = new Label("Desactivar");
        rpcOffBtn.getStyleClass().addAll("rpc-btn", "settings-btn");
        /* Dropdown de resoluciones compatibles (2026-12-23): fuera el field
           libre que aceptaba cualquier par (y valores raros). */
        resolutionCombo = new ComboBox<>();
        resolutionCombo.getStyleClass().add("dark-combo");
        resolutionCombo.getItems().addAll("1280 x 720", "1600 x 900", "1920 x 1080", "2560 x 1440");
        resolutionCombo.setPrefWidth(200);
        sizeReset = new Label("Por defecto");
        sizeReset.getStyleClass().addAll("size-btn", "reset", "settings-btn");
        /* textos cortos (2026-12-23): los literales largos se truncaban en la
           fila de tres opciones; el group box ya explica el contexto. */
        closeLauncherBtn = new Label("Cerrar al iniciar");
        closeLauncherBtn.getStyleClass().addAll("close-btn", "close-launcher", "settings-btn");
        closeNoneBtn = new Label("Mantener abierto");
        closeNoneBtn.getStyleClass().addAll("close-btn", "close-none", "settings-btn");
        closeAllBtn = new Label("Cerrar con el launcher");
        closeAllBtn.getStyleClass().addAll("close-btn", "close-all", "settings-btn");

        // filas de opción estiradas (original flex 1 1 0)
        for (Label b : new Label[] { consoleHiddenBtn, consoleWindowBtn, rpcOnBtn, rpcOffBtn,
            closeLauncherBtn, closeNoneBtn, closeAllBtn }) {
            HBox.setHgrow(b, Priority.ALWAYS);
        }

        page.getChildren().addAll(
            groupTitle("Descargas simultáneas"),
            settingsBox(settingText("Cuántos archivos baja a la vez. Valores altos aceleran descargas grandes, pero pueden saturar tu conexión."),
                row(maxFilesInput, maxFilesReset)),
            groupTitle("Consola del juego"),
            settingsBox(settingText("Mostrá la consola en ventana para ver logs y progreso, u ocultala del todo."),
                row(consoleHiddenBtn, consoleWindowBtn)),
            groupTitle("Discord Rich Presence"),
            settingsBox(settingText("Compartí tu estado en Discord mientras jugás. Apagalo si preferís privacidad."),
                row(rpcOnBtn, rpcOffBtn)),
            groupTitle("Resolución del juego"),
            settingsBox(settingText("Elegí una resolución compatible; 1280 x 720 es un buen punto de partida."),
                row(resolutionCombo, sizeReset)),
            groupTitle("Launcher durante el juego"),
            settingsBox(settingText("Qué hacer con el launcher cuando el juego ya está en marcha."),
                row(closeLauncherBtn, closeNoneBtn, closeAllBtn)));
        return page;
    }

    private void wireLauncher() {
        // V5: el original commitea con el evento 'change' del DOM (blur/Enter),
        // no por tecla — commitear por tecla escribe estados intermedios
        // inválidos y un write completo del .vdb por cada carácter.
        commitOnEdit(maxFilesInput, () -> lastMaxFiles, this::commitMaxFiles);
        maxFilesReset.setOnMouseClicked(e -> {
            programmatic = true;
            maxFilesInput.setText("5");
            programmatic = false;
            lastMaxFiles = "5";
            writeLauncherField("download_multi", 5);
        });

        consoleHiddenBtn.setOnMouseClicked(e -> setConsoleMode("hidden"));
        consoleWindowBtn.setOnMouseClicked(e -> setConsoleMode("window"));
        rpcOnBtn.setOnMouseClicked(e -> setRpc(true));
        rpcOffBtn.setOnMouseClicked(e -> setRpc(false));
        closeLauncherBtn.setOnMouseClicked(e -> setCloseLauncher("close-launcher"));
        closeNoneBtn.setOnMouseClicked(e -> setCloseLauncher("close-none"));
        closeAllBtn.setOnMouseClicked(e -> setCloseLauncher("close-all"));

        resolutionCombo.valueProperty().addListener((obs, o, n) -> {
            if (programmatic || n == null) {
                return;
            }
            String[] wh = n.split(" x ");
            if (wh.length == 2) {
                commitScreenSize(wh[0], wh[1]);
            }
        });
        sizeReset.setOnMouseClicked(e -> {
            commitScreenSize("1280", "720");
            ctx.runLater(() -> {
                programmatic = true;
                selectResolution("1280 x 720");
                programmatic = false;
            });
        });
    }

    /** V2: corre en el worker — el UI va por runLater. */
    private void initLauncherSettings(JsonObject configClient) {
        JsonObject lc = obj(configClient, "launcher_config");
        Integer downloadMulti = lc != null ? intOrNull(lc, "download_multi") : null;
        JsonObject gc = obj(obj(configClient, "game_config"), "screen_size");
        // V6: fallback 1920x1080 = paridad con el original (settings.js:267-270).
        // El seed (LauncherContext) y el reset de esta misma clase siguen en
        // 1280/720 — decisión del usuario.
        String width = gc != null && gc.has("width") && !gc.get("width").isJsonNull()
            ? gc.get("width").getAsString() : "1920";
        String height = gc != null && gc.has("height") && !gc.get("height").isJsonNull()
            ? gc.get("height").getAsString() : "1080";
        String maxFiles = String.valueOf(downloadMulti != null ? downloadMulti : 5);

        String consoleMode = lc != null ? str(lc, "consoleMode") : null;
        boolean rpcEnabled = lc == null || !lc.has("discordPresenceEnabled")
            || lc.get("discordPresenceEnabled").getAsBoolean();
        String closeLauncher = lc != null && str(lc, "closeLauncher") != null
            ? str(lc, "closeLauncher") : "close-launcher";

        ctx.runLater(() -> {
            programmatic = true;
            maxFilesInput.setText(maxFiles);
            selectResolution(width + " x " + height);
            programmatic = false;
            // V5: baseline del dedupe de 'change' (blur/Enter)
            lastMaxFiles = maxFiles;

            if ("window".equals(consoleMode)) {
                consoleWindowBtn.getStyleClass().add("active-console");
            } else {
                consoleHiddenBtn.getStyleClass().add("active-console");
            }
            (rpcEnabled ? rpcOnBtn : rpcOffBtn).getStyleClass().add("active-console");

            Region active = "close-none".equals(closeLauncher) ? closeNoneBtn
                : "close-all".equals(closeLauncher) ? closeAllBtn : closeLauncherBtn;
            active.getStyleClass().add("active-close");
        });
    }

    private void setConsoleMode(String mode) {
        ctx.exec(() -> {
            try {
                JsonObject cc = ctx.readConfigClient();
                JsonObject lc = ensureObj(cc, "launcher_config");
                if (mode.equals(str(lc, "consoleMode"))) {
                    return;
                }
                lc.addProperty("consoleMode", mode);
                ctx.updateConfigClient(cc);
                ctx.runLater(() -> {
                    consoleHiddenBtn.getStyleClass().remove("active-console");
                    consoleWindowBtn.getStyleClass().remove("active-console");
                    (mode.equals("window") ? consoleWindowBtn : consoleHiddenBtn)
                        .getStyleClass().add("active-console");
                    if ("window".equals(mode)) {
                        ctx.consoleWindow.open(true, new LinkedHashMap<>());
                    } else {
                        ctx.consoleWindow.closeWindow();
                    }
                });
            } catch (IOException e) {
                ctx.launcherLog.error("consoleMode: " + e.getMessage());
            }
        });
    }

    private void setRpc(boolean on) {
        ctx.exec(() -> {
            try {
                JsonObject cc = ctx.readConfigClient();
                JsonObject lc = ensureObj(cc, "launcher_config");
                boolean current = !lc.has("discordPresenceEnabled")
                    || lc.get("discordPresenceEnabled").getAsBoolean();
                if (current == on) {
                    return;
                }
                lc.addProperty("discordPresenceEnabled", on);
                ctx.updateConfigClient(cc);
                ctx.presence.setEnabled(on);
                ctx.runLater(() -> {
                    rpcOnBtn.getStyleClass().remove("active-console");
                    rpcOffBtn.getStyleClass().remove("active-console");
                    (on ? rpcOnBtn : rpcOffBtn).getStyleClass().add("active-console");
                });
            } catch (IOException e) {
                ctx.launcherLog.error("rpc: " + e.getMessage());
            }
        });
    }

    private void setCloseLauncher(String mode) {
        ctx.exec(() -> {
            try {
                JsonObject cc = ctx.readConfigClient();
                JsonObject lc = ensureObj(cc, "launcher_config");
                if (mode.equals(str(lc, "closeLauncher"))) {
                    return;
                }
                lc.addProperty("closeLauncher", mode);
                ctx.updateConfigClient(cc);
                ctx.runLater(() -> {
                    closeLauncherBtn.getStyleClass().remove("active-close");
                    closeNoneBtn.getStyleClass().remove("active-close");
                    closeAllBtn.getStyleClass().remove("active-close");
                    Region active = "close-none".equals(mode) ? closeNoneBtn
                        : "close-all".equals(mode) ? closeAllBtn : closeLauncherBtn;
                    active.getStyleClass().add("active-close");
                });
            } catch (IOException e) {
                ctx.launcherLog.error("closeLauncher: " + e.getMessage());
            }
        });
    }

    private void writeLauncherField(String key, String value) {
        ctx.exec(() -> {
            try {
                JsonObject cc = ctx.readConfigClient();
                ensureObj(cc, "launcher_config").addProperty(key, value);
                ctx.updateConfigClient(cc);
            } catch (IOException e) {
                ctx.launcherLog.error("launcher_config: " + e.getMessage());
            }
        });
    }

    private void writeLauncherField(String key, int value) {
        ctx.exec(() -> {
            try {
                JsonObject cc = ctx.readConfigClient();
                ensureObj(cc, "launcher_config").addProperty(key, value);
                ctx.updateConfigClient(cc);
            } catch (IOException e) {
                ctx.launcherLog.error("launcher_config: " + e.getMessage());
            }
        });
    }

    /** screen_size del esquema compartido (strings width/height), un solo write. */
    private void commitScreenSize(String width, String height) {
        ctx.exec(() -> {
            try {
                JsonObject cc = ctx.readConfigClient();
                JsonObject screen = new JsonObject();
                screen.addProperty("width", width);
                screen.addProperty("height", height);
                ensureObj(cc, "game_config").add("screen_size", screen);
                ctx.updateConfigClient(cc);
            } catch (IOException e) {
                ctx.launcherLog.error("screen_size: " + e.getMessage());
            }
        });
    }

    /** Selecciona un label "W x H" en el combo; lo agrega si no está en la lista. */
    private void selectResolution(String label) {
        if (!resolutionCombo.getItems().contains(label)) {
            resolutionCombo.getItems().add(0, label);
        }
        resolutionCombo.getSelectionModel().select(label);
    }

    /**
     * V5: replica del evento 'change' del DOM — commit en blur o Enter, con
     * dedupe contra el último valor commiteado (el navegador no re-dispara
     * 'change' si el valor no cambió desde el último evento).
     */
    private void commitOnEdit(TextField input, Supplier<String> last, Consumer<String> commit) {
        Runnable doCommit = () -> {
            if (programmatic) {
                return;
            }
            String now = input.getText();
            if (now.equals(last.get())) {
                return;
            }
            commit.accept(now);
        };
        input.setOnAction(e -> doCommit.run());
        input.focusedProperty().addListener((obs, wasFocused, isFocused) -> {
            if (!isFocused) {
                doCommit.run();
            }
        });
    }

    private void commitMaxFiles(String value) {
        lastMaxFiles = value;
        writeLauncherField("download_multi", value);
    }


    // ---------------------------------------------------------------- java

    private VBox buildJavaPage() {
        VBox page = new VBox(12);
        page.setId("java-page");
        page.getStyleClass().add("settings-page");

        totalRamLabel = new Label("0");
        totalRamLabel.getStyleClass().add("total-ram");
        freeRamLabel = new Label("0");
        freeRamLabel.getStyleClass().add("free-ram");
        memorySlider = new Slider(0.5, 8.0, 2.0);
        memorySlider.getStyleClass().add("memory-slider");
        sliderMaxLabel = new Label("2 GB");
        sliderMaxLabel.getStyleClass().add("slider-touch-right");

        javaPathTxt = new Label("");
        javaPathTxt.getStyleClass().add("java-path-txt");
        javaPathInput = new TextField();
        javaPathInput.getStyleClass().add("java-path-input-text");
        javaPathInput.setDisable(true);
        javaPathSet = new Label("Abrir");
        javaPathSet.getStyleClass().addAll("java-path-btn", "settings-btn");
        javaPathReset = new Label("Por defecto");
        javaPathReset.getStyleClass().addAll("java-path-btn", "reset", "settings-btn");
        javaArgsInput = new TextField();
        javaArgsInput.getStyleClass().add("input-java-args");
        HBox.setHgrow(javaArgsInput, Priority.ALWAYS);
        javaEnvInput = new TextField();
        javaEnvInput.getStyleClass().add("input-java-env");
        HBox.setHgrow(javaEnvInput, Priority.ALWAYS);

        // .ram-info-block del original: bloque con las dos líneas de RAM
        VBox ramInfo = new VBox(2,
            new HBox(4, new Label("Total:"), totalRamLabel),
            new HBox(4, new Label("Disponible:"), freeRamLabel));
        ramInfo.getStyleClass().add("ram-info-block");
        page.getChildren().addAll(
            groupTitle("Memoria RAM"),
            settingsBox(settingText("RAM que usa el juego. ModPacks grandes piden más; evitá superar el 65% disponible."),
                row(memorySlider, sliderMaxLabel), ramInfo),
            groupTitle("Java runtime"),
            settingsBox(settingText("El launcher instala y actualiza Java por vos."),
                javaPathTxt,
                settingText("O elegí una instalación manual."),
                javaPathInput,
                row(javaPathSet, javaPathReset)),
            groupTitle("Argumentos JVM"),
            settingsBox(settingText("Arguments extra que el launcher pasa al JVM del juego, separados por espacios."),
                row(javaArgsInput)),
            groupTitle("Variables de entorno"),
            settingsBox(settingText("Pares KEY=VALUE que el launcher exporta al proceso del juego, separados por espacios."),
                row(javaEnvInput)));
        return page;
    }

    private void wireJava() {
        // V4: durante el drag el label se actualiza en vivo pero el .vdb se
        // re-escribe UNA vez por drag (en el release), no por cada tick de
        // valueProperty (tormenta de I/O + carrera last-writer-wins). Un
        // cambio sin drag (teclado) commitea directo — el slider original no
        // tenía teclado, acá se conserva la integridad del dato.
        memorySlider.valueProperty().addListener((obs, o, n) -> {
            double v = Math.max(minAttr, Math.min(n.doubleValue(), maxAttr));
            programmatic = true;
            memorySlider.setValue(v);
            programmatic = false;
            sliderMaxLabel.setText(fmtGb(v) + " GB");
            if (!ramReady) {
                return;
            }
            if (!ramDragging) {
                commitRam(round1(v));
            }
        });
        memorySlider.setOnMousePressed(e -> ramDragging = true);
        memorySlider.setOnMouseReleased(e -> {
            ramDragging = false;
            if (ramReady) {
                commitRam(round1(Math.max(minAttr, Math.min(memorySlider.getValue(), maxAttr))));
            }
        });

        commitOnEdit(javaArgsInput, () -> lastJavaArgs, this::commitJavaArgs);
        commitOnEdit(javaEnvInput, () -> lastJavaEnv, this::commitJavaEnv);

        javaPathSet.setOnMouseClicked(e -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Java runtime");
            File dir = new File(ctx.runtimePath());
            if (dir.isDirectory()) {
                chooser.setInitialDirectory(dir);
            }
            File f = chooser.showOpenDialog(shell.stage());
            if (f == null) {
                return;
            }
            String path = f.getAbsolutePath().replace('\\', '/');
            String check = path.replace(".exe", "");
            if (check.endsWith("java") || check.endsWith("javaw")) {
                ctx.exec(() -> {
                    try {
                        JsonObject cc = ctx.readConfigClient();
                        ensureObj(cc, "java_config").addProperty("java_path", path);
                        ctx.updateConfigClient(cc);
                        ctx.runLater(() -> {
                            programmatic = true;
                            javaPathInput.setText(path);
                            programmatic = false;
                        });
                    } catch (IOException e2) {
                        ctx.launcherLog.error("java_path: " + e2.getMessage());
                    }
                });
            } else {
                // Desviación: alert() del original → popup del shell, texto corto.
                shell.popupOpen("Error", "El archivo debe llamarse java o javaw", "red", true, true, false);
            }
        });

        javaPathReset.setOnMouseClicked(e -> {
            ctx.exec(() -> {
                try {
                    JsonObject cc = ctx.readConfigClient();
                    ensureObj(cc, "java_config").add("java_path", JsonNull.INSTANCE);
                    ctx.updateConfigClient(cc);
                    ctx.runLater(() -> {
                        programmatic = true;
                        javaPathInput.setText("Automático (recomendado)");
                        programmatic = false;
                    });
                } catch (IOException e2) {
                    ctx.launcherLog.error("java_path reset: " + e2.getMessage());
                }
            });
        });
    }

    /** V4: commit del valor del slider de RAM (worker; .vdb completo). */
    private void commitRam(double v) {
        ctx.exec(() -> {
            try {
                JsonObject cc = ctx.readConfigClient();
                JsonObject mem = ensureObj(ensureObj(cc, "java_config"), "java_memory");
                mem.addProperty("min", v);
                mem.addProperty("max", v);
                ctx.updateConfigClient(cc);
            } catch (IOException e) {
                ctx.launcherLog.error("java_memory: " + e.getMessage());
            }
        });
    }

    /** V2: corre en el worker — la DB se toca acá y todo UI va por runLater. */
    private void initRam(JsonObject configClient) {
        OperatingSystemMXBean os = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        double totalMem = Math.floor(os.getTotalMemorySize() / (1024d * 1024 * 1024) * 10) / 10;
        double freeMem = Math.floor(os.getFreeMemorySize() / (1024d * 1024 * 1024) * 10) / 10;

        JsonObject jc = ensureObj(configClient, "java_config");
        JsonObject mem = obj(jc, "java_memory");
        Double storedMin = mem != null ? doubleOrNull(mem, "min") : null;
        Double storedMax = mem != null ? doubleOrNull(mem, "max") : null;
        double max = Math.max(minAttr, Math.floor(80 * totalMem / 100));
        double initial = storedMax != null ? storedMax : (storedMin != null ? storedMin : minAttr);
        initial = Math.max(minAttr, Math.min(initial, max));
        if (storedMin == null || storedMax == null || storedMin != initial || storedMax != initial) {
            JsonObject memObj = ensureObj(jc, "java_memory");
            memObj.addProperty("min", initial);
            memObj.addProperty("max", initial);
            try {
                ctx.updateConfigClient(configClient);
            } catch (IOException e) {
                ctx.launcherLog.error("java_memory: " + e.getMessage());
            }
        }
        double fTotalMem = totalMem;
        double fFreeMem = freeMem;
        double fMax = max;
        double fInitial = initial;
        ctx.runLater(() -> {
            totalRamLabel.setText(fmtGb(fTotalMem) + " GB");
            freeRamLabel.setText(fmtGb(fFreeMem) + " GB");
            maxAttr = fMax;
            memorySlider.setMax(fMax);
            programmatic = true;
            memorySlider.setValue(fInitial);
            programmatic = false;
            sliderMaxLabel.setText(fmtGb(fInitial) + " GB");
            ramReady = true;
        });
    }

    /** V2: corre en el worker — el UI va por runLater. */
    private void initJavaPath(JsonObject configClient) {
        String runtime = ctx.runtimePath();
        String javaPath = str(obj(configClient, "java_config"), "java_path");
        String javaArgs = str(obj(configClient, "java_config"), "java_args");
        String javaEnv = str(obj(configClient, "java_config"), "java_env");
        ctx.runLater(() -> {
            javaPathTxt.setText(runtime);
            programmatic = true;
            javaPathInput.setText(javaPath != null ? javaPath : "Automático (recomendado)");
            javaArgsInput.setText(javaArgs != null ? javaArgs : "");
            javaEnvInput.setText(javaEnv != null ? javaEnv : "");
            programmatic = false;
            lastJavaArgs = javaArgs != null ? javaArgs : "";
            lastJavaEnv = javaEnv != null ? javaEnv : "";
        });
    }

    private void commitJavaArgs(String value) {
        lastJavaArgs = value;
        ctx.exec(() -> {
            try {
                JsonObject cc = ctx.readConfigClient();
                ensureObj(cc, "java_config").addProperty("java_args", value);
                ctx.updateConfigClient(cc);
            } catch (IOException e) {
                ctx.launcherLog.error("java_args: " + e.getMessage());
            }
        });
    }

    private void commitJavaEnv(String value) {
        lastJavaEnv = value;
        ctx.exec(() -> {
            try {
                JsonObject cc = ctx.readConfigClient();
                ensureObj(cc, "java_config").addProperty("java_env", value);
                ctx.updateConfigClient(cc);
            } catch (IOException e) {
                ctx.launcherLog.error("java_env: " + e.getMessage());
            }
        });
    }

    /** Un decimal es suficiente para GB (el drag del slider deja float ruido). */
    private static String fmtGb(double value) {
        return new BigDecimal(value).setScale(1, RoundingMode.HALF_UP).toPlainString();
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10d;
    }

    // ---------------------------------------------------------------- créditos

    /** Página "Acerca de esta app" (rediseño 2026-12-23): hero de identidad
     *  (logo + nombre + versión + sitio) + group "Creado por" con las tarjetas. */
    private VBox buildCreditsPage() {
        VBox page = new VBox(12);
        page.setId("credits-page");
        page.getStyleClass().add("settings-page");

        creditsList = new VBox(12);
        creditsList.getStyleClass().add("credits-list");
        creditsList.getChildren().addAll(
            creditCard("github", "GitHub", "https://github.com/ImSanty", "Código del launcher", "@ImSanty"),
            creditCard("youtube", "YouTube", "https://www.youtube.com/ImSanty", "Videos y guías", "@ImSanty"),
            creditCard("discord", "Discord", "", "Soporte y comunidad", "Próximamente"));

        page.getChildren().addAll(
            aboutCard(),
            groupTitle("Creado por"),
            creditsList);
        return page;
    }

    /**
     * Hero de identidad: logo a sangre en el contenedor 56 (sin tile verde,
     * pedido usuario 2026-12-26), nombre + chip con la version real del build
     * (solid verde, mismo lenguaje que .section-count) y la meta de la build
     * en ejecución (canal, Java, SO, JavaFX si el módulo la expone). Sin
     * links: la tarjeta informa, no navega.
     */
    private HBox aboutCard() {
        ImageView logo = new ImageView(ImageUtil.defaultIcon());
        logo.setFitWidth(56);
        logo.setFitHeight(56);
        logo.setSmooth(true);
        StackPane tile = new StackPane(logo);
        tile.getStyleClass().add("about-tile");

        Label name = new Label("Voxelite Launcher");
        name.getStyleClass().add("about-name");
        Label version = new Label("v" + LauncherApp.buildVersion());
        version.getStyleClass().add("about-version");
        HBox nameRow = new HBox(10, name, version);
        nameRow.setAlignment(Pos.CENTER_LEFT);

        GridPane meta = new GridPane();
        meta.getStyleClass().add("about-meta");
        meta.setHgap(24);
        meta.setVgap(6);
        ColumnConstraints keyCol = new ColumnConstraints();
        keyCol.setMinWidth(56);
        meta.getColumnConstraints().add(keyCol);
        int r = 0;
        r = metaRow(meta, r, "Canal",
            UpdateChecker.isDev(LauncherApp.appVersion()) ? "Dev" : "Release");
        r = metaRow(meta, r, "Java", System.getProperty("java.version")
            + " · " + System.getProperty("java.vendor"));
        r = metaRow(meta, r, "SO", System.getProperty("os.name")
            + " · " + System.getProperty("os.arch"));
        String jfx = Region.class.getModule().isNamed()
            ? Region.class.getModule().getDescriptor().version()
                .map(v -> v.toString()).orElse(null)
            : null;
        if (jfx != null) {
            metaRow(meta, r, "JavaFX", jfx);
        }

        VBox info = new VBox(8, nameRow, meta);
        HBox.setHgrow(info, Priority.ALWAYS);
        updateButton = styleButton(new Button("Comprobar actualizaciones"), false);
        updateButton.setOnAction(e -> onUpdateButton());
        HBox card = new HBox(16, tile, info, updateButton);
        card.getStyleClass().add("about-card");
        card.setAlignment(Pos.CENTER_LEFT);
        return card;
    }

    private Button updateButton;
    /** Version hallada por el check manual; no-null deja el boton en estado
     *  "reiniciar para instalar" (primary verde) hasta que el usuario lo clickea. */
    private String updateFoundVersion;

    /** Estado del boton: con update pendiente, el click reinicia; si no, check. */
    private void onUpdateButton() {
        if (updateFoundVersion != null) {
            restartForUpdate();
            return;
        }
        checkUpdates();
    }

    /** Check manual (pedido usuario 2026-12-26): el mismo check no-fatal del
     *  splash, SIN popup (pedido usuario: el boton mismo es expresivo):
     *  "Comprobando..." → sin update "Sin actualizaciones" (vuelve a idle en
     *  2.5s); con update primary verde "Reiniciar para instalar vX", y el click
     *  reinicia el launcher (el splash al arrancar chequea e instala). */
    private void checkUpdates() {
        updateButton.setDisable(true);
        updateButton.setText("Comprobando...");
        ctx.exec(() -> {
            UpdateChecker.Info info = null;
            try {
                info = UpdateChecker.check(LauncherApp.appVersion());
            } catch (Exception e) {
                ctx.launcherLog.error("update manual: " + e.getMessage());
            }
            UpdateChecker.Info found = info;
            ctx.runLater(() -> {
                updateButton.setDisable(false);
                if (found != null) {
                    updateFoundVersion = found.version();
                    applyButtonStyle(updateButton, true);
                    updateButton.setText("Reiniciar para instalar v" + found.version());
                    return;
                }
                updateButton.setText("Sin actualizaciones");
                PauseTransition back = new PauseTransition(Duration.seconds(2.5));
                back.setOnFinished(e -> {
                    updateButton.setText("Comprobar actualizaciones");
                    applyButtonStyle(updateButton, false);
                });
                back.play();
            });
        });
    }

    /** Relanza el stub exe y sale: el splash al re-arrancar chequea e instala.
     *  En dev no hay stub (unreachable: el check devuelve null en dev). */
    private void restartForUpdate() {
        ctx.exec(() -> {
            String exe = UpdateChecker.launcherExe();
            try {
                new ProcessBuilder(exe).start();
            } catch (Exception e) {
                ctx.launcherLog.error("update: no se pudo relanzar el launcher (" + e.getMessage() + ")");
                return;
            }
            ctx.runLater(() -> System.exit(0));
        });
    }

    /** Accessor para el harness e2e (aboutshot). */
    public Button updateButton() {
        return updateButton;
    }

    /** Fila del meta-grid (key muted + valor); devuelve la fila siguiente. */
    private static int metaRow(GridPane grid, int row, String key, String value) {
        Label k = new Label(key);
        k.getStyleClass().add("about-key");
        Label v = new Label(value);
        v.getStyleClass().add("about-val");
        grid.add(k, 0, row);
        grid.add(v, 1, row);
        return row + 1;
    }

    private void wireCredits() {
        for (Node row : creditsList.getChildren()) {
            if (!(row.getUserData() instanceof String url) || url.isEmpty()) {
                continue; /* sin url (Discord "Próximamente") → no clickeable */
            }
            row.setOnMouseClicked(e -> shell.openExternal(url));
        }
    }

    // ---------------------------------------------------------------- builders

    /**
     * Botón de acción de la config: misma variante que los Label de las demás
     * páginas — primario verde con texto blanco (.max-files-btn et al.), ghost
     * surface + borde con texto blanco (.console-btn et al.). El cascade de
     * clases no pinta el background de los Button en este dialog (sondeado
     * 2026-12-23: getBackground() null) → geometría y color inline,
     * deterministas y con los mismos números que el CSS (.settings-btn).
     */
    private static Button styleButton(Button b, boolean primary) {
        b.getStyleClass().add("settings-btn");
        applyButtonStyle(b, primary);
        return b;
    }

    /** Solo el style inline (la clase settings-btn ya va en styleButton): el
     *  boton de update cambia de variante en runtime (ghost ↔ primary). */
    private static void applyButtonStyle(Button b, boolean primary) {
        b.setStyle((primary
            ? "-fx-background-color: #0dd166; -fx-text-fill: #f5f5f5;"
            : "-fx-background-color: -surface; -fx-text-fill: #f5f5f5;"
                + "-fx-border-color: -border; -fx-border-width: 1;")
            + "-fx-background-radius: 10; -fx-border-radius: 10;"
            + "-fx-font-size: 14px; -fx-font-weight: bold;"
            + "-fx-padding: 0 18; -fx-min-height: 38; -fx-cursor: hand;");
    }

    /** Fila del sidebar: icono SVG + label (fallback text-only si el SVG falla). */
    private Button navItem(String id, String icon, String text) {
        Button item = new Button(text);
        item.setId(id);
        item.getStyleClass().add("settings-nav-item");
        ImageView symbol = navIcon(icon);
        if (symbol != null) {
            item.setGraphic(symbol);
            item.setContentDisplay(ContentDisplay.LEFT);
        }
        item.setOnAction(e -> selectPage(id));
        Motion.attachAll(item);
        return item;
    }

    /** Icono del sidebar: PNG rasterizado (JavaFX 21 no tiene loader de SVG en
     *  este runtime — "No loader for image data", sondeado en test; los iconos
     *  viajan como el resto de /icons/). Fallback text-only si falta el PNG. */
    private static ImageView navIcon(String name) {
        try {
            Image image = ImageUtil.icon("settings-" + name);
            if (image.isError()) {
                return null;
            }
            ImageView view = new ImageView(image);
            view.setFitWidth(18);
            view.setFitHeight(18);
            view.setSmooth(true);
            view.getStyleClass().add("settings-nav-icon");
            return view;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Label groupTitle(String text) {
        // título de group box (Prism): uppercase en código (JavaFX no lo tiene)
        Label label = new Label(text.toUpperCase());
        label.getStyleClass().add("setting-group-title");
        return label;
    }

    /** Group box: agrupa el texto descriptivo + la fila de control. */
    private static VBox settingsBox(Region... children) {
        VBox box = new VBox(12, children);
        box.getStyleClass().add("settings-elements-box");
        return box;
    }

    private static Label settingText(String text) {
        Label label = new Label(text);
        label.setWrapText(true);
        label.getStyleClass().add("setting-text");
        return label;
    }

    private static HBox row(Region... items) {
        HBox box = new HBox(10);
        box.getStyleClass().add("setting-row");
        box.getChildren().addAll(items);
        return box;
    }

    /** Desplazamiento X (px) para centrar el ink de algunos glyphs del
     *  SocialIcons.ttf dentro del tile: el ink del github (0–1030 de 1400 de
     *  avance) y del discord (51–1199) no queda centrado respecto del avance.
     *  Medido en el shot 2026-12-23: −3px / −1px → se corrige hacia +x. */
    private static final Map<String, Double> SYMBOL_SHIFT_X =
            Map.of("github", 3.0, "discord", 1.0);

    /** Tarjeta de crédito (rediseño 2026-12-23): tile de marca con glyph del
     *  font SocialIcons, nombre + descripción apilados, handle y flecha verde.
     *  Sin url → sin flecha ni click (Discord "Próximamente"). */
    private static HBox creditCard(String icon, String label, String url, String description, String handle) {
        Label symbol = Fonts.iconLabel("icon-" + icon);
        symbol.getStyleClass().add("credit-symbol");
        Double shift = SYMBOL_SHIFT_X.get(icon);
        if (shift != null) {
            symbol.setTranslateX(shift);
        }
        StackPane tile = new StackPane(symbol);
        tile.getStyleClass().addAll("credit-tile", "credit-tile-" + icon);
        Label labelText = new Label(label);
        labelText.getStyleClass().add("credit-name");
        Label descriptionText = new Label(description);
        descriptionText.getStyleClass().add("credit-desc");
        VBox info = new VBox(2, labelText, descriptionText);
        HBox.setHgrow(info, Priority.ALWAYS);
        Label handleText = new Label(handle);
        handleText.getStyleClass().add("credit-handle");
        HBox box = new HBox(14);
        box.getStyleClass().add("credit-card");
        box.setAlignment(Pos.CENTER_LEFT);
        box.getChildren().addAll(tile, info, handleText);
        if (!url.isEmpty()) {
            Label arrow = Fonts.iconLabel("icon-arrow");
            arrow.getStyleClass().add("credit-arrow");
            box.getChildren().add(arrow);
            box.getStyleClass().add("credit-card-link");
            box.setUserData(url);
        }
        return box;
    }

}