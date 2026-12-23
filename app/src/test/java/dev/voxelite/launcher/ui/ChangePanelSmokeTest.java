package dev.voxelite.launcher.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.testfx.framework.junit5.ApplicationExtension;

import dev.voxelite.launcher.core.db.VdbDatabase;
import dev.voxelite.launcher.rpc.Presence;
import dev.voxelite.launcher.state.LauncherContext;
import dev.voxelite.launcher.ui.panels.Panel;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;

/**
 * T7.2: smoke de `changePanel(id)` — toggle de visibilidad de los roots por
 * styleClass + `activePanel` + `presence.setPage`. Paneles fake (sin WebView:
 * LoginPanel real no se construye en tests headless).
 */
@ExtendWith(ApplicationExtension.class)
class ChangePanelSmokeTest {

    @Test
    void changePanelMuestraSoloElRootPedido() throws Exception {
        LauncherContext ctx = new LauncherContext(new VdbDatabase(Files.createTempDirectory("vdb-t72")));
        ctx.presence = new Presence(); /* threads daemon; IPC sin Discord = no-op */
        AppShell shell = new AppShell(fxStage(), ctx);

        /* settings ya no es un panel (ventana propia, PLAN-SETTINGS S.1): el
           smoke prueba el mecanismo genérico con un panel fake neutral. */
        Panel home = fakePanel("home");
        Panel other = fakePanel("details");
        shell.panelList.add(home);
        shell.panelList.add(other);
        StackPane homeRoot = home.build();
        StackPane otherRoot = other.build();
        shell.panelRoots.add(homeRoot);
        shell.panelRoots.add(otherRoot);
        homeRoot.setVisible(true);

        shell.changePanel("details");

        String active = await(() -> shell.activePanel);
        assertEquals("details", active);
        assertTrue(otherRoot.isVisible());
        assertFalse(homeRoot.isVisible());
    }

    /** Stage/Scene solo se crean en la FX thread (el test worker no lo es). */
    private static Stage fxStage() throws InterruptedException {
        java.util.concurrent.atomic.AtomicReference<Stage> ref = new java.util.concurrent.atomic.AtomicReference<>();
        javafx.application.Platform.runLater(() -> ref.set(new Stage()));
        for (int i = 0; i < 200 && ref.get() == null; i++) {
            Thread.sleep(25);
        }
        if (ref.get() == null) {
            throw new AssertionError("no se creó el Stage en 5s");
        }
        return ref.get();
    }

    /** Drena la FX thread (changePanel corre vía runLater). */
    private static String await(java.util.function.Supplier<String> getter) throws InterruptedException {
        for (int i = 0; i < 200; i++) {
            String value = getter.get();
            if (value != null) {
                return value;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("changePanel no drenó en 5s");
    }

    private static Panel fakePanel(String id) {
        return new Panel() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public StackPane build() {
                StackPane root = new StackPane();
                root.getStyleClass().add(id);
                return root;
            }

            @Override
            public void attach(LauncherContext ctx, AppShell shell) {
            }
        };
    }
}