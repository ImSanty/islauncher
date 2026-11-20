package dev.voxelite.launcher;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;

/**
 * Shell provisional de la Fase 0 (T0.2). En la Fase 4 se reemplaza por el
 * shell real: splash, main window y consola como stages singleton.
 */
public class LauncherApp extends Application {

    public static String appVersion() {
        return System.getProperty("app.version", "dev");
    }

    @Override
    public void start(Stage stage) {
        StackPane root = new StackPane();
        root.setStyle("-fx-background-color: #292929;");

        Scene scene = new Scene(root, 1280, 720);
        stage.setTitle("VoxeliteLauncher v" + appVersion());
        stage.setScene(scene);
        stage.setMinWidth(980);
        stage.setMinHeight(552);
        stage.show();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
