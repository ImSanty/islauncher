package dev.voxelite.launcher.ui.panels;

import java.util.List;

import com.google.gson.JsonObject;

import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import dev.voxelite.launcher.core.auth.AuthError;
import dev.voxelite.launcher.core.auth.AuthOutcome;
import dev.voxelite.launcher.core.auth.AZauth;
import dev.voxelite.launcher.core.auth.Microsoft;
import dev.voxelite.launcher.core.auth.Mojang;
import dev.voxelite.launcher.core.config.LauncherConfig;
import dev.voxelite.launcher.core.config.RemoteConfig.InstanceEntry;
import dev.voxelite.launcher.state.LauncherContext;
import dev.voxelite.launcher.ui.AppShell;

import static dev.voxelite.launcher.ui.panels.JsonUtil.str;

/**
 * Panel de login (T4.5, `panels/login.js`): Microsoft (flow MSA del original:
 * navegador + pegar código), Offline (validaciones de nombre), AZauth (+A2F con
 * `Erreur`), y `saveData` con re-check de whitelist de instancias. UI en código
 * Java puro (sin FXML).
 *
 * Desviación de port documentada (2026-11-28): el original abre una
 * BrowserWindow in-process y captura `oauth20_desktop.srf?code=`; en JavaFX no
 * hay ventana embebida, así que se abre el navegador con `authorizationUrl()`
 * y el usuario pega el código (pestaña `login-code`; acepta el valor pelado o
 * la URL completa) → `exchangeCodeForToken`. El device flow con la app Azure
 * del usuario (T2.7) vive en core pero la UI no lo usa: Mojang rechaza AppIDs
 * no aprobados en `login_with_xbox` (403 "Invalid app registration",
 * aka.ms/AppRegInfo) hasta revisión semanal (ver PLAN T2.7, 2026-12-07).
 */
public final class LoginPanel implements Panel {

    private StackPane loginHomeTab;
    private StackPane loginOfflineTab;
    private StackPane loginAzauthTab;
    private StackPane loginA2fTab;
    private StackPane loginCodeTab;

    private Button connectHome;
    private Button cancelHome;
    private Button connectOffline;
    private Button connectAzauth;
    private Button connectA2f;
    private Button cancelA2f;
    private Button connectCode;

    private TextField emailOffline;
    private TextField emailAzauth;
    private PasswordField passwordAzauth;
    private TextField a2fAzauth;
    private TextField msCodeInput;

    /** Accesorios para el harness E2E (Verificación Fase 4). */
    public Button cancelHome() {
        return cancelHome;
    }

    private LauncherContext ctx;
    private AppShell shell;
    private LauncherConfig config;

    @Override
    public String id() {
        return "login";
    }

    @Override
    public StackPane build() {
        StackPane root = new StackPane();

        loginHomeTab = new StackPane();
        connectHome = button("connect", "connect-home", "Log in");
        cancelHome = button("cancel", "cancel-home", "Cancelar");
        VBox homeBox = new VBox(12,
            text("Inicia sesión para jugar :)", "login-text"),
            options(connectHome, cancelHome));
        homeBox.getStyleClass().add("login-tabs");
        loginHomeTab.getChildren().add(homeBox);

        loginOfflineTab = new StackPane();
        emailOffline = input("email", "email-offline", "Username");
        connectOffline = button("connect", "connect-offline", "Log in");
        Button cancelOffline = button("cancel", "cancel-offline", "Cancelar");
        cancelOffline.setVisible(false);
        cancelOffline.setManaged(false);
        VBox offlineBox = new VBox(12,
            text("Ingresa tu nombre", "login-text"),
            inputs(emailOffline),
            options(connectOffline, cancelOffline));
        offlineBox.getStyleClass().add("login-tabs");
        loginOfflineTab.getChildren().add(offlineBox);

        loginAzauthTab = new StackPane();
        emailAzauth = input("email", "email-AZauth", "E-mail");
        passwordAzauth = new PasswordField();
        passwordAzauth.setPromptText("Password");
        passwordAzauth.getStyleClass().add("password");
        passwordAzauth.getStyleClass().add("password-AZauth");
        connectAzauth = button("connect", "connect-AZauth", "Log in");
        Button cancelAzauth = button("cancel", "cancel-AZauth", "Cancelar");
        cancelAzauth.setVisible(false);
        cancelAzauth.setManaged(false);
        VBox azauthBox = new VBox(12,
            text("Inicia sesión para jugar :)", "login-text"),
            inputs(emailAzauth, passwordAzauth),
            options(connectAzauth, cancelAzauth));
        azauthBox.getStyleClass().add("login-tabs");
        loginAzauthTab.getChildren().add(azauthBox);

        loginA2fTab = new StackPane();
        a2fAzauth = input("A2F", "A2F-AZauth", "Código");
        connectA2f = button("connect", "connect-AZauth-A2F", "Confirmar");
        cancelA2f = button("cancel", "cancel-AZauth-A2F", "Cancelar");
        VBox a2fBox = new VBox(12,
            text("Ingresa el codigo de seguridad", "login-text"),
            inputs(a2fAzauth),
            options(connectA2f, cancelA2f));
        a2fBox.getStyleClass().add("login-tabs");
        loginA2fTab.getChildren().add(a2fBox);

        // pestaña extra del port: pegar el código de redirección (ver javadoc)
        loginCodeTab = new StackPane();
        msCodeInput = input("code", "code-page", "Codigo");
        connectCode = button("connect", "connect-code-page", "Confirmar");
        VBox codeBox = new VBox(12,
            text("Pega el codigo de la pagina aqui.", "login-text"),
            inputs(msCodeInput),
            options(connectCode));
        codeBox.getStyleClass().add("login-tabs");
        loginCodeTab.getChildren().add(codeBox);

        root.getChildren().addAll(loginHomeTab, loginOfflineTab, loginAzauthTab,
            loginA2fTab, loginCodeTab);
        return root;
    }

    @Override
    public void attach(LauncherContext ctx, AppShell shell) {
        this.ctx = ctx;
        this.shell = shell;
        this.config = ctx.config;

        hide(loginHomeTab);
        hide(loginOfflineTab);
        hide(loginAzauthTab);
        hide(loginA2fTab);
        hide(loginCodeTab);
        cancelHome.setVisible(false);
        cancelHome.setManaged(false);

        if (config != null && config.isMicrosoft()) {
            show(loginHomeTab);
        } else if (config != null && config.isAzauth()) {
            show(loginAzauthTab);
        } else {
            show(loginOfflineTab);
        }

        cancelHome.setOnAction(e -> {
            cancelHome.setVisible(false);
            cancelHome.setManaged(false);
            shell.changePanel("settings");
        });

        connectHome.setOnAction(e -> startMicrosoft());
        connectOffline.setOnAction(e -> startOffline());
        connectAzauth.setOnAction(e -> startAzauth());
        connectA2f.setOnAction(e -> startA2f());
        connectCode.setOnAction(e -> startCode());
        cancelA2f.setOnAction(e -> {
            hide(loginA2fTab);
            show(loginAzauthTab);
        });
    }

    /** Add row de Settings: `showLoginCancel()` muestra `Cancelar`. */
    public void showCancelHome() {
        ctx.runLater(() -> {
            cancelHome.setVisible(true);
            cancelHome.setManaged(true);
        });
    }

    // -------------------------------------------------------------- microsoft

    private void startMicrosoft() {
        // Flow MSA del original (client oficial + navegador + codigo pegado). El
        // device flow con la app Azure no es la via primaria: llega a McLogin y
        // muere con 403 "Invalid app registration" (allowlist de AppIDs de
        // Mojang, aka.ms/AppRegInfo) — ver class javadoc y PLAN T2.7.
        Microsoft ms = new Microsoft(config.clientId(), Microsoft.DEFAULT_REDIRECT_URI);
        shell.popupOpen("Iniciando sesion",
            "Por favor sea paciente...<br/>Inicia sesion en el navegador y pega aqui el codigo de la URL (code=).",
            "var(--color)", false, false, false);
        show(loginCodeTab);
        shell.openExternal(ms.authorizationUrl());
    }

    private void startCode() {
        String pasted = msCodeInput.getText();
        if (pasted == null || pasted.trim().isEmpty()) {
            shell.popupOpen("Error", "Por favor complete todos los datos.", "red", true, true, false);
            return;
        }
        String code = extractCode(pasted.trim());
        if (code.isEmpty()) {
            shell.popupOpen("Error", "No se encontro el codigo en lo pegado.", "red", true, true, false);
            return;
        }
        ctx.exec(() -> {
            Microsoft ms = new Microsoft(config.clientId(), Microsoft.DEFAULT_REDIRECT_URI);
            finish(ms.exchangeCodeForToken(code));
        });
    }

    /** Acepta el code pelado o la URL de redireccion completa (`...?code=...`). */
    static String extractCode(String pasted) {
        int idx = pasted.indexOf("code=");
        if (idx < 0) {
            return pasted;
        }
        String rest = pasted.substring(idx + "code=".length());
        int amp = rest.indexOf('&');
        return amp >= 0 ? rest.substring(0, amp) : rest;
    }

    private void finish(AuthOutcome outcome) {
        ctx.runLater(() -> hide(loginCodeTab));
        if (outcome instanceof AuthOutcome.Success success) {
            shell.popupClose();
            saveData(LauncherContext.toJson(success.user()));
        } else {
            if (outcome instanceof AuthOutcome.Failure failure) {
                // diagnóstico en consola: el popup muestra el mensaje, pero el raw
                // completo (XBL/XSTS/mcLogin) solo tiene sentido aquí (2026-12-07)
                AuthError err = failure.error();
                ctx.launcherLog.log("auth failure: error=" + err.error()
                    + " type=" + err.errorType()
                    + (err.raw() != null ? " raw=" + err.raw() : ""));
            }
            String message = outcome instanceof AuthOutcome.Failure failure
                ? failure.error().message()
                : "Unknown Error";
            shell.popupOpen("Error", message, "red", true, true, false);
        }
    }

    // -------------------------------------------------------------- offline

    private void startOffline() {
        String name = emailOffline.getText();
        if (name == null || name.length() < 3) {
            shell.popupOpen("Error", "Su nombre debe tener mas de 3 caracteres.", "red", true, true, false);
            return;
        }
        if (name.contains(" ")) {
            shell.popupOpen("Error", "Su nombre no puede tener espacios.", "red", true, true, false);
            return;
        }
        ctx.exec(() -> {
            AuthOutcome outcome = new Mojang().login(name, null);
            if (outcome instanceof AuthOutcome.Success success) {
                shell.popupClose();
                saveData(LauncherContext.toJson(success.user()));
            } else {
                String message = outcome instanceof AuthOutcome.Failure failure
                    ? failure.error().message()
                    : "Unknown Error";
                shell.popupOpen("Error", message, "red", true, true, false);
            }
        });
    }

    // -------------------------------------------------------------- azauth

    private void startAzauth() {
        String email = emailAzauth.getText();
        String password = passwordAzauth.getText();
        shell.popupOpen("Iniciando sesion", "Por favor sea paciente...", "var(--color)", false, false, false);

        if (email == null || email.isEmpty() || password == null || password.isEmpty()) {
            shell.popupOpen("Error", "Por favor complete todos los datos.", "red", true, true, false);
            return;
        }

        ctx.exec(() -> {
            AuthOutcome outcome = new AZauth(config.azauthUrl()).login(email, password, null);
            if (outcome instanceof AuthOutcome.Success success) {
                shell.popupClose();
                saveData(LauncherContext.toJson(success.user()));
            } else if (outcome instanceof AuthOutcome.A2F) {
                ctx.runLater(() -> {
                    shell.popupClose();
                    hide(loginAzauthTab);
                    show(loginA2fTab);
                });
            } else {
                String message = ((AuthOutcome.Failure) outcome).error().message();
                shell.popupOpen("Error", message, "red", true, true, false);
            }
        });
    }

    private void startA2f() {
        String code = a2fAzauth.getText();
        shell.popupOpen("Iniciando sesion", "Por favor sea paciente...", "var(--color)", false, false, false);

        if (code == null || code.isEmpty()) {
            shell.popupOpen("Error", "Ingrese el codigo A2F.", "red", true, true, false);
            return;
        }

        ctx.exec(() -> {
            AuthOutcome outcome = new AZauth(config.azauthUrl())
                .login(emailAzauth.getText(), passwordAzauth.getText(), code);
            if (outcome instanceof AuthOutcome.Success success) {
                shell.popupClose();
                ctx.runLater(() -> hide(loginA2fTab));
                saveData(LauncherContext.toJson(success.user()));
            } else if (outcome instanceof AuthOutcome.A2F) {
                // V7: el server re-challengea 2FA durante el envío del código;
                // antes el cast a Failure tiraba ClassCastException en el
                // worker. Como startAzauth: cerramos el popup y quedamos en la
                // tab A2F para reintentar con un código nuevo. El literal
                // "Erreur" del error de abajo es del original (login.js:195).
                ctx.runLater(() -> {
                    shell.popupClose();
                    show(loginA2fTab);
                });
            } else {
                String message = ((AuthOutcome.Failure) outcome).error().message();
                shell.popupOpen("Erreur", message, "red", true, true, false);
            }
        });
    }

    // -------------------------------------------------------------- saveData

    /** `saveData(connectionData)` de `login.js`: createData + whitelist re-check + select. */
    private void saveData(JsonObject connectionData) {
        ctx.exec(() -> {
            try {
                JsonObject configClient = ctx.readConfigClient();
                JsonObject account = ctx.db.createData("accounts", connectionData);
                String instanceSelect = str(configClient, "instance_selct");
                List<InstanceEntry> instancesList = ctx.remote.getInstanceList();
                configClient.addProperty("account_selected", account.get("ID").getAsInt());

                String name = str(account, "name");
                for (InstanceEntry instance : instancesList) {
                    if (Boolean.TRUE.equals(instance.whitelistActive())) {
                        boolean allowed = instance.whitelist() != null && instance.whitelist().contains(name);
                        if (!allowed && instance.name() != null && instance.name().equals(instanceSelect)) {
                            InstanceEntry next = firstNonWhitelist(instancesList);
                            if (next != null) {
                                configClient.addProperty("instance_selct", next.name());
                                shell.setStatusTarget(next.name());
                                shell.setStatus(AppShell.statusJson(next), next.name());
                            }
                        }
                    }
                }

                ctx.updateConfigClient(configClient);
                shell.addAccount(account);
                shell.accountSelect(account);
                ctx.runLater(() -> shell.changePanel("home"));
            } catch (Exception e) {
                ctx.launcherLog.error("saveData: " + e.getMessage());
                shell.popupOpen("Error", e.getMessage(), "red", true, true, false);
            }
        });
    }

    static InstanceEntry firstNonWhitelist(List<InstanceEntry> instances) {
        for (InstanceEntry instance : instances) {
            // V8: se exige whitelistActive == false explícito — el original
            // usa `== false` (home.js:330,347; login.js:227; settings.js:147)
            // y null/undefined no matchean. El `!Boolean.TRUE.equals` previo
            // también aceptaba null (instancia sin el campo en instances.json).
            if (Boolean.FALSE.equals(instance.whitelistActive())) {
                return instance;
            }
        }
        return null;
    }

    private static void show(StackPane tab) {
        tab.setVisible(true);
        tab.setManaged(true);
    }

    private static void hide(StackPane tab) {
        tab.setVisible(false);
        tab.setManaged(false);
    }

    // -------------------------------------------------------------- builders

    private static Label text(String content, String cls) {
        Label label = new Label(content);
        label.getStyleClass().add(cls);
        return label;
    }

    private static Button button(String base, String cls, String caption) {
        Button b = new Button(caption);
        b.getStyleClass().add(base);
        b.getStyleClass().add(cls);
        return b;
    }

    private static TextField input(String base, String cls, String prompt) {
        TextField field = new TextField();
        field.getStyleClass().add(base);
        field.getStyleClass().add(cls);
        field.setPromptText(prompt);
        return field;
    }

    private static VBox inputs(Region... fields) {
        VBox box = new VBox(6);
        box.getStyleClass().add("input-login");
        box.getChildren().addAll(fields);
        return box;
    }

    private static HBox options(Region... buttons) {
        HBox box = new HBox(10);
        box.getStyleClass().add("login-options");
        box.getChildren().addAll(buttons);
        return box;
    }
}
