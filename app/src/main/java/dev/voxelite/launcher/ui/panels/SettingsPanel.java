package dev.voxelite.launcher.ui.panels;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.sun.management.OperatingSystemMXBean;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

import dev.voxelite.launcher.core.config.RemoteConfig.InstanceEntry;
import dev.voxelite.launcher.state.LauncherContext;
import dev.voxelite.launcher.ui.AppShell;
import dev.voxelite.launcher.ui.Fonts;

import static dev.voxelite.launcher.ui.panels.JsonUtil.doubleOrNull;
import static dev.voxelite.launcher.ui.panels.JsonUtil.ensureObj;
import static dev.voxelite.launcher.ui.panels.JsonUtil.intOrNull;
import static dev.voxelite.launcher.ui.panels.JsonUtil.obj;
import static dev.voxelite.launcher.ui.panels.JsonUtil.str;

/**
 * Panel settings (T4.7/T4.8, `panels/settings.js`): nav Cuentas/Launcher/Java/
 * Créditos/Guardar, cuentas (add row + select + delete con re-check de
 * whitelist y `setInstance`), RAM (bean total/libre + slider clamped al 80%),
 * java path (FileChooser + validación `java`/`javaw`), resolución, descargas
 * simultáneas, consola, RPC, cierre del launcher y créditos con openExternal.
 * UI en código Java puro (sin FXML).
 *
 * Desviación de port documentada (2026-11-28): `alert('El nombre del archivo
 * debe ser java o javaw')` del original se muestra con el popup del shell
 * (mismo texto literal) porque JavaFX no tiene alert nativo.
 */
public final class SettingsPanel implements Panel {

    private Label account;
    private Label launcher;
    private Label java;
    private Label credits;
    private Label save;

    private VBox accountTab;
    private VBox launcherTab;
    private VBox javaTab;
    private VBox creditsTab;

    private FlowPane accountsList;
    /* Gestión de cuentas (2026-12-23): fuera el addRow único → dos accesos
       (Microsoft / offline con field del nombre inline). */
    private Button msAccountBtn;
    private Button offlineAccountBtn;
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
    public Label navLabelById(String id) {
        switch (id) {
            case "account":
                return account;
            case "launcher":
                return launcher;
            case "java":
                return java;
            case "credits":
                return credits;
            case "save":
                return save;
            default:
                return null;
        }
    }

    public boolean tabVisible(String id) {
        String want = id + "-tab";
        for (VBox tab : new VBox[] { accountTab, launcherTab, javaTab, creditsTab }) {
            if (want.equals(tab.getId())) {
                return tab.isVisible();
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

    public FlowPane accountsList() {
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

        // nav vertical 22% a la izquierda (original .nav-settings): título +
        // 5 botones; Guardar con margin 3rem
        Label title = new Label("Configuración".toUpperCase());
        title.getStyleClass().add("nav-settings-title");

        account = navLabel("account", "Cuentas");
        launcher = navLabel("launcher", "Launcher");
        java = navLabel("java", "Java");
        credits = navLabel("credits", "Créditos");
        save = navLabel("save", "Guardar");
        account.getStyleClass().add("active-settings-BTN");
        VBox navBox = new VBox(8, account, launcher, java, credits, save);
        navBox.getStyleClass().add("nav-box");
        VBox.setMargin(save, new Insets(48, 0, 0, 0)); /* margin 3rem */

        // tab cuentas
        accountTab = new VBox(10);
        accountTab.setId("account-tab");
        accountTab.getStyleClass().add("container-settings");
        accountTab.getStyleClass().add("account-tab");
        accountTab.getStyleClass().add("active-container-settings");
        accountsList = new FlowPane(15, 15); /* flex wrap center del .accounts-list */
        accountsList.setAlignment(javafx.geometry.Pos.TOP_CENTER);
        accountsList.getStyleClass().add("accounts-list");
        // Dos accesos (2026-12-23): Microsoft → flow actual (WebView embebido);
        // offline → field inline para elegir el nombre de la cuenta.
        msAccountBtn = new Button("Cuenta de Microsoft");
        msAccountBtn.getStyleClass().addAll("connect", "account-action");
        offlineAccountBtn = new Button("Cuenta offline");
        offlineAccountBtn.getStyleClass().addAll("cancel", "account-action");
        HBox actionRow = new HBox(10, msAccountBtn, offlineAccountBtn);
        actionRow.getStyleClass().add("account-actions");
        actionRow.setAlignment(Pos.CENTER_LEFT);
        offlineNameField = new TextField();
        offlineNameField.setPromptText("Nombre de la cuenta offline");
        HBox.setHgrow(offlineNameField, Priority.ALWAYS);
        offlineCreateBtn = new Button("Crear cuenta");
        offlineCreateBtn.getStyleClass().addAll("connect", "account-action");
        offlineCancelBtn = new Button("Cancelar");
        offlineCancelBtn.getStyleClass().addAll("cancel", "account-action");
        offlineRow = new HBox(10, offlineNameField, offlineCreateBtn, offlineCancelBtn);
        offlineRow.getStyleClass().add("account-offline-row");
        offlineRow.setAlignment(Pos.CENTER_LEFT);
        offlineRow.setVisible(false);
        offlineRow.setManaged(false);
        accountTab.getChildren().addAll(sectionTitle("Cuentas"), accountsList, actionRow, offlineRow);

        // tab launcher
        launcherTab = new VBox(10);
        launcherTab.setId("launcher-tab");
        launcherTab.getStyleClass().add("container-settings");
        launcherTab.getStyleClass().add("launcher-tab");
        launcherTab.setVisible(false);
        launcherTab.setManaged(false);

        maxFilesInput = new TextField();
        maxFilesInput.getStyleClass().add("max-files");
        maxFilesInput.getStyleClass().add("input-max-files");
        maxFilesReset = new Label("Por defecto");
        maxFilesReset.getStyleClass().add("max-files-btn");
        maxFilesReset.getStyleClass().add("reset");
        consoleHiddenBtn = new Label("Ocultar consola");
        consoleHiddenBtn.getStyleClass().add("console-btn");
        consoleWindowBtn = new Label("Mostrar consola");
        consoleWindowBtn.getStyleClass().add("console-btn");
        rpcOnBtn = new Label("Activar");
        rpcOnBtn.getStyleClass().add("rpc-btn");
        rpcOffBtn = new Label("Desactivar");
        rpcOffBtn.getStyleClass().add("rpc-btn");
        widthSize = new TextField();
        widthSize.getStyleClass().add("input-resolution");
        heightSize = new TextField();
        heightSize.getStyleClass().add("input-resolution");
        sizeReset = new Label("Por defecto");
        sizeReset.getStyleClass().add("size-btn");
        sizeReset.getStyleClass().add("reset");
        closeLauncherBtn = new Label("Cerrar launcher al iniciar el juego");
        closeLauncherBtn.getStyleClass().add("close-btn");
        closeLauncherBtn.getStyleClass().add("close-launcher");
        closeNoneBtn = new Label("Mantener launcher abierto");
        closeNoneBtn.getStyleClass().add("close-btn");
        closeNoneBtn.getStyleClass().add("close-none");
        closeAllBtn = new Label("Cerrar juego si se cierra el launcher");
        closeAllBtn.getStyleClass().add("close-btn");
        closeAllBtn.getStyleClass().add("close-all");

        // filas de opción estiradas (original flex 1 1 0)
        for (Label b : new Label[] { consoleHiddenBtn, consoleWindowBtn, rpcOnBtn, rpcOffBtn,
            closeLauncherBtn, closeNoneBtn, closeAllBtn }) {
            HBox.setHgrow(b, Priority.ALWAYS);
        }
        // size-cross del original: glyph close (Icons E90E) entre ambos inputs
        Label cross = Fonts.iconLabel("icon-close");
        cross.getStyleClass().add("size-cross");

        launcherTab.getChildren().addAll(
            sectionTitle("Descargas simultáneas"),
            settingsBox(settingText("Indicá cuántos archivos querés descargar al mismo tiempo durante una actualización o instalación.\n\nValores muy altos pueden saturar tu conexión, así que subilo solo si necesitás acelerar descargas grandes."),
                row(maxFilesInput, maxFilesReset)),
            sectionTitle("Consola del juego"),
            settingsBox(settingText("Elegí si preferís ocultar la consola o verla en una ventana aparte cuando el juego arranca. Verla ayuda a seguir el progreso y revisar logs si algo falla."),
                row(consoleHiddenBtn, consoleWindowBtn)),
            sectionTitle("Discord Rich Presence"),
            settingsBox(settingText("Mostrá tu estado en Discord mientras usás el launcher. Podés apagarlo si preferís mantenerlo oculto."),
                row(rpcOnBtn, rpcOffBtn)),
            sectionTitle("Resolución del juego"),
            settingsBox(settingText("Ajustá la resolución si la predeterminada no te resulta cómoda.\nPodés elegir la que quieras; 1280 x 720 suele funcionar bien en la mayoría de las pantallas."),
                row(widthSize, cross, heightSize, sizeReset)),
            sectionTitle("Launcher durante el juego"),
            settingsBox(settingText("Definí qué pasa con el launcher una vez que el juego está en marcha."),
                row(closeLauncherBtn, closeNoneBtn, closeAllBtn)));

        // tab java
        javaTab = new VBox(10);
        javaTab.setId("java-tab");
        javaTab.getStyleClass().add("container-settings");
        javaTab.getStyleClass().add("java-tab");
        javaTab.setVisible(false);
        javaTab.setManaged(false);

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
        javaPathSet.getStyleClass().add("java-path-btn");
        javaPathReset = new Label("Por defecto");
        javaPathReset.getStyleClass().add("java-path-btn");
        javaPathReset.getStyleClass().add("reset");

        // .ram-info-block del original: bloque con las dos líneas de RAM
        VBox ramInfo = new VBox(2,
            new HBox(4, new Label("Tenés un total de"), totalRamLabel, new Label("GB de RAM.")),
            new HBox(4, new Label("Tenés"), freeRamLabel, new Label("GB de RAM disponible.")));
        ramInfo.getStyleClass().add("ram-info-block");
        javaTab.getChildren().addAll(
            sectionTitle("Configuración de Java"),
            settingsBox(settingText("Asigná la RAM que querés destinar al juego. Para ModPacks grandes tal vez necesites un poco más.\n\nMové el control para definir la memoria total. Evitá superar el 65% de la RAM disponible para mantener la estabilidad."),
                row(memorySlider, sliderMaxLabel), ramInfo),
            sectionTitle("Java runtime"),
            settingsBox(settingText("El launcher instala y actualiza Java por vos."),
                javaPathTxt,
                settingText("Si preferís usar otra versión, seleccionala manualmente."),
                javaPathInput,
                row(javaPathSet, javaPathReset)));

        // tab créditos
        creditsTab = new VBox(10);
        creditsTab.setId("credits-tab");
        creditsTab.getStyleClass().add("container-settings");
        creditsTab.getStyleClass().add("credits-tab");
        creditsTab.setVisible(false);
        creditsTab.setManaged(false);

        creditsList = new VBox(16); /* gap 1rem */
        creditsList.getStyleClass().add("credits-list");
        creditsList.getChildren().addAll(
            creditRow("github", "GitHub", "https://github.com/ImSanty", "Código fuente y aportes", "@ImSanty"),
            creditRow("youtube", "YouTube", "https://www.youtube.com/ImSanty", "Videos y guías del launcher", "@ImSanty"),
            creditRow("discord", "Discord", "", "Soporte y comunidad", "Próximamente"));
        creditsTab.getChildren().addAll(
            sectionTitle("Créditos y redes"),
            settingsBox(settingText("Seguí las novedades del proyecto en estas redes oficiales."),
                creditsList));

        VBox tabsContainer = new VBox(12, accountTab, launcherTab, javaTab, creditsTab);
        tabsContainer.getStyleClass().add("tabs-container");
        VBox.setVgrow(tabsContainer, Priority.ALWAYS);

        // .container del original: fila nav (22%) + tabs (80%)
        VBox nav = new VBox(title, navBox);
        nav.getStyleClass().add("nav-settings");
        HBox body = new HBox(nav, tabsContainer);
        body.getStyleClass().add("settings-body");
        HBox.setHgrow(tabsContainer, Priority.ALWAYS);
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

        wireNav();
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

    /** `focusAccountSettingsTab()` de `home.js`: click en player-head. */
    public void focusAccountTab() {
        ctx.runLater(() -> {
            setActiveNav("account");
            showTab("account");
        });
    }

    // ---------------------------------------------------------------- nav

    private void wireNav() {
        account.setOnMouseClicked(e -> navClick("account"));
        launcher.setOnMouseClicked(e -> navClick("launcher"));
        java.setOnMouseClicked(e -> navClick("java"));
        credits.setOnMouseClicked(e -> navClick("credits"));
        save.setOnMouseClicked(e -> navClick("save"));
    }

    /** `save` re-activa Cuentas + tab account y vuelve a home. */
    private void navClick(String id) {
        ctx.runLater(() -> {
            if ("save".equals(id)) {
                setActiveNav("account");
                showTab("account");
                shell.changePanel("home");
                return;
            }
            setActiveNav(id);
            showTab(id);
        });
    }

    private void setActiveNav(String id) {
        Label[] labels = { account, launcher, java, credits, save };
        for (Label label : labels) {
            label.getStyleClass().remove("active-settings-BTN");
            if (label.getId().equals(id)) {
                label.getStyleClass().add("active-settings-BTN");
            }
        }
    }

    /** Tabs con `display:none` → visible/managed + `active-container-settings`. */
    private void showTab(String id) {
        VBox[] tabs = { accountTab, launcherTab, javaTab, creditsTab };
        for (VBox tab : tabs) {
            boolean active = tab.getId().equals(id + "-tab");
            tab.setVisible(active);
            tab.setManaged(active);
            if (active) {
                tab.getStyleClass().add("active-container-settings");
            } else {
                tab.getStyleClass().remove("active-container-settings");
            }
        }
    }

    // ---------------------------------------------------------------- cuentas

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
                ctx.runLater(() -> {
                    accountsList.getChildren().remove(row);
                    if (accountsList.getChildren().size() == 1) {
                        shell.openLoginWindow();
                    }
                });
                JsonObject configClient = ctx.readConfigClient();
                Integer selected = intOrNull(configClient, "account_selected");
                if (selected != null && selected == id) {
                    List<JsonObject> all = ctx.db.readAllData("accounts");
                    if (!all.isEmpty()) {
                        JsonObject first = all.get(0);
                        int firstId = first.get("ID").getAsInt();
                        configClient.addProperty("account_selected", firstId);
                        shell.accountSelect(first);
                        setInstance(configClient, str(first, "name"));
                        ctx.updateConfigClient(configClient);
                    }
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
                commitRam(v);
            }
        });
        memorySlider.setOnMousePressed(e -> ramDragging = true);
        memorySlider.setOnMouseReleased(e -> {
            ramDragging = false;
            if (ramReady) {
                commitRam(Math.max(minAttr, Math.min(memorySlider.getValue(), maxAttr)));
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
    private static String fmtGb(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    // ---------------------------------------------------------------- créditos

    private void wireCredits() {
        for (Node row : creditsList.getChildren()) {
            String url = row.getUserData() instanceof String s ? s : "";
            row.setOnMouseClicked(e -> shell.openExternal(url));
        }
    }

    // ---------------------------------------------------------------- builders

    private static Label navLabel(String id, String text) {
        Label label = new Label(text);
        label.setId(id);
        label.getStyleClass().add("nav-settings-btn");
        return label;
    }

    private static Label sectionTitle(String text) {
        // .titre-tab del original: text-transform uppercase
        Label label = new Label(text.toUpperCase());
        label.getStyleClass().add("titre-tab");
        return label;
    }

    /** .settings-elements-box del original: glass que agrupa texto + fila. */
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