package dev.voxelite.launcher.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.testfx.framework.junit5.ApplicationExtension;

import javafx.scene.layout.StackPane;

/**
 * T7.2: smoke del popup (paridad `popup.js`): open tiñe SOLO el content
 * (`red` → #e21212), title en UPPERCASE, `<br>` → \n; close oculta; OK sin
 * exit cierra. Headless (Monocle) vía TestFX.
 */
@ExtendWith(ApplicationExtension.class)
class PopupSmokeTest {

    @Test
    void openTintaSoloContentTitleUppercaseYCloseOculta() {
        Popup popup = Popup.create();
        StackPane root = popup.root();
        assertFalse(root.isVisible(), "el popup nace oculto");

        popup.open("Error", "linea uno<br/>linea dos", "red", true, true, false);

        assertTrue(root.isVisible());
        assertEquals("ERROR", popup.titleLabel().getText(), "title en UPPERCASE (JavaFX no tiene text-transform)");
        assertEquals("linea uno\nlinea dos", popup.contentLabel().getText());
        assertTrue(popup.contentLabel().getStyle().contains("#e21212"),
            "content tiñido con el color del original: " + popup.contentLabel().getStyle());

        popup.close();
        assertFalse(root.isVisible());
    }

    @Test
    void okSinExitCierraElPopup() {
        Popup popup = Popup.create();
        popup.root();
        popup.open("Error", "x", "red", true, true, false);
        popup.okButton().fire();
        assertFalse(popup.root().isVisible(), "OK con exit=false cierra");
    }

    @Test
    void htmlToTextConvierteBrYRecortaTags() {
        assertEquals("a\nb", Popup.htmlToText("a</br>b"));
        assertEquals("a\nb", Popup.htmlToText("a<br/>b"));
        assertEquals("a\nb", Popup.htmlToText("a<br>b"));
        assertEquals("ab", Popup.htmlToText("<b>a</b>b"));
        assertEquals("", Popup.htmlToText(null));
    }
}