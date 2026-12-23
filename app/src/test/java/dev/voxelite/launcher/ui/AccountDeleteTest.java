package dev.voxelite.launcher.ui;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.testfx.framework.junit5.ApplicationExtension;

import com.google.gson.JsonObject;

import dev.voxelite.launcher.core.db.VdbDatabase;
import dev.voxelite.launcher.rpc.Presence;
import dev.voxelite.launcher.state.LauncherContext;
import dev.voxelite.launcher.ui.panels.SettingsPanel;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import org.testfx.api.FxRobot;

/**
 * Repro del delete de cuenta desde el boton de la fila (menu Cuentas):
 * click en el glyph .delete-profile debe quitar la fila del FlowPane y borrar
 * la cuenta del .vdb (db temporal; el userData real no se toca).
 */
@ExtendWith(ApplicationExtension.class)
class AccountDeleteTest {

    @Test
    void clickDeleteQuitaFilaYBorraCuenta() throws Exception {
        Path tmp = Files.createTempDirectory("vdb-delete");
        LauncherContext ctx = new LauncherContext(new VdbDatabase(tmp.resolve("db")));
        ctx.seedConfigClient();
        ctx.presence = new Presence();
        AppShell shell = new AppShell(fxStage(), ctx);

        SettingsPanel panel = new SettingsPanel();
        StackPane root = panel.build();
        panel.attach(ctx, shell);

        Stage stage = fxStage();
        javafx.application.Platform.runLater(() -> {
            stage.setScene(new Scene(root, 1280, 720));
            stage.show();
        });
        for (int i = 0; i < 200 && !stage.isShowing(); i++) {
            Thread.sleep(25);
        }
        // solo la pagina Cuentas visible (como hace openSettingsWindow), si no
        // el StackPane apila las demas paginas encima y interceptan el click
        panel.selectPage("account");
        for (int i = 0; i < 200 && panel.pageVisible("launcher"); i++) {
            Thread.sleep(25);
        }

        // cuenta de prueba en el .vdb temporal + fila renderizada
        JsonObject account = new JsonObject();
        account.addProperty("ID", 1);
        account.addProperty("name", "test-del");
        account.addProperty("uuid", "uuid-test-del");
        JsonObject stored = ctx.db.createData("accounts", account);
        shell.addAccount(stored);

        for (int i = 0; i < 200 && panel.accountsList().getChildren().isEmpty(); i++) {
            Thread.sleep(25);
        }
        assertTrue(!panel.accountsList().getChildren().isEmpty(), "la fila de cuenta se renderizo");

        Node row = panel.accountsList().getChildren().get(0);
        Node delete = null;
        for (Node child : ((javafx.scene.Parent) row).getChildrenUnmodifiable()) {
            if (child.getStyleClass().contains("delete-profile")) {
                delete = child;
            }
        }
        assertTrue(delete != null, "la fila tiene el boton delete-profile");

        FxRobot robot = new FxRobot();
        robot.clickOn(delete);

        // deleteAccount corre en el worker (ctx.exec) → borra del .vdb + quita fila
        boolean rowGone = false;
        for (int i = 0; i < 200 && !rowGone; i++) {
            rowGone = panel.accountsList().getChildren().isEmpty();
            if (!rowGone) {
                Thread.sleep(25);
            }
        }
        boolean selected = row.getStyleClass().contains("account-select");
        assertTrue(rowGone, "el click en delete quita la fila (selected=" + selected + ")");

        Optional<JsonObject> remaining = ctx.db.readData("accounts", 1);
        assertTrue(remaining.isEmpty(), "el click en delete borra la cuenta del .vdb");
    }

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
}