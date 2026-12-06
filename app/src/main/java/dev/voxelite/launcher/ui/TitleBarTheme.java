package dev.voxelite.launcher.ui;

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
 * todavía no esté realizado.
 *
 * Un watcher ({@code Timeline}) releea el valor cada ~1 s y re-aplica el
 * atributo si el usuario cambió el tema del SO con el launcher abierto: el
 * atributo DWM es one-shot y Windows no lo actualiza solo (sin esto, el color
 * de la barra solo cambia al reiniciar la app).
 */
public final class TitleBarTheme {

    /** DWMWA_USE_IMMERSIVE_DARK_MODE: Win10 20H1+ y Win11. */
    private static final int DWMWA_USE_IMMERSIVE_DARK_MODE = 20;
    /** Mismo atributo en builds viejos de Win10 (1809/1909). */
    private static final int DWMWA_USE_IMMERSIVE_DARK_MODE_LEGACY = 19;

    /** Ancho mínimo (px) para distinguir la ventana principal del splash (400). */
    private static final int MIN_MAIN_WIDTH = 900;
    private static final int MAX_RETRY = 30; // ~3 s a 100 ms
    /** Intervalo de relectura del tema del SO para el watcher (ms). */
    private static final long POLL_INTERVAL_MS = 1000;

    /** Watcher que re-aplica el tema al cambiar el SO (null = aún no arrancó). */
    private static Timeline watcher;
    /** Último valor de dark aplicado (para detectar cambios). */
    private static boolean lastDark;

    private TitleBarTheme() {
    }

    /**
     * Aplica el tema del SO a la barra de título del stage. Diferido con retry:
     * el HWND nativo existe tras {@code show()} y {@code FindWindow} por título
     * requiere que el splash (mismo título) ya se haya cerrado.
     */
    public static void applyToStage(Stage stage) {
        if (!com.sun.jna.Platform.isWindows() || stage == null) {
            return;
        }
        Platform.runLater(() -> applyWithRetry(stage.getTitle(), 0));
    }

    private static void applyWithRetry(String title, int attempt) {
        WinDef.HWND hwnd = findMainWindow(title);
        if (hwnd != null) {
            apply(hwnd);
            startWatching(title);
            return;
        }
        if (attempt < MAX_RETRY) {
            PauseTransition retry = new PauseTransition(Duration.millis(100));
            retry.setOnFinished(e -> applyWithRetry(title, attempt + 1));
            retry.play();
        }
    }

    /** HWND de la ventana principal por título; descarta el splash por ancho. */
    private static WinDef.HWND findMainWindow(String title) {
        try {
            WinDef.HWND hwnd = User32.INSTANCE.FindWindow(null, title);
            if (hwnd == null) {
                return null;
            }
            WinDef.RECT rect = new WinDef.RECT();
            if (User32.INSTANCE.GetWindowRect(hwnd, rect) && (rect.right - rect.left) < MIN_MAIN_WIDTH) {
                return null; // splash (400px) todavía visible → reintentar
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

    /** Arranca (una sola vez) el watcher que re-aplica el tema si el SO cambia. */
    private static void startWatching(String title) {
        if (watcher != null) {
            return;
        }
        watcher = new Timeline(new KeyFrame(Duration.millis(POLL_INTERVAL_MS), e -> poll(title)));
        watcher.setCycleCount(Timeline.INDEFINITE);
        watcher.play();
    }

    /** Releea el tema del SO; si cambió respecto del último aplicado, lo re-aplica. */
    private static void poll(String title) {
        try {
            WinDef.HWND hwnd = findMainWindow(title);
            if (hwnd == null) {
                return; // todavía no hay HWND realized → esperar al próximo tick
            }
            boolean dark = isSystemDark();
            if (dark != lastDark) {
                lastDark = dark;
                setDwm(hwnd, dark);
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