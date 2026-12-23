package dev.voxelite.launcher.ui;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import javafx.animation.Interpolator;
import javafx.animation.ScaleTransition;
import javafx.animation.TranslateTransition;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.util.Duration;

/**
 * T5.10: motion hover/press del original. Sus botones/cards aplican
 * {@code transform: translateY(-4px)} en hover y {@code translateY(2px)
 * scale(0.96)} en press con transiciones de 0.3–0.35s {@code ease}
 * (settings.css/home.css/login.css); el {@code --transition} spring de
 * theme.css nunca se usa en el original (token muerto, T5.1 lo volcó igual).
 * JavaFX no tiene transitions CSS: {@link TranslateTransition} +
 * {@link ScaleTransition} con {@code SPLINE(0.25, 0.1, 0.25, 1)} (el ease de
 * CSS). El {@code brightness(1.05/0.95)} se omite: los hovers del CSS ya
 * aclaran el fondo. {@link #reveal(Node)} replica el {@code logReveal} de
 * console.css (opacity 0→1 + translateY 6px→0 en 220ms ease).
 */
public final class Motion {

    /** Clases clicables del port que reciben motion; {@link Button} va por tipo. */
    /* Las filas de cuenta (.account/.delete-profile) quedan fuera del lift:
       son items de lista que empiezan en el borde del viewport del scroll → el
       translateY(-4) del hover las recorta por arriba (cliping, reportado
       2026-12-23). Su feedback es solo el hover de CSS (fondo/borde). */
    private static final Set<String> CLICKABLE = Set.of(
            "settings-btn", "player-head", "play-instance", "instance-select",
            "close-popup", "instance-elements", "settings-nav-item", "credit-item",
            "console-btn", "rpc-btn",
            "close-btn", "max-files-btn", "size-btn", "java-path-btn",
            "tile-play", /* chip de play: hover/press con respuesta */
            "tile"); /* tile completo de instancia: hover/press con respuesta */

    private static final Interpolator EASE = Interpolator.SPLINE(0.25, 0.1, 0.25, 1);

    private static final Map<Node, TranslateTransition> TRANSLATES = new HashMap<>();
    private static final Map<Node, ScaleTransition> SCALES = new HashMap<>();
    private static final Map<Node, Boolean> HOVER = new HashMap<>();

    private Motion() {
    }

    /** Recorre el grafo y engancha hover/press a botones y clases clicables. */
    public static void attachAll(Node node) {
        if (isInteractive(node)) {
            hook(node);
        }
        if (node instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                attachAll(child);
            }
        }
    }

    private static boolean isInteractive(Node n) {
        if (n instanceof Button) {
            return true;
        }
        for (String c : CLICKABLE) {
            if (n.getStyleClass().contains(c)) {
                return true;
            }
        }
        return false;
    }

    private static void hook(Node n) {
        if (n.getStyleClass().contains("tile")) {
            /* tile completo (card + nombre + subtítulo): escala, no translate
               — el lift de 4px apenas se percibe y el fondo hover es sutil. */
            n.setOnMouseEntered(e -> {
                HOVER.put(n, true);
                move(n, 0, 1.04);
            });
            n.setOnMouseExited(e -> {
                HOVER.put(n, false);
                move(n, 0, 1);
            });
            n.setOnMousePressed(e -> move(n, 0, 0.97));
            n.setOnMouseReleased(e -> move(n, 0, Boolean.TRUE.equals(HOVER.get(n)) ? 1.04 : 1));
            return;
        }
        if (n.getStyleClass().contains("tile-play")) {
            /* chip de tile: feedback por escala (crecer en hover, achicar en
               press). En 28px el translateY apenas se percibe y achicar 4% es
               ~1px: sin escala no hay respuesta legible a la interacción. */
            n.setOnMouseEntered(e -> {
                HOVER.put(n, true);
                move(n, 0, 1.15);
            });
            n.setOnMouseExited(e -> {
                HOVER.put(n, false);
                move(n, 0, 1);
            });
            n.setOnMousePressed(e -> move(n, 0, 0.88));
            n.setOnMouseReleased(e -> move(n, 0, Boolean.TRUE.equals(HOVER.get(n)) ? 1.15 : 1));
            return;
        }
        n.setOnMouseEntered(e -> {
            HOVER.put(n, true);
            move(n, -4, 1);
        });
        n.setOnMouseExited(e -> {
            HOVER.put(n, false);
            move(n, 0, 1);
        });
        n.setOnMousePressed(e -> move(n, 2, 0.96));
        n.setOnMouseReleased(e -> move(n, Boolean.TRUE.equals(HOVER.get(n)) ? -4 : 0, 1));
    }

    private static void move(Node n, double ty, double scale) {
        TranslateTransition t = TRANSLATES.computeIfAbsent(n, key -> {
            TranslateTransition tt = new TranslateTransition();
            tt.setNode(key);
            return tt;
        });
        t.stop();
        t.setDuration(Duration.millis(350));
        t.setInterpolator(EASE);
        t.setToY(ty);
        t.play();

        ScaleTransition s = SCALES.computeIfAbsent(n, key -> {
            ScaleTransition ss = new ScaleTransition();
            ss.setNode(key);
            return ss;
        });
        s.stop();
        s.setDuration(Duration.millis(350));
        s.setInterpolator(EASE);
        s.setToX(scale);
        s.setToY(scale);
        s.play();
    }

    /** {@code logReveal} de console.css: fade-in + subida 6px en 220ms ease. */
    public static void reveal(Node n) {
        n.setOpacity(0);
        TranslateTransition t = new TranslateTransition(Duration.millis(220), n);
        t.setFromY(6);
        t.setToY(0);
        t.setInterpolator(EASE);
        t.play();
        javafx.animation.FadeTransition f = new javafx.animation.FadeTransition(Duration.millis(220), n);
        f.setFromValue(0);
        f.setToValue(1);
        f.setInterpolator(EASE);
        f.play();
    }
}