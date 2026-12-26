package dev.voxelite.launcher.ui;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinReg;
import com.sun.jna.ptr.IntByReference;

import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Barra de título nativa según el tema del SO (dark/light mode de Windows).
 * Toda ventana con barra nativa pasa por {@link #applyToStage(Stage)}: la
 * ventana principal, la consola de juego y cualquier ventana que agreguemos.
 *
 * Lee {@code HKCU\SOFTWARE\Microsoft\Windows\CurrentVersion\Themes\Personalize
 * \AppsUseLightTheme} (0 = oscuro, 1 = claro) y aplica
 * {@code DWMWA_USE_IMMERSIVE_DARK_MODE} al HWND del stage vía
 * {@code DwmSetWindowAttribute} (atributo 20 en Win10 20H1+/Win11; fallback 19
 * en Win10 1809–1909). Windows-only; cualquier fallo degrada a no-op (la barra
 * conserva el color default del SO).
 *
 * El HWND se resuelve con {@code FindWindow} por el título del stage (mismo
 * patrón que {@code TaskbarProgress}). Se aplica diferido ({@code runLater}):
 * {@code AppShell.init()} corre dentro del {@code runLater} que luego cierra el
 * splash (mismo título "VoxeliteLauncher"), así que al ejecutarse el splash ya
 * está cerrado y el HWND nativo existe. El retry cubre el caso de que el HWND
 * todavía no esté realizado y descarta ventanas con el mismo título pero más
 * angostas que el mínimo del stage (splash 400 vs main min 980).
 *
 * Un watcher ({@code Timeline}) releea el valor cada ~1 s y re-aplica el
 * atributo a TODAS las ventanas registradas si el usuario cambió el tema del
 * SO con el launcher abierto: el atributo DWM es one-shot y Windows no lo
 * actualiza solo (sin esto, el color de la barra solo cambia al reiniciar la
 * app).
 */
public final class TitleBarTheme {

    /** DWMWA_USE_IMMERSIVE_DARK_MODE: Win10 20H1+ y Win11. */
    private static final int DWMWA_USE_IMMERSIVE_DARK_MODE = 20;
    /** Mismo atributo en builds viejos de Win10 (1809/1909). */
    private static final int DWMWA_USE_IMMERSIVE_DARK_MODE_LEGACY = 19;
    /** DWMWA_WINDOW_CORNER_PREFERENCE: puntas redondeadas (Win11 22000+). */
    private static final int DWMWA_WINDOW_CORNER_PREFERENCE = 33;
    /** DWMWCP_ROUND: siempre redondeada (el default de las ventanas decoradas
        de Win11; las sin barra —splash— lo necesitan explícito). */
    private static final int DWMWCP_ROUND = 2;

    /** SetWindowPos: no mover / no redimensionar (solo z-order). */
    private static final int SWP_NOMOVE = 0x0002;
    private static final int SWP_NOSIZE = 0x0001;
    /** HWND_TOPMOST / HWND_NOTOPMOST (JNA 5.14 no los expone → se construyen). */
    private static final WinDef.HWND HWND_TOPMOST = new WinDef.HWND(Pointer.createConstant(-1L));
    private static final WinDef.HWND HWND_NOTOPMOST = new WinDef.HWND(Pointer.createConstant(-2L));

    private static final int MAX_RETRY = 30; // ~3 s a 100 ms
    /** Intervalo de relectura del tema del SO para el watcher (ms). */
    private static final long POLL_INTERVAL_MS = 1000;

    /**
     * Ventanas registradas: título → ancho mínimo del stage. El ancho
     * desambigua cuando dos stages comparten título (splash y main son ambos
     * "VoxeliteLauncher"): FindWindow no debe devolver el splash (400px)
     * cuando se busca la ventana principal (min 980). Cada ventana que pasa
     * por applyToStage entra acá y el watcher la repinta si cambia el tema.
     */
    private static final Map<String, Integer> REGISTERED = new ConcurrentHashMap<>();

    /** Watcher que re-aplica el tema al cambiar el SO (null = aún no arrancó). */
    private static Timeline watcher;
    /** Último valor de dark aplicado (para detectar cambios). */
    private static boolean lastDark;

    private TitleBarTheme() {
    }

    /**
     * Aplica el tema del SO a la barra de título del stage y lo registra para
     * el watcher (cualquier ventana con barra nativa: principal, consola,
     * futuras). Diferido con retry: el HWND nativo existe tras {@code show()}
     * y {@code FindWindow} por título requiere que el splash (mismo título)
     * ya se haya cerrado.
     */
    public static void applyToStage(Stage stage) {
        if (!com.sun.jna.Platform.isWindows() || stage == null) {
            return;
        }
        String title = stage.getTitle();
        if (title == null || title.isEmpty()) {
            return; // sin título no hay HWND que encontrar
        }
        REGISTERED.put(title, (int) Math.max(0, stage.getMinWidth()));
        Platform.runLater(() -> applyWithRetry(title, 0));
    }

    private static void applyWithRetry(String title, int attempt) {
        WinDef.HWND hwnd = findHwnd(title);
        if (hwnd != null) {
            apply(hwnd);
            startWatching();
            return;
        }
        if (attempt < MAX_RETRY) {
            PauseTransition retry = new PauseTransition(Duration.millis(100));
            retry.setOnFinished(e -> applyWithRetry(title, attempt + 1));
            retry.play();
        }
    }

    /** HWND por título; descarta ventanas más angostas que el mínimo registrado. */
    private static WinDef.HWND findHwnd(String title) {
        try {
            WinDef.HWND hwnd = User32.INSTANCE.FindWindow(null, title);
            if (hwnd == null) {
                return null;
            }
            int minWidth = REGISTERED.getOrDefault(title, 0);
            if (minWidth > 0) {
                WinDef.RECT rect = new WinDef.RECT();
                if (User32.INSTANCE.GetWindowRect(hwnd, rect)
                        && (rect.right - rect.left) < minWidth) {
                    return null; // otra ventana con el título más angosta → reintentar
                }
            }
            return hwnd;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void apply(WinDef.HWND hwnd) {
        boolean dark = isSystemDark();
        lastDark = dark;
        setDwm(hwnd, dark);
    }

    private static void setDwm(WinDef.HWND hwnd, boolean dark) {
        try {
            IntByReference value = new IntByReference(dark ? 1 : 0);
            Pointer handle = hwnd.getPointer();
            int hr = Dwm.INSTANCE.DwmSetWindowAttribute(handle, DWMWA_USE_IMMERSIVE_DARK_MODE, value, 4);
            if (hr != 0) {
                Dwm.INSTANCE.DwmSetWindowAttribute(handle, DWMWA_USE_IMMERSIVE_DARK_MODE_LEGACY, value, 4);
            }
        } catch (Throwable ignore) {
            // no-op: la barra conserva el color default del SO
        }
    }

    /**
     * Redondea las puntas de una ventana SIN barra nativa (splash/update) vía
     * {@code DWMWA_WINDOW_CORNER_PREFERENCE}, igual que las decoradas de Win11
     * (feedback 2026-12-25: el splash quedaba cuadrado). {@code maxWidth}
     * desambigua el título compartido con la principal (splash 400 vs main min
     * 980): solo se redondea la ventana más angosta que el máximo.
     */
    public static void roundCorners(Stage stage, int maxWidth) {
        if (!com.sun.jna.Platform.isWindows() || stage == null) {
            return;
        }
        String title = stage.getTitle();
        if (title == null || title.isEmpty()) {
            return;
        }
        Platform.runLater(() -> roundWithRetry(title, maxWidth, 0));
    }

    private static void roundWithRetry(String title, int maxWidth, int attempt) {
        WinDef.HWND hwnd = findNarrowHwnd(title, maxWidth);
        if (hwnd != null) {
            setCornerRound(hwnd);
            return;
        }
        if (attempt < MAX_RETRY) {
            PauseTransition retry = new PauseTransition(Duration.millis(100));
            retry.setOnFinished(e -> roundWithRetry(title, maxWidth, attempt + 1));
            retry.play();
        }
    }

    /** HWND por título, solo si es más angosta que maxWidth (descarta la main). */
    private static WinDef.HWND findNarrowHwnd(String title, int maxWidth) {
        try {
            WinDef.HWND hwnd = User32.INSTANCE.FindWindow(null, title);
            if (hwnd == null) {
                return null;
            }
            WinDef.RECT rect = new WinDef.RECT();
            if (User32.INSTANCE.GetWindowRect(hwnd, rect)
                    && (rect.right - rect.left) > maxWidth) {
                return null;
            }
            return hwnd;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void setCornerRound(WinDef.HWND hwnd) {
        try {
            IntByReference value = new IntByReference(DWMWCP_ROUND);
            Dwm.INSTANCE.DwmSetWindowAttribute(hwnd.getPointer(),
                DWMWA_WINDOW_CORNER_PREFERENCE, value, 4);
        } catch (Throwable ignore) {
            // no-op: Win < 11 conserva puntas cuadradas
        }
    }

    /**
     * Lleva una ventana al frente de todas las demás al lanzarse (feedback
     * 2026-12-25: al abrirla desde cmd quedaba detrás de cualquier app). El
     * truco TOPMOST→NOTOPMOST via SetWindowPos fuerza el z-order aunque
     * SetForegroundWindow esté restringido (process recién lanzado sin input).
     * minWidth desambigua el título compartido splash/main (main ≥ min).
     */
    public static void bringToFront(Stage stage) {
        if (!com.sun.jna.Platform.isWindows() || stage == null) {
            return;
        }
        String title = stage.getTitle();
        if (title == null || title.isEmpty()) {
            return;
        }
        stage.toFront();
        stage.requestFocus();
        int minWidth = (int) Math.max(0, stage.getMinWidth());
        Platform.runLater(() -> frontWithRetry(title, minWidth, 0));
    }

    private static void frontWithRetry(String title, int minWidth, int attempt) {
        WinDef.HWND hwnd = findHwndByMinWidth(title, minWidth);
        if (hwnd != null) {
            forceForeground(hwnd);
            return;
        }
        if (attempt < MAX_RETRY) {
            PauseTransition retry = new PauseTransition(Duration.millis(100));
            retry.setOnFinished(e -> frontWithRetry(title, minWidth, attempt + 1));
            retry.play();
        }
    }

    /** HWND por título, solo si es al menos tan angosta como minWidth. */
    private static WinDef.HWND findHwndByMinWidth(String title, int minWidth) {
        try {
            WinDef.HWND hwnd = User32.INSTANCE.FindWindow(null, title);
            if (hwnd == null) {
                return null;
            }
            if (minWidth > 0) {
                WinDef.RECT rect = new WinDef.RECT();
                if (User32.INSTANCE.GetWindowRect(hwnd, rect)
                        && (rect.right - rect.left) < minWidth) {
                    return null; // más angosta (splash) → reintentar
                }
            }
            return hwnd;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void forceForeground(WinDef.HWND hwnd) {
        try {
            User32.INSTANCE.SetWindowPos(hwnd, HWND_TOPMOST, 0, 0, 0, 0,
                SWP_NOMOVE | SWP_NOSIZE);
            User32.INSTANCE.SetWindowPos(hwnd, HWND_NOTOPMOST, 0, 0, 0, 0,
                SWP_NOMOVE | SWP_NOSIZE);
            User32.INSTANCE.SetForegroundWindow(hwnd);
        } catch (Throwable ignore) {
            // no-op: la ventana queda donde esté (z-order default del SO)
        }
    }

    /** Arranca (una sola vez) el watcher que re-aplica el tema si el SO cambia. */
    private static void startWatching() {
        if (watcher != null) {
            return;
        }
        watcher = new Timeline(new KeyFrame(Duration.millis(POLL_INTERVAL_MS), e -> poll()));
        watcher.setCycleCount(Timeline.INDEFINITE);
        watcher.play();
    }

    /** Releea el tema del SO; si cambió, lo re-aplica a todas las ventanas registradas. */
    private static void poll() {
        try {
            boolean dark = isSystemDark();
            if (dark == lastDark) {
                return; // sin cambio de tema → no-op
            }
            lastDark = dark;
            for (String title : REGISTERED.keySet()) {
                WinDef.HWND hwnd = findHwnd(title);
                if (hwnd != null) {
                    setDwm(hwnd, dark);
                }
            }
        } catch (Throwable ignore) {
            // no-op
        }
    }

    /** true si el SO está en modo oscuro para apps ({@code AppsUseLightTheme == 0}). */
    private static boolean isSystemDark() {
        try {
            int appsUseLightTheme = Advapi32Util.registryGetIntValue(
                WinReg.HKEY_CURRENT_USER,
                "SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
                "AppsUseLightTheme");
            return appsUseLightTheme == 0;
        } catch (Throwable t) {
            return false; // sin valor legible → claro (default de Windows)
        }
    }

    private interface Dwm extends Library {
        Dwm INSTANCE = Native.load("dwmapi", Dwm.class);

        int DwmSetWindowAttribute(Pointer hwnd, int attribute, IntByReference pvAttribute, int cbAttribute);
    }
}