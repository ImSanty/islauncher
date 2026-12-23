package dev.voxelite.launcher.ui;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;

import dev.voxelite.launcher.core.instance.InstanceStore;
import dev.voxelite.launcher.core.instance.LocalInstance;
import dev.voxelite.launcher.core.instance.ModpackImport;
import dev.voxelite.launcher.core.launch.LoaderCatalog;
import dev.voxelite.launcher.core.launch.MinecraftModels.VersionEntry;
import dev.voxelite.launcher.core.net.Http;
import dev.voxelite.launcher.state.LauncherContext;

/**
 * Dialog de creacion de instancia local (PLAN-INSTANCES 3.3/3.4): nombre,
 * version de Minecraft, loader + build, java/memoria opcionales e icono.
 * Crea la carpeta + `instance.json` sin descargar nada (el primer launch baja
 * vanilla + loader + assets). Las listas de versiones se traen async (worker)
 * y se cachean en memoria; la UI se toca solo desde el hilo FX.
 */
public final class InstanceForm {

    private static final Map<String, String> LOADER_LABELS = loaderLabels();

    private final LauncherContext ctx;

    /* Ventana propia (no overlay sobre el main): el form ya no cubre toda la
       UI del launcher — Stage modal con barra nativa, como la consola. */
    private Stage window;
    private VBox tab;
    private final TextField nameField = new TextField();
    private final ComboBox<String> versionCombo = new ComboBox<>();
    private final ComboBox<String> loaderCombo = new ComboBox<>();
    private final ComboBox<String> buildCombo = new ComboBox<>();
    private final CheckBox javaCustom = new CheckBox("Java propio");
    private final TextField javaPathField = new TextField();
    private final CheckBox memoryCustom = new CheckBox("Memoria propia");
    private final TextField memField = new TextField();
    private VBox buildField;
    private final Button iconButton = new Button("Icono...");
    private final Label iconLabel = new Label("sin icono");
    private final ImageView iconPreviewImage = new ImageView();
    private final StackPane iconPreviewBox = new StackPane(iconPreviewImage);
    private final Button createButton = new Button("Crear");
    private final Button cancelButton = new Button("Cancelar");
    private final HBox javaRow = new HBox(12);
    private final HBox memoryRow = new HBox(12);
    private final HBox iconRow = new HBox(12);
    private final Label titleLabel = new Label();

    /** Datos que la UI completa cuando el pack no trae version/loader (4.3). */
    public record ImportSpec(String name, String minecraftVersion, String loaderType, String loaderBuild) {
    }

    /** Builds por "<loader>|<mc>" (evita repetir fetch al cambiar de combobox). */
    private final Map<String, List<String>> buildCache = new LinkedHashMap<>();
    private String iconPath = null;

    private Consumer<LocalInstance> onCreated = instance -> {
    };
    private Consumer<ImportSpec> onImport = spec -> {
    };
    private boolean importMode = false;
    private Consumer<String> onError = message -> {
    };
    private Runnable onCancel = () -> {
    };
    private Supplier<List<String>> serverNames = List::of;

    public InstanceForm(LauncherContext ctx) {
        this.ctx = ctx;

        nameField.getStyleClass().add("input-max-files");
        nameField.setPromptText("Nombre de la instancia");
        nameField.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(nameField, Priority.ALWAYS);

        dark(versionCombo);
        dark(loaderCombo);
        dark(buildCombo);

        versionCombo.setEditable(true);
        versionCombo.setPromptText("1.21.4");
        versionCombo.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(versionCombo, Priority.ALWAYS);
        versionCombo.valueProperty().addListener((obs, old, value) -> loadBuilds());

        loaderCombo.getItems().addAll(LOADER_LABELS.values());
        loaderCombo.getSelectionModel().selectFirst();
        loaderCombo.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(loaderCombo, Priority.ALWAYS);
        /* sin loader la build no aplica: se oculta la fila (feedback visual del
           form: un combo "latest" muerto junto a "Sin loader" confundia). */
        buildField = field("Version del loader", buildCombo);
        loaderCombo.valueProperty().addListener((obs, old, value) -> {
            updateBuildVisibility();
            loadBuilds();
        });

        buildCombo.setEditable(true);
        buildCombo.setValue("latest");
        buildCombo.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(buildCombo, Priority.ALWAYS);

        /* clase propia + Hgrow: el CSS compartido ponia 420 fijos y en la card
           de 560 el HBox recortaba el checkbox ("Java propio" → "Java..."). */
        javaPathField.getStyleClass().addAll("java-path-input-text", "java-path-input-form");
        javaPathField.setPromptText("ruta del ejecutable java");
        javaPathField.setDisable(true);
        HBox.setHgrow(javaPathField, Priority.ALWAYS);
        javaCustom.selectedProperty().addListener((obs, old, value) -> javaPathField.setDisable(!value));

        /* un unico field en GB (pedido del usuario): el heap queda fijo
           -Xms=-Xmx=N; el record Memory del schema conserva min/max. */
        memField.getStyleClass().add("input-max-files");
        memField.setPromptText("GB");
        memField.setPrefWidth(110);
        memField.setDisable(true);
        memoryCustom.selectedProperty().addListener((obs, old, value) -> memField.setDisable(!value));
        javaRow.setAlignment(Pos.CENTER_LEFT);
        memoryRow.setAlignment(Pos.CENTER_LEFT);
        iconRow.setAlignment(Pos.CENTER_LEFT);

        iconLabel.getStyleClass().add("java-path-txt");
        iconButton.getStyleClass().add("toolbar-button");
        iconButton.setOnAction(e -> pickIcon());
        iconPreviewImage.setFitWidth(40);
        iconPreviewImage.setFitHeight(40);
        iconPreviewBox.getStyleClass().add("form-icon-preview");
        iconPreviewBox.setVisible(false);
        iconPreviewBox.setManaged(false);

        createButton.getStyleClass().addAll("toolbar-button", "primary");
        cancelButton.getStyleClass().add("toolbar-button");
        createButton.setOnAction(e -> create());
        cancelButton.setOnAction(e -> {
            close();
            onCancel.run();
        });
        Motion.attachAll(createButton);
        Motion.attachAll(cancelButton);
        Motion.attachAll(iconButton);

        javaRow.getChildren().addAll(javaCustom, javaPathField);
        memoryRow.getChildren().addAll(memoryCustom, memField);
        iconRow.getChildren().addAll(iconPreviewBox, iconButton, iconLabel);

        Region divider = new Region();
        divider.getStyleClass().add("form-divider");
        divider.setMaxWidth(Double.MAX_VALUE);

        VBox form = new VBox(14,
            field("Nombre", nameField),
            field("Version de Minecraft", versionCombo),
            field("Loader", loaderCombo),
            buildField,
            divider,
            javaRow, memoryRow, iconRow);
        form.setAlignment(Pos.TOP_LEFT);

        HBox actions = new HBox(12, cancelButton, createButton);
        actions.setAlignment(Pos.CENTER_RIGHT);

        titleLabel.getStyleClass().add("instances-title");
        /* la ventana ES el recuadro: sin card interna (surface/borde/shadow del
           viejo overlay) — el contenido pide dentro del stage directamente. */
        tab = new VBox(16, titleLabel, form, actions);
        tab.getStyleClass().add("instance-window");
    }

    /** Stage propio: modal sobre el main, barra nativa tematizada (TitleBarTheme). */
    private void ensureWindow() {
        if (window != null) {
            return;
        }
        Stage w = new Stage();
        w.initOwner(ctx.shell != null ? ctx.shell.stage() : null);
        w.initModality(Modality.WINDOW_MODAL);
        w.setResizable(false);
        /* alto computado: la ventana abraza el contenido (ancho fijo 608). */
        Scene scene = new Scene(tab, 608, Region.USE_COMPUTED_SIZE);
        scene.getStylesheets().add(InstanceForm.class.getResource("/css/base.css").toExternalForm());
        scene.getStylesheets().add(InstanceForm.class.getResource("/css/app.css").toExternalForm());
        w.setScene(scene);
        Motion.attachAll(tab);
        window = w;
    }

    /** Seam del cancel para el harness E2E (cierra el form tras el shot). */
    public Button cancelButton() {
        return cancelButton;
    }

    /** Seam del combo de loader para el harness E2E (shot con loader custom). */
    public ComboBox<String> loaderCombo() {
        return loaderCombo;
    }

    public void onCreated(Consumer<LocalInstance> handler) {
        this.onCreated = handler == null ? instance -> {
        } : handler;
    }

    public void onError(Consumer<String> handler) {
        this.onError = handler == null ? message -> {
        } : handler;
    }

    public void onImport(Consumer<ImportSpec> handler) {
        this.onImport = handler == null ? spec -> {
        } : handler;
    }

    public void onCancel(Runnable handler) {
        this.onCancel = handler == null ? () -> {
        } : handler;
    }

    /** Nombres de las instancias del servidor (colision bloqueada al crear). */
    public void serverNames(Supplier<List<String>> supplier) {
        this.serverNames = supplier == null ? List::of : supplier;
    }

    /** Modo creacion (oculta/muestra las filas segun corresponda). */
    public void open() {
        importMode = false;
        titleLabel.setText("NUEVA INSTANCIA");
        createButton.setText("Crear");
        setExtrasVisible(true);
        nameField.clear();
        versionCombo.getItems().clear();
        versionCombo.setValue(null);
        loaderCombo.getSelectionModel().selectFirst();
        /* la seleccion inicial no dispara el listener → se fija a mano */
        updateBuildVisibility();
        buildCombo.setValue("latest");
        buildCombo.getItems().clear();
        javaCustom.setSelected(false);
        javaPathField.clear();
        memoryCustom.setSelected(false);
        memField.clear();
        iconPath = null;
        iconLabel.setText("sin icono");
        iconPreviewBox.setVisible(false);
        iconPreviewBox.setManaged(false);
        ensureWindow();
        window.setTitle("Nueva instancia");
        window.show();
        window.toFront();
        /* despues del setTitle: applyToStage resuelve el titulo en el call y
           registra el HWND por titulo (retry cubre el show). */
        TitleBarTheme.applyToStage(window);
        window.sizeToScene();
        loadVersions();
    }

    /**
     * Modo import (PLAN-INSTANCES 4.3/4.4): el pack ya esta preparado y falta
     * completar version/loader (deteccion sin metadatos). Al confirmar emite
     * `onImport` con los datos elegidos; quien arma el PackInfo final es quien
     * llamo (mantiene los `files[]` del mrpack).
     */
    public void openImport(ModpackImport.PackInfo info) {
        importMode = true;
        titleLabel.setText("IMPORTAR INSTANCIA");
        createButton.setText("Importar");
        setExtrasVisible(false);
        nameField.setText(info == null || info.name() == null ? "" : info.name());
        versionCombo.getItems().clear();
        versionCombo.setValue(info != null ? info.minecraftVersion() : null);
        selectLoader(info != null ? info.loaderType() : null);
        updateBuildVisibility();
        buildCombo.setValue(info != null && info.loaderBuild() != null ? info.loaderBuild() : "latest");
        ensureWindow();
        window.setTitle("Importar instancia");
        window.show();
        window.toFront();
        TitleBarTheme.applyToStage(window);
        window.sizeToScene();
        loadVersions();
    }

    private void selectLoader(String type) {
        if (type == null) {
            loaderCombo.getSelectionModel().selectFirst();
            return;
        }
        for (int i = 0; i < LOADER_LABELS.size(); i++) {
            if (type.equals(List.copyOf(LOADER_LABELS.keySet()).get(i))) {
                loaderCombo.getSelectionModel().select(i);
                return;
            }
        }
        loaderCombo.getSelectionModel().selectFirst();
    }

    /** Sin loader la fila de build no aplica (combo muerto "latest"). */
    private void updateBuildVisibility() {
        boolean vanilla = loaderCombo.getValue() == null || "Sin loader".equals(loaderCombo.getValue());
        buildField.setVisible(!vanilla);
        buildField.setManaged(!vanilla);
        /* la ventana abraza el contenido con alto computado, pero ese alto se
           fija al crear la scene: al mostrar la fila de build hay que re-medir
           o el footer (Cancelar/Crear) queda fuera (feedback del usuario). */
        if (window != null && window.isShowing()) {
            window.sizeToScene();
        }
    }

    private void setExtrasVisible(boolean visible) {
        javaRow.setVisible(visible);
        javaRow.setManaged(visible);
        memoryRow.setVisible(visible);
        memoryRow.setManaged(visible);
        iconRow.setVisible(visible);
        iconRow.setManaged(visible);
    }

    public void close() {
        if (window != null) {
            window.hide();
        }
    }

    // ---------------------------------------------------------------- datos

    /** 3.1: manifest de Mojang (solo releases) en el worker. */
    private void loadVersions() {
        ctx.exec(() -> {
            try {
                List<VersionEntry> versions = LoaderCatalog.minecraft(Http::get, "release");
                List<String> ids = versions.stream().map(VersionEntry::id).toList();
                ctx.runLater(() -> {
                    versionCombo.getItems().setAll(ids);
                    if (!ids.isEmpty()) {
                        versionCombo.getSelectionModel().selectFirst();
                    }
                });
            } catch (Exception e) {
                ctx.runLater(() -> onError.accept("No se pudieron cargar las versiones: " + message(e)));
            }
        });
    }

    /** 3.2: builds del loader para la version elegida (cache en memoria). */
    private void loadBuilds() {
        String type = loaderType();
        String version = value(versionCombo);
        if (type == null || version == null || version.isBlank()) {
            ctx.runLater(() -> buildCombo.getItems().setAll(List.of("latest")));
            return;
        }
        String key = type + "|" + version;
        List<String> cached = buildCache.get(key);
        if (cached != null) {
            ctx.runLater(() -> fillBuilds(cached));
            return;
        }
        ctx.exec(() -> {
            try {
                List<String> builds = LoaderCatalog.loaderBuilds(Http::get, type, version);
                buildCache.put(key, builds);
                ctx.runLater(() -> fillBuilds(builds));
            } catch (Exception e) {
                ctx.runLater(() -> {
                    buildCombo.getItems().setAll(List.of("latest"));
                    buildCombo.setValue("latest");
                });
            }
        });
    }

    private void fillBuilds(List<String> builds) {
        if (builds == null || builds.isEmpty()) {
            buildCombo.getItems().setAll(List.of("latest"));
            buildCombo.setValue("latest");
            return;
        }
        /* orden descendente (pedido del usuario): la ultima build arriba y al
           scrollear se ven las anteriores; "latest" siempre de cabeecera. */
        List<String> sorted = new java.util.ArrayList<>(builds);
        sorted.sort(BUILD_DESC);
        buildCombo.getItems().setAll(sorted);
        buildCombo.setValue("latest");
    }

    /** Comparador de builds descendente con segmentos numericos ("21.1.10" >
     * "21.1.9"); "latest" es pseudo-version y va primero. */
    private static final java.util.Comparator<String> BUILD_DESC = (a, b) -> {
        if (a.equals(b)) {
            return 0;
        }
        if ("latest".equals(a)) {
            return -1;
        }
        if ("latest".equals(b)) {
            return 1;
        }
        return compareVersionAsc(b, a); /* invertido = descendente */
    };

    private static int compareVersionAsc(String a, String b) {
        String[] pa = a.split("\\.");
        String[] pb = b.split("\\.");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            String sa = i < pa.length ? pa[i] : "";
            String sb = i < pb.length ? pb[i] : "";
            int c;
            if (sa.equals(sb)) {
                continue;
            }
            boolean na = sa.matches("\\d+");
            boolean nb = sb.matches("\\d+");
            if (na && nb) {
                c = Long.compare(Long.parseLong(sa), Long.parseLong(sb));
            } else if (na) {
                c = -1;
            } else if (nb) {
                c = 1;
            } else {
                c = sa.compareTo(sb);
            }
            if (c != 0) {
                return c;
            }
        }
        return 0;
    }

    private void pickIcon() {
        javafx.stage.FileChooser chooser = new javafx.stage.FileChooser();
        chooser.setTitle("Icono de la instancia");
        chooser.getExtensionFilters().add(
            new javafx.stage.FileChooser.ExtensionFilter("Imagenes", "*.png", "*.jpg", "*.jpeg", "*.gif"));
        java.io.File file = chooser.showOpenDialog(window);
        if (file != null) {
            iconPath = file.getAbsolutePath();
            iconLabel.setText(file.getName());
            javafx.scene.image.Image image = new javafx.scene.image.Image(iconPath);
            if (!image.isError()) {
                iconPreviewImage.setImage(image);
                iconPreviewBox.setVisible(true);
                iconPreviewBox.setManaged(true);
            }
        }
    }

    private void create() {
        String name = nameField.getText() == null ? "" : nameField.getText().trim();
        String version = value(versionCombo);
        if (name.isEmpty()) {
            onError.accept("Ponele un nombre a la instancia");
            return;
        }
        if (version == null || version.isBlank()) {
            onError.accept("Elegi la version de Minecraft");
            return;
        }
        String loaderType = loaderType();
        String build = loaderType == null ? null : value(buildCombo);
        Double min = null;
        Double max = null;
        if (memoryCustom.isSelected()) {
            try {
                min = Double.parseDouble(memField.getText().trim());
                max = min; /* heap fijo: -Xms=-Xmx */
            } catch (Exception e) {
                onError.accept("La memoria debe ser numerica (GB)");
                return;
            }
        }
        String javaPath = javaCustom.isSelected() && !javaPathField.getText().isBlank()
            ? javaPathField.getText().trim() : null;

        if (importMode) {
            onImport.accept(new ImportSpec(name, version, loaderType, build));
            close();
            return;
        }

        InstanceStore.CreateSpec spec = new InstanceStore.CreateSpec(name, iconPath, null,
            version, loaderType, build, javaPath, null, min, max);

        ctx.exec(() -> {
            try {
                LocalInstance created = ctx.instanceStore().create(spec, serverNames.get());
                ctx.runLater(() -> onCreated.accept(created));
            } catch (Exception e) {
                ctx.runLater(() -> onError.accept(message(e)));
            }
        });
    }

    /** Label del combo → tipo del engine ("none" → null = vanilla). */
    private String loaderType() {
        String label = loaderCombo.getValue();
        if (label == null) {
            return null;
        }
        for (var entry : LOADER_LABELS.entrySet()) {
            if (entry.getValue().equals(label)) {
                return "none".equals(entry.getKey()) ? null : entry.getKey();
            }
        }
        return null;
    }

    /** Combo con el skin oscuro del tema (el dropdown se estila con .combo-box-popup). */
    private static void dark(ComboBox<String> combo) {
        combo.getStyleClass().add("dark-combo");
    }

    private static String value(ComboBox<String> combo) {
        String value = combo.getValue();
        return value == null ? null : value.trim();
    }

    private static String message(Exception e) {
        String msg = e.getMessage();
        return msg != null && !msg.isBlank() ? msg : "Error desconocido";
    }

    private static Label label(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("form-label");
        return label;
    }

    /** Grupo label+control con spacing corto (6) para que el form respire por
     * grupo y no campo-a-campo. */
    private static VBox field(String text, Node control) {
        return new VBox(6, label(text), control);
    }

    private static Label title() {
        Label title = new Label("NUEVA INSTANCIA");
        title.getStyleClass().add("instances-title");
        return title;
    }

    private static Map<String, String> loaderLabels() {
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put("none", "Sin loader");
        labels.put("forge", "Forge");
        labels.put("neoforge", "NeoForge");
        labels.put("fabric", "Fabric");
        labels.put("legacyfabric", "Legacy Fabric");
        labels.put("quilt", "Quilt");
        return labels;
    }
}