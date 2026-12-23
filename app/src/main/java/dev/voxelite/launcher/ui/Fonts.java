package dev.voxelite.launcher.ui;

import java.net.URL;
import java.util.Map;

import javafx.scene.control.Label;
import javafx.scene.text.Font;

/**
 * Fuentes de iconos (T5.2, Fase 5). El original las cargaba con CSS
 * {@code @font-face} (font.css): familias 'Icons' (Icons.woff2) y
 * 'Social-icons' (social-icons.woff2), con el glyph asignado por clase
 * (`.icon-close:before { content: "\e90e" }` etc.).
 *
 * <p>JavaFX no soporta {@code @font-face} ni pseudo-elementos {@code :before},
 * y tampoco carga woff2 → los woff2 se convirtieron a ttf con fonttools
 * (necesita brotli para woff2) y su name table se renombró a las familias
 * del original: los nombres internos eran 'icomoon' y 'Iconify Explorer
 * Font', y sin el rename el CSS no podría referenciar los nombres literales
 * del original. El glyph va directo en el texto del {@link Label} y la
 * familia se asigna con {@code -fx-font-family} en app.css (las clases se
 * enumeran — JavaFX CSS no tiene selectores de prefijo como
 * {@code [class^="icon-"]}).
 *
 * <p>El mapping de abajo espeja verbatim el font.css del original. Los
 * iconos sociales (discord, github, …) en el original eran background-images
 * SVG; acá las tarjetas de créditos usan los glyphs equivalentes del cmap del
 * SocialIcons.ttf (el font bundleado los trae aunque el original no los usaba).
 */
public final class Fonts {

    /** Clases {@code icon-*} → glyph (codepoint del font.css del original). */
    private static final Map<String, String> GLYPHS = Map.ofEntries(
            Map.entry("icon-close", "\ue90e"),
            Map.entry("icon-minimize", "\ue90b"),
            Map.entry("icon-maximize", "\ue90c"),
            Map.entry("icon-restore-down", "\ue90d"),
            Map.entry("icon-account-add", "\ue901"),
            Map.entry("icon-account-delete", "\ue902"),
            Map.entry("icon-settings", "\ue909"),
            Map.entry("icon-monitor", "\ue90a"),
            // del font 'Social-icons' (glyphs del cmap del ttf bundleado):
            // arrow E002, discord E001, github E004, youtube-play E00A.
            Map.entry("icon-arrow", "\ue002"),
            Map.entry("icon-discord", "\ue001"),
            Map.entry("icon-github", "\ue004"),
            Map.entry("icon-youtube", "\ue00a"));

    private static Font icons;
    private static Font socialIcons;
    private static boolean consoleFonts;

    private Fonts() {
    }

    /**
     * Carga las fuentes de iconos (idempotente). Lo llama
     * {@code LauncherApp.start()} antes de crear cualquier ventana;
     * {@link #iconLabel(String)} también lo garantiza (para paths que no
     * pasan por start, p.ej. el harness e2e).
     *
     * <p>T1.3 (PLAN-OPTIMIZACION): las fuentes de la consola YA NO se cargan
     * acá — son 6 ttf (~480 KB) que solo se usan en {@code ConsoleWindow} →
     * carga perezosa vía {@link #loadConsoleFonts()} (arranque más liviano).
     * El original las importaba de Google Fonts (Space Grotesk 400/500/600 +
     * JetBrains Mono 400/500/600, no bundleadas); acá se instanciaron
     * estáticos desde los variables de google/fonts con
     * {@code fontTools.varLib.instancer} (JavaFX no instancia variables: cada
     * peso es un ttf propio) y las licencias OFL viajan en
     * {@code resources/fonts/}.
     */
    public static synchronized void load() {
        if (icons == null) {
            icons = loadOrFail("/fonts/Icons.ttf");
        }
        if (socialIcons == null) {
            socialIcons = loadOrFail("/fonts/SocialIcons.ttf");
        }
    }

    /**
     * T1.3: fuentes de la consola (perezosa — la llama {@code ConsoleWindow}
     * al construirse). Idempotente.
     */
    public static synchronized void loadConsoleFonts() {
        if (consoleFonts) {
            return;
        }
        loadOrFail("/fonts/SpaceGrotesk-Regular.ttf");
        loadOrFail("/fonts/SpaceGrotesk-Medium.ttf");
        loadOrFail("/fonts/SpaceGrotesk-SemiBold.ttf");
        loadOrFail("/fonts/JetBrainsMono-Regular.ttf");
        loadOrFail("/fonts/JetBrainsMono-Medium.ttf");
        loadOrFail("/fonts/JetBrainsMono-SemiBold.ttf");
        consoleFonts = true;
    }

    private static Font loadOrFail(String resource) {
        URL url = Fonts.class.getResource(resource);
        if (url == null) {
            throw new IllegalStateException("Falta la fuente " + resource + " en el classpath");
        }
        Font font = Font.loadFont(url.toExternalForm(), 12);
        if (font == null) {
            throw new IllegalStateException("No se pudo cargar la fuente " + resource
                    + " (revisar el log de warnings de JavaFX: ttf dañado o familia no registrada)");
        }
        return font;
    }

    /** El glyph de una clase {@code icon-*}; falla si no existe en el font.css original. */
    public static String glyph(String iconClass) {
        String glyph = GLYPHS.get(iconClass);
        if (glyph == null) {
            throw new IllegalArgumentException("Clase de icono desconocida: " + iconClass);
        }
        return glyph;
    }

    /**
     * {@link Label} con el glyph y la clase de estilo {@code icon-*} (la
     * familia la asigna app.css vía {@code -fx-font-family}). El llamador
     * puede sumarle clases propias (p.ej. "add-profile").
     */
    public static Label iconLabel(String iconClass) {
        load();
        Label label = new Label(glyph(iconClass));
        label.getStyleClass().add(iconClass);
        return label;
    }

    /** Familia 'Icons' (botones de frame, settings, cuentas). */
    public static Font icons() {
        load();
        return icons;
    }

    /** Familia 'Social-icons' (la flecha del selector de instancia / credits). */
    public static Font socialIcons() {
        load();
        return socialIcons;
    }
}