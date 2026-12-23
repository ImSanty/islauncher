package dev.voxelite.launcher.ui.panels;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.sun.management.OperatingSystemMXBean;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.control.Button;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Slider;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

import dev.voxelite.launcher.core.config.RemoteConfig.InstanceEntry;
import dev.voxelite.launcher.state.LauncherContext;
import dev.voxelite.launcher.ui.AppShell;
import dev.voxelite.launcher.ui.Fonts;
import dev.voxelite.launcher.ui.ImageUtil;
import dev.voxelite.launcher.ui.Motion;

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
 * muere); (2) `alert('El nombre del archivo debe ser java o javaw')` del
 * original se muestra con el popup del shell (mismo texto literal) porque
 * JavaFX no tiene alert nativo.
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
    private TextField widthSize;
    private TextField heightSize;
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
    private String lastWidth;
    private String lastHeight;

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
        creditsItem = navItem("credits", "heart", "Créditos");
        navItems = new Button[] { accountItem, launcherItem, javaItem, creditsItem };
        VBox navBox = new VBox(4, navItems);
        navBox.getStyleClass().add("settings-nav-box");
        VBox sidebar = new VBox(navBox);
        sidebar.getStyleClass().add("settings-nav");

        // ---- columna derecha: header de página + páginas apiladas ----
        pageTitle = new Label("Cuentas");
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
                return "Créditos";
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

        msAccountBtn = styleButton(new Button("Cuenta de Microsoft"), true);
        offlineAccountBtn = styleButton(new Button("Cuenta offline"), false);
        clearSelectionBtn = styleButton(new Button("Quitar selección"), false);
        HBox actionRow = new HBox(10, msAccountBtn, offlineAccountBtn, clearSelectionBtn);
        actionRow.getStyleClass().add("account-actions");
        actionRow.setAlignment(Pos.CENTER_LEFT);
        offlineNameField = new TextField();
        offlineNameField.setPromptText("Nombre de la cuenta offline");
        HBox.setHgrow(offlineNameField, Priority.ALWAYS);
        offlineCreateBtn = styleButton(new Button("Crear cuenta"), true);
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
        shell.popupOpen("Iniciando sesion", "Por favor espere...", "var(--color)", false, false, false);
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
        shell.popupOpen("Iniciando sesion", "Por favor espere...", "var(--color)", false, false, false);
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
        consoleHiddenBtn = new Label("Ocultar consola");
        consoleHiddenBtn.getStyleClass().addAll("console-btn", "settings-btn");
        consoleWindowBtn = new Label("Mostrar consola");
        consoleWindowBtn.getStyleClass().addAll("console-btn", "settings-btn");
        rpcOnBtn = new Label("Activar");
        rpcOnBtn.getStyleClass().addAll("rpc-btn", "settings-btn");
        rpcOffBtn = new Label("Desactivar");
        rpcOffBtn.getStyleClass().addAll("rpc-btn", "settings-btn");
        widthSize = new TextField();
        widthSize.getStyleClass().add("input-resolution");
        heightSize = new TextField();
        heightSize.getStyleClass().add("input-resolution");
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
        // size-cross del original: glyph close (Icons E90E) entre ambos inputs
        Label cross = Fonts.iconLabel("icon-close");
        cross.getStyleClass().add("size-cross");

        page.getChildren().addAll(
            groupTitle("Descargas simultáneas"),
            settingsBox(settingText("Indicá cuántos archivos querés descargar al mismo tiempo durante una actualización o instalación.\n\nValores muy altos pueden saturar tu conexión, así que subilo solo si necesitás acelerar descargas grandes."),
                row(maxFilesInput, maxFilesReset)),
            groupTitle("Consola del juego"),
            settingsBox(settingText("Elegí si preferís ocultar la consola o verla en una ventana aparte cuando el juego arranca. Verla ayuda a seguir el progreso y revisar logs si algo falla."),
                row(consoleHiddenBtn, consoleWindowBtn)),
            groupTitle("Discord Rich Presence"),
            settingsBox(settingText("Mostrá tu estado en Discord mientras usás el launcher. Podés apagarlo si preferís mantenerlo oculto."),
                row(rpcOnBtn, rpcOffBtn)),
            groupTitle("Resolución del juego"),
            settingsBox(settingText("Ajustá la resolución si la predeterminada no te resulta cómoda.\nPodés elegir la que quieras; 1280 x 720 suele funcionar bien en la mayoría de las pantallas."),
                row(widthSize, cross, heightSize, sizeReset)),
            groupTitle("Launcher durante el juego"),
            settingsBox(settingText("Definí qué pasa con el launcher una vez que el juego está en marcha."),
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

        commitOnEdit(widthSize, () -> lastWidth, this::commitWidth);
        commitOnEdit(heightSize, () -> lastHeight, this::commitHeight);
        sizeReset.setOnMouseClicked(e -> {
            ctx.exec(() -> {
                try {
                    JsonObject cc = ctx.readConfigClient();
                    JsonObject gc = ensureObj(cc, "game_config");
                    JsonObject screen = new JsonObject();
                    screen.addProperty("width", "1280");
                    screen.addProperty("height", "720");
                    gc.add("screen_size", screen);
                    ctx.updateConfigClient(cc);
                    ctx.runLater(() -> {
                        programmatic = true;
                        widthSize.setText("1280");
                        heightSize.setText("720");
                        programmatic = false;
                        lastWidth = "1280";
                        lastHeight = "720";
                    });
                } catch (IOException e2) {
                    ctx.launcherLog.error("resolution reset: " + e2.getMessage());
                }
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
            widthSize.setText(width);
            heightSize.setText(height);
            programmatic = false;
            // V5: baseline del dedupe de 'change' (blur/Enter)
            lastMaxFiles = maxFiles;
            lastWidth = width;
            lastHeight = height;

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

    private void writeScreenSize(String key, String value) {
        ctx.exec(() -> {
            try {
                JsonObject cc = ctx.readConfigClient();
                ensureObj(ensureObj(cc, "game_config"), "screen_size").addProperty(key, value);
                ctx.updateConfigClient(cc);
            } catch (IOException e) {
                ctx.launcherLog.error("screen_size: " + e.getMessage());
            }
        });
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

    private void commitWidth(String value) {
        lastWidth = value;
        writeScreenSize("width", value);
    }

    private void commitHeight(String value) {
        lastHeight = value;
        writeScreenSize("height", value);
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

        // .ram-info-block del original: bloque con las dos líneas de RAM
        VBox ramInfo = new VBox(2,
            new HBox(4, new Label("Tenés un total de"), totalRamLabel, new Label("GB de RAM.")),
            new HBox(4, new Label("Tenés"), freeRamLabel, new Label("GB de RAM disponible.")));
        ramInfo.getStyleClass().add("ram-info-block");
        page.getChildren().addAll(
            groupTitle("Configuración de Java"),
            settingsBox(settingText("Asigná la RAM que querés destinar al juego. Para ModPacks grandes tal vez necesites un poco más.\n\nMové el control para definir la memoria total. Evitá superar el 65% de la RAM disponible para mantener la estabilidad."),
                row(memorySlider, sliderMaxLabel), ramInfo),
            groupTitle("Java runtime"),
            settingsBox(settingText("El launcher instala y actualiza Java por vos."),
                javaPathTxt,
                settingText("Si preferís usar otra versión, seleccionala manualmente."),
                javaPathInput,
                row(javaPathSet, javaPathReset)));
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
                // Desviación: alert() del original → popup con el mismo texto.
                shell.popupOpen("Error", "El nombre del archivo debe ser java o javaw", "red", true, true, false);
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
                        javaPathInput.setText("Dejar que el launcher elija la version de java ");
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
        ctx.runLater(() -> {
            javaPathTxt.setText(runtime);
            programmatic = true;
            javaPathInput.setText(javaPath != null ? javaPath : "Dejar que el launcher elija la version de java");
            programmatic = false;
        });
    }

    /** JS imprime `16` y `15.9` sin decimales sobrantes. */
    /** Un decimal es suficiente para GB (el drag del slider deja float ruido). */
    private static String fmtGb(double value) {
        return new BigDecimal(value).setScale(1, RoundingMode.HALF_UP).toPlainString();
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10d;
    }

    // ---------------------------------------------------------------- créditos

    private VBox buildCreditsPage() {
        VBox page = new VBox(12);
        page.setId("credits-page");
        page.getStyleClass().add("settings-page");

        creditsList = new VBox(16); /* gap 1rem */
        creditsList.getStyleClass().add("credits-list");
        creditsList.getChildren().addAll(
            creditRow("github", "GitHub", "https://github.com/ImSanty", "Código fuente y aportes", "@ImSanty"),
            creditRow("youtube", "YouTube", "https://www.youtube.com/ImSanty", "Videos y guías del launcher", "@ImSanty"),
            creditRow("discord", "Discord", "", "Soporte y comunidad", "Próximamente"));
        page.getChildren().addAll(
            groupTitle("Créditos y redes"),
            settingsBox(settingText("Seguí las novedades del proyecto en estas redes oficiales."),
                creditsList));
        return page;
    }

    private void wireCredits() {
        for (Node row : creditsList.getChildren()) {
            String url = row.getUserData() instanceof String s ? s : "";
            row.setOnMouseClicked(e -> shell.openExternal(url));
        }
    }

    // ---------------------------------------------------------------- builders

    /**
     * Botón de acción de la config: geometría + color unificados por style
     * inline. El cascade de clases (.connect/.cancel) no pinta el background
     * de los Button dentro de este dialog (sondeado 2026-12-23: getBackground()
     * null con las clases puestas) → inline es determinista.
     */
    private static Button styleButton(Button b, boolean primary) {
        b.getStyleClass().add("settings-btn");
        b.setStyle((primary
            ? "-fx-background-color: #0dd166; -fx-text-fill: #091204;"
            : "-fx-background-color: -surface; -fx-text-fill: #f5f5f5;"
                + "-fx-border-color: -border; -fx-border-width: 1;")
            + "-fx-background-radius: 10; -fx-border-radius: 10;"
            + "-fx-font-size: 14px; -fx-font-weight: bold;"
            + "-fx-padding: 0 18; -fx-min-height: 38; -fx-cursor: hand;");
        return b;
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

    /** .credit-item del original: icono social (SVG→ImageView, T5.8), label,
     *  description, handle y arrow verde. */
    private static HBox creditRow(String icon, String label, String url, String description, String handle) {
        ImageView symbol = new ImageView(
            new Image(SettingsPanel.class.getResource("/images/svgs/" + icon + ".svg").toExternalForm()));
        symbol.setFitWidth(32);
        symbol.setFitHeight(32);
        symbol.setSmooth(true);
        StackPane iconBox = new StackPane(symbol);
        iconBox.getStyleClass().add("credit-icon-box");
        Label labelText = new Label(label);
        labelText.getStyleClass().add("label");
        Label descriptionText = new Label(description);
        descriptionText.setWrapText(true);
        descriptionText.getStyleClass().add("description");
        Label handleText = new Label(handle);
        handleText.getStyleClass().add("handle");
        Label arrow = Fonts.iconLabel("icon-arrow");
        arrow.getStyleClass().add("arrow");
        HBox box = new HBox(16, iconBox, labelText, descriptionText, handleText, arrow);
        box.getStyleClass().add("credit-item");
        box.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(descriptionText, Priority.ALWAYS);
        box.setUserData(url);
        return box;
    }

}