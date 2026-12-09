package dev.voxelite.launcher.ui;

import javafx.animation.Interpolator;

/**
 * Curvas de easing Java-side (T5.1, Fase 5). JavaFX CSS no tiene
 * {@code transition}: las transiciones del original
 * ({@code --transition: all 0.5s cubic-bezier(1, 0.46, 0, 1.29)}) se hacen
 * con {@link javafx.animation.Timeline} + {@link javafx.animation.KeyValue}
 * usando estos interpoladores (los consume T5.10).
 *
 * <p>{@link #EASE} materializa el cubic-bezier del theme.json (bloque fx).
 * Implementación manual a propósito: el {@code Interpolator.SPLINE}
 * integrado de JavaFX rechaza puntos de control fuera de [0,1] (verificado
 * con sonda), así que la curva "spring" con y2 = 1.29 no se puede expresar
 * con él. Con y2 = 1.29 la curva hace <i>overshoot</i> (~1.05): es el
 * efecto del original, no un error.
 *
 * <p>El solver sigue el algoritmo de las curvas CSS (WebKit/Blink):
 * Newton-Raphson con fallback a bisección. El fallback importa acá: con
 * x1 = 1, x2 = 0 la derivada dx/dt = 3(2t−1)² se anula en t = 0.5, así que
 * Newton puede divergir o estancarse cerca de ese punto.
 */
public final class Ease {

    /** cubic-bezier(1, 0.46, 0, 1.29) del theme.json: el "spring" del original. */
    public static final Interpolator EASE = cubicBezier(Theme.easeCubicBezier());

    private Ease() {
    }

    /**
     * Construye un {@link Interpolator} cubic-bezier (igual que CSS:
     * P0 = (0,0), P3 = (1,1), P1 = (x1,y1), P2 = (x2,y2)).
     */
    public static Interpolator cubicBezier(double... cps) {
        if (cps.length != 4) {
            throw new IllegalArgumentException("cubic-bezier necesita 4 números (x1, y1, x2, y2)");
        }
        double x1 = cps[0];
        double y1 = cps[1];
        double x2 = cps[2];
        double y2 = cps[3];
        return new Interpolator() {
            @Override
            protected double curve(double t) {
                return sample(y1, y2, solve(x1, x2, t));
            }
        };
    }

    /** Resuelve x(t) = x para t (Newton + bisección; ver Javadoc de la clase). */
    private static double solve(double x1, double x2, double x) {
        if (x <= 0) {
            return 0;
        }
        if (x >= 1) {
            return 1;
        }
        double t = x;
        for (int i = 0; i < 8; i++) {
            double dx = sample(x1, x2, t) - x;
            if (Math.abs(dx) < 1e-7) {
                return t;
            }
            double derivative = sampleDerivative(x1, x2, t);
            if (Math.abs(derivative) < 1e-6) {
                // dx/dt ≈ 0 (aca: t = 0.5 con x1=1, x2=0) → Newton no sirve
                break;
            }
            t -= dx / derivative;
        }
        // fallback: bisección (x(t) es monótona creciente en [0,1])
        double lo = 0;
        double hi = 1;
        t = x;
        while (hi - lo > 1e-7) {
            double dx = sample(x1, x2, t);
            if (dx < x) {
                lo = t;
            } else {
                hi = t;
            }
            t = (lo + hi) / 2;
        }
        return t;
    }

    /** Bezier cúbica 1D con P0 = 0 y P3 = 1: B(t) = 3(1−t)²t·c1 + 3(1−t)t²·c2 + t³. */
    private static double sample(double c1, double c2, double t) {
        double u = 1 - t;
        return 3 * u * u * t * c1 + 3 * u * t * t * c2 + t * t * t;
    }

    /** Derivada dB/dt en forma de coeficientes (WebKit): (3·ax·t + 2·bx)·t + cx. */
    private static double sampleDerivative(double c1, double c2, double t) {
        double ax = 1 + 3 * c1 - 3 * c2;
        double bx = 3 * c2 - 6 * c1;
        double cx = 3 * c1;
        return (3 * ax * t + 2 * bx) * t + cx;
    }
}