package dev.voxelite.launcher.ui;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import javafx.scene.paint.Color;

/**
 * Design tokens en runtime (T5.1, Fase 5): carga {@code /css/theme.json},
 * el espejo verbatim de {@code theme.css} del launcher original (fuente de
 * verdad; el CSS JavaFX se sirve de {@code /css/base.css}, GENERADO desde el
 * mismo archivo por {@code :app:generateBaseCss}).
 *
 * <p>El lado CSS consume los tokens como looked-up colors (`.root` en
 * base.css — {@code :root} NO matchea el scene root en JavaFX 21, verificado
 * con sonda). Este loader es para el lado Java: colores crudos
 * ({@link #paint}), familia de fuentes y la curva de transición que
 * {@link Ease#EASE} materializa.
 *
 * <p>Fallo rápido: si theme.json falta o está corrupto, la clase falla en el
 * primer acceso (IllegalStateException) — mejor que un launcher con colores
 * default silenciosos.
 */
public final class Theme {

    private static final Map<String, Object> TOKENS = load();

    private Theme() {
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> load() {
        try (InputStream in = Theme.class.getResourceAsStream("/css/theme.json")) {
            if (in == null) {
                throw new IllegalStateException("Falta /css/theme.json en el classpath");
            }
            Type type = new TypeToken<Map<String, Object>>() { }.getType();
            Map<String, Object> tokens = new Gson().fromJson(
                    new InputStreamReader(in, StandardCharsets.UTF_8), type);
            if (tokens == null) {
                throw new IllegalStateException("/css/theme.json vacío o inválido");
            }
            return tokens;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo leer /css/theme.json", e);
        }
    }

    /** Valor crudo del token (String), verbatim como está en theme.json. */
    public static String raw(String token) {
        Object value = TOKENS.get(token);
        if (value == null) {
            throw new IllegalArgumentException("Token desconocido en theme.json: " + token);
        }
        return String.valueOf(value);
    }

    /** Color JavaFX desde el token (acepta #rgb/#rrggbb/#rrggbbaa/rgb()/rgba()). */
    public static Color paint(String token) {
        return Color.web(raw(token));
    }

    /** Familia de fuentes JavaFX-ready (bloque fx; JavaFX no entiende system-ui etc.). */
    public static String fontFamily() {
        return fxString("font-family");
    }

    /** Duración de la transición del original en ms (`--transition: all 0.5s …`). */
    public static long easeDurationMs() {
        return fxNumber("ease-duration-ms").longValue();
    }

    /** Los 4 números del cubic-bezier de `--transition` (x1, y1, x2, y2). */
    public static double[] easeCubicBezier() {
        Object value = fx().get("ease-cubic-bezier");
        if (!(value instanceof List<?> list) || list.size() != 4) {
            throw new IllegalStateException("theme.json: fx.ease-cubic-bezier debe ser una lista de 4 números");
        }
        double[] cps = new double[4];
        for (int i = 0; i < 4; i++) {
            cps[i] = ((Number) list.get(i)).doubleValue();
        }
        return cps;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> fx() {
        Object fx = TOKENS.get("fx");
        if (!(fx instanceof Map<?, ?> map)) {
            throw new IllegalStateException("theme.json: falta el bloque 'fx'");
        }
        return (Map<String, Object>) map;
    }

    private static String fxString(String key) {
        Object value = fx().get(key);
        if (value == null) {
            throw new IllegalStateException("theme.json: falta fx." + key);
        }
        return String.valueOf(value);
    }

    private static Number fxNumber(String key) {
        Object value = fx().get(key);
        if (!(value instanceof Number number)) {
            throw new IllegalStateException("theme.json: fx." + key + " debe ser un número");
        }
        return number;
    }
}