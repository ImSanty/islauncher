package dev.voxelite.launcher.ui;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import javafx.scene.image.Image;

/**
 * Sondeo de iconos (PLAN-SETTINGS S.4): JavaFX 21 en este runtime NO tiene
 * loader de SVG ("No loader for image data", verificado 2026-12-23) → los
 * iconos del sidebar de settings viajan como PNG rasterizado (Java2D, 96x96).
 * El load de `Image` es async → se espera a que termine antes de asertar.
 */
class IconLoadProbeTest {

    @Test
    void iconosDelSidebarCargan() throws Exception {
        for (String name : new String[] { "settings-user", "settings-sliders", "settings-coffee",
            "settings-heart" }) {
            Image image = ImageUtil.icon(name);
            long end = System.currentTimeMillis() + 3000;
            while (!image.isError() && image.getProgress() < 1.0 && System.currentTimeMillis() < end) {
                Thread.sleep(50);
            }
            assertTrue(!image.isError(), name + ".png no cargo: " + image.getException());
            assertTrue(image.getWidth() > 0, name + ".png sin ancho");
        }
    }
}