package dev.voxelite.launcher.ui.panels;

import java.net.CookieHandler;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import com.google.gson.JsonObject;

import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.web.WebEngine;
import javafx.scene.web.WebView;
import javafx.stage.Stage;

import dev.voxelite.launcher.core.auth.AuthError;
import dev.voxelite.launcher.core.auth.AuthOutcome;
import dev.voxelite.launcher.core.auth.AZauth;
import dev.voxelite.launcher.core.auth.Microsoft;
import dev.voxelite.launcher.core.auth.Mojang;
import dev.voxelite.launcher.core.config.LauncherConfig;
import dev.voxelite.launcher.core.config.RemoteConfig.InstanceEntry;
import dev.voxelite.launcher.core.db.VdbDatabase;
import dev.voxelite.launcher.state.LauncherContext;
import dev.voxelite.launcher.ui.AppShell;
import dev.voxelite.launcher.ui.WebCookieStore;

import static dev.voxelite.launcher.ui.panels.JsonUtil.str;

/**
 * Panel de login (T4.5, `panels/login.js`): Microsoft (ventana embebida que
 * captura el redirect, como el original), Offline (validaciones de nombre),
 * AZauth (+A2F con `Erreur`), y `saveData` con re-check de whitelist de
 * instancias. UI en código Java puro (sin FXML).
 *
 * Flow Microsoft (2026-12-07, UX del original por pedido del usuario): una
 * ventana embebida (WebView) carga `authorizationUrl()` y captura el redirect
 * `oauth20_desktop.srf?code=` in-process — equivalente al BrowserWindow de
 * Electron — → `exchangeCodeForToken` solo. Click → pagina de la cuenta →
 * listo. Fallback si el WebEngine no carga: navegador externo + pestaña
 * `login-code` (pega el código pelado o la URL completa). El device flow con
 * la app Azure del usuario (T2.7) vive en core pero la UI no lo usa: Mojang
 * rechaza AppIDs no aprobados en `login_with_xbox` (403 "Invalid app
 * registration", aka.ms/AppRegInfo) hasta revisión semanal (ver PLAN T2.7,
 * 2026-12-07).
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

    // UA Chromium real: el default del WebEngine ("...JavaFX/21 Safari/617.1")
    // es una señal de riesgo para Microsoft — el Electron manda el UA de su
    // Chromium y por eso pasa el filtro de 2FA sin fricción (parity 2026-12-07).
    private static final String WEBVIEW_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

    private void startMicrosoft() {
        // Ventana embebida como el BrowserWindow del original: el redirect
        // `oauth20_desktop.srf?code=` se captura in-process y el intercambio
        // corre solo — click → pagina de la cuenta → listo, sin pegar nada. El
        // device flow con la app Azure no se usa: Mojang lo corta con 403
        // "Invalid app registration" (allowlist de AppIDs, aka.ms/AppRegInfo).
        //
        // Paridad con Electron.js: 1000x650 no-resizable centrada (defaultProperties),
        // UA Chromium y cookies de dispositivo persistidas (WebCookieStore; el
        // original solo borra live.com antes de cada login). Sin cookies, cada
        // login es un dispositivo nuevo → Microsoft exige 2FA push y el push
        // falla en el WebView ("We couldn't send a request to your mobile device").
        Microsoft ms = new Microsoft(config.clientId(), Microsoft.DEFAULT_REDIRECT_URI);
        shell.popupOpen("Iniciando sesion", "Por favor sea paciente...", "var(--color)", false, false, false);
        WebView view = new WebView();
        WebEngine engine = view.getEngine();
        engine.setUserAgent(WEBVIEW_USER_AGENT);
        CookieHandler prevCookies = CookieHandler.getDefault();
        CookieHandler.setDefault(new WebCookieStore(
            VdbDatabase.defaultUserData().resolve("webview_cookies.txt")));
        Stage win = new Stage();
        win.setTitle("Iniciar sesion");
        win.setScene(new Scene(view, 1000, 650));
        win.setResizable(false);
        win.centerOnScreen();
        AtomicBoolean done = new AtomicBoolean();
        engine.locationProperty().addListener((obs, oldUrl, url) -> {
            if (url != null && url.startsWith(Microsoft.DEFAULT_REDIRECT_URI)
                && done.compareAndSet(false, true)) {
                win.close();
                onRedirect(url, ms);
            }
        });
        engine.getLoadWorker().exceptionProperty().addListener((obs, oldEx, ex) -> {
            if (ex != null && done.compareAndSet(false, true)) {
                win.close();
                fallbackBrowserLogin(ms);
            }
        });
        win.setOnHidden(e -> {
            CookieHandler.setDefault(prevCookies); // el store solo vive con la ventana
            if (done.compareAndSet(false, true)) {
                shell.popupClose(); // lo cerro el usuario sin terminar
            }
        });
        engine.load(ms.authorizationUrl());
        win.show();
    }

    /**
     * Redirect capturado: `?code=` → intercambio; `?error=` → Failure; sin
     * code ni error → cancelación silenciosa (paridad: Electron.js resuelve
     * "cancel" sin popup cuando el redirect no trae code).
     */
    private void onRedirect(String url, Microsoft ms) {
        if (url.contains("code=")) {
            String code = extractCode(url);
            ctx.exec(() -> finish(ms.exchangeCodeForToken(code)));
            return;
        }
        String error = queryParam(url, "error");
        if (error == null) {
            ctx.runLater(shell::popupClose);
            return;
        }
        String desc = queryParam(url, "error_description");
        JsonObject raw = new JsonObject();
        raw.addProperty("error", error);
        if (desc != null) {
            raw.addProperty("error_description", desc);
        }
        finish(new AuthOutcome.Failure(AuthError.of(error, "oauth2", raw, null)));
    }

    /** WebEngine caido (WebKit bloqueado por Microsoft?): navegador + pegar. */
    private void fallbackBrowserLogin(Microsoft ms) {
        ctx.launcherLog.error("login embebido: el WebEngine no cargo; fallback a navegador externo");
        shell.popupOpen("Iniciando sesion",
            "Por favor sea paciente...<br/>Inicia sesion en el navegador y pega aqui el codigo de la URL (code=).",
            "var(--color)", false, false, false);
        show(loginCodeTab);
        shell.openExternal(ms.authorizationUrl());
    }

    private static String queryParam(String url, String key) {
        int idx = url.indexOf(key + "=");
        if (idx < 0) {
            return null;
        }
        String rest = url.substring(idx + key.length() + 1);
        int amp = rest.indexOf('&');
        String value = amp >= 0 ? rest.substring(0, amp) : rest;
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return value;
        }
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
