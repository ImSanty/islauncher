package dev.voxelite.launcher.ui.panels;

import javafx.scene.layout.StackPane;

import dev.voxelite.launcher.state.LauncherContext;
import dev.voxelite.launcher.ui.AppShell;

/**
 * Panel del shell (T4.4, paneles de `panels/`): UI en código Java puro (decisión
 * del 2026-11-28, sin FXML). `id()` es el nombre del panel (`login`/`home`/
 * `settings`) usado por `changePanel`; `build()` construye el root y `attach`
 * cablea el panel con el contexto y el shell (equivalente al `init(config)` del
 * original; config ya está en `ctx.config`).
 */
public interface Panel {

    String id();

    StackPane build();

    void attach(LauncherContext ctx, AppShell shell);
}
