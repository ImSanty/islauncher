package dev.voxelite.launcher.ui;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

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

    /* Ventana propia (DialogWindow): el form ya no cubre toda la UI del
       launcher; la ventana misma es el recuadro. */
    private DialogWindow window;
    private VBox tab;
    private final TextField nameField = new TextField();
    private final ComboBox<String> versionCombo = new ComboBox<>();
    private final ComboBox<String> loaderCombo = new ComboBox<>();
    private final ComboBox<String> buildCombo = new ComboBox<>();
    /* overrides java por instancia (mismos 4 que settings Java: memoria,
       runtime, args, env); cada uno con su toggle → null = global. */
    /* labels cortos: el toggle ya expresa own-vs-global (el "propio/a" del
       label era redundante, feedback del usuario). */
    private final CheckBox memoryCustom = new CheckBox("Memoria");
    private final TextField memField = new TextField();
    private final CheckBox javaCustom = new CheckBox("Java");
    private final TextField javaPathField = new TextField();
    private final Button javaBrowseButton = new Button("Abrir");
    private final CheckBox argsCustom = new CheckBox("Argumentos JVM");
    private final TextField argsField = new TextField();
    private final CheckBox envCustom = new CheckBox("Variables de entorno");
    private final TextField envField = new TextField();
    /* errores de validacion por field (borde rojo + mensaje bajo el control):
       los forms normales no usan popup para campos incompletos. */
    private final Label versionError = errorLabel();
    private final Label memError = errorLabel();
    private final Label javaError = errorLabel();
    private VBox buildField;
    /* selector de icono como card del lenguaje del picker de importar:
       preview 48px + nombre + hint; click abre el FileChooser. */
    private final Button iconButton = new Button();
    private final Label iconName = new Label("sin icono");
    private final Label iconHint = new Label("PNG, JPG o GIF");
    private final Label iconPlaceholder = new Label("+");
    private final ImageView iconPreviewImage = new ImageView();
    private final StackPane iconPreviewBox = new StackPane(iconPlaceholder, iconPreviewImage);
    private final Button createButton = new Button("Crear");
    private final Button cancelButton = new Button("Cancelar");
    private final HBox iconRow = new HBox(12);
    private final VBox javaColumn = new VBox(14);

    /** Datos que la UI completa cuando el pack no trae version/loader (4.3). */
    public record ImportSpec(String name, String minecraftVersion, String loaderType, String loaderBuild) {
    }

    /** Builds por "<loader>|<mc>" (evita repetir fetch al cambiar de combobox). */
    private final Map<String, List<String>> buildCache = new LinkedHashMap<>();
    private String iconPath = null;
    /* modo edicion (2026-12-26): instancia en curso; null = creacion/import.
       pendingVersion/pendingBuild: el prefill de edit/import sobrevive al
       load async de versiones/builds (que si no hace selectFirst/latest). */
    private LocalInstance editing;
    private String pendingVersion;
    private String pendingBuild;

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
        nameField.setPromptText("Nueva instancia");
        nameField.setMaxWidth(Double.MAX_VALUE);

        dark(versionCombo);
        dark(loaderCombo);
        dark(buildCombo);

        versionCombo.setEditable(true);
        versionCombo.setPromptText("1.21.4");
        versionCombo.setMaxWidth(Double.MAX_VALUE);
        versionCombo.valueProperty().addListener((obs, old, value) -> {
            clearError(versionCombo, versionError);
            loadBuilds();
        });

        loaderCombo.getItems().addAll(LOADER_LABELS.values());
        loaderCombo.getSelectionModel().selectFirst();
        loaderCombo.setMaxWidth(Double.MAX_VALUE);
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

        /* un unico field en GB (pedido del usuario): el heap queda fijo
           -Xms=-Xmx=N; el record Memory del schema conserva min/max. */
        memField.getStyleClass().add("input-max-files");
        memField.setPromptText("GB");
        memField.setDisable(true);
        HBox.setHgrow(memField, Priority.ALWAYS);
        memField.textProperty().addListener((obs, old, value) -> clearError(memField, memError));
        memoryCustom.selectedProperty().addListener((obs, old, value) -> memField.setDisable(!value));

        /* clase propia + Hgrow: el CSS compartido ponia 420 fijos y en la
           columna derecha el HBox recortaba el checkbox. */
        javaPathField.getStyleClass().addAll("java-path-input-text", "java-path-input-form");
        javaPathField.setPromptText("ruta del ejecutable java");
        javaPathField.setDisable(true);
        HBox.setHgrow(javaPathField, Priority.ALWAYS);
        javaPathField.textProperty().addListener((obs, old, value) -> clearError(javaPathField, javaError));
        javaCustom.selectedProperty().addListener((obs, old, value) -> {
            javaPathField.setDisable(!value);
            javaBrowseButton.setDisable(!value);
        });
        javaBrowseButton.getStyleClass().add("toolbar-button");
        javaBrowseButton.setDisable(true);
        javaBrowseButton.setOnAction(e -> pickJavaPath());

        argsField.getStyleClass().add("input-java-args");
        argsField.setPromptText("-XX:+UseG1GC -Dclave=valor");
        argsField.setDisable(true);
        HBox.setHgrow(argsField, Priority.ALWAYS);
        argsCustom.selectedProperty().addListener((obs, old, value) -> argsField.setDisable(!value));

        envField.getStyleClass().add("input-java-env");
        envField.setPromptText("KEY=VALUE separados por espacios");
        envField.setDisable(true);
        HBox.setHgrow(envField, Priority.ALWAYS);
        envCustom.selectedProperty().addListener((obs, old, value) -> envField.setDisable(!value));

        iconPreviewImage.setFitWidth(48);
        iconPreviewImage.setFitHeight(48);
        iconPreviewBox.setPrefSize(48, 48);
        iconPreviewBox.getStyleClass().add("form-icon-preview");
        iconPlaceholder.getStyleClass().add("form-icon-placeholder");
        iconPreviewImage.setVisible(false);
        iconName.getStyleClass().add("import-option-name");
        iconHint.getStyleClass().add("import-option-hint");
        iconButton.setGraphic(new HBox(12, iconPreviewBox, new VBox(2, iconName, iconHint)));
        iconButton.getStyleClass().add("import-option");
        iconButton.setMaxWidth(Double.MAX_VALUE);
        iconButton.setOnAction(e -> pickIcon());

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
        Motion.attachAll(javaBrowseButton);

        iconRow.setAlignment(Pos.CENTER_LEFT);
        iconRow.getChildren().add(iconButton);
        HBox.setHgrow(iconButton, Priority.ALWAYS);

        /* columna JAVA: los 4 overrides (memoria/runtime/args/env) en un box
           inset + el icono abajo; toggle por fila → campo off = global. */
        VBox javaBox = new VBox(14,
            toggleRow(memoryCustom, memField), memError,
            toggleRow(javaCustom, javaPathField, javaBrowseButton), javaError,
            toggleRow(argsCustom, argsField),
            toggleRow(envCustom, envField));
        javaBox.getStyleClass().add("form-box");
        javaBox.setMaxWidth(Double.MAX_VALUE);
        javaColumn.setAlignment(Pos.TOP_LEFT);
        javaColumn.getChildren().addAll(sectionTitle("Java"), javaBox, iconRow);
        javaColumn.setPrefWidth(400);
        javaColumn.setMaxWidth(Double.MAX_VALUE);

        VBox instanceBox = new VBox(16,
            new VBox(6, label("Nombre"), nameField),
            new VBox(6, label("Version de Minecraft"), versionCombo, versionError),
            field("Loader", loaderCombo),
            buildField);
        instanceBox.getStyleClass().add("form-box");
        instanceBox.setMaxWidth(Double.MAX_VALUE);
        VBox instanceColumn = new VBox(14, sectionTitle("Instancia"), instanceBox);
        instanceColumn.setAlignment(Pos.TOP_LEFT);
        instanceColumn.setPrefWidth(320);
        instanceColumn.setMaxWidth(Double.MAX_VALUE);

        /* ambas columnas crecen: el HBox las dejaba en su pref y la ventana
           (832) quedaba con aire muerto a la derecha (feedback del usuario). */
        HBox columns = new HBox(24, instanceColumn, javaColumn);
        columns.setAlignment(Pos.TOP_LEFT);
        HBox.setHgrow(instanceColumn, Priority.ALWAYS);
        HBox.setHgrow(javaColumn, Priority.ALWAYS);

        HBox actions = new HBox(12, cancelButton, createButton);
        actions.setAlignment(Pos.CENTER_RIGHT);

        /* la ventana ES el recuadro: sin card interna (surface/borde/shadow del
           viejo overlay) — el contenido pide dentro del stage directamente.
           Sin titulo grande: la barra nativa ya dice "Nueva instancia" (el
           duplicado quedaba redundante, feedback del usuario). */
        tab = new VBox(20, columns, actions);
        tab.getStyleClass().add("dialog-window");
        Motion.attachAll(tab);
    }

    /** Fila de override: toggle + controles (el Hgrow de cada field se fija
     *  arriba: memField queda compacto, el resto crece). */
    private static HBox toggleRow(CheckBox toggle, Node... controls) {
        HBox row = new HBox(12, toggle);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getChildren().addAll(controls);
        return row;
    }

    private static Label sectionTitle(String text) {
        Label label = new Label(text.toUpperCase(java.util.Locale.ROOT));
        label.getStyleClass().add("setting-group-title");
        return label;
    }

    /** Seam del cancel para el harness E2E (cierra el form tras el shot). */
    public Button cancelButton() {
        return cancelButton;
    }

    /** Seam del crear para el harness E2E (shot de validacion por field). */
    public Button createButton() {
        return createButton;
    }

    /** Seam del combo de loader para el harness E2E (shot con loader custom). */
    public ComboBox<String> loaderCombo() {
        return loaderCombo;
    }

    /** Seams de los overrides java para el harness E2E (shot con los 4 activos). */
    public CheckBox memoryCustom() {
        return memoryCustom;
    }

    public CheckBox javaCustom() {
        return javaCustom;
    }

    public CheckBox argsCustom() {
        return argsCustom;
    }

    public CheckBox envCustom() {
        return envCustom;
    }

    public TextField memField() {
        return memField;
    }

    public TextField nameField() {
        return nameField;
    }

    public TextField javaPathField() {
        return javaPathField;
    }

    public TextField argsField() {
        return argsField;
    }

    public TextField envField() {
        return envField;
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
        editing = null;
        pendingVersion = null;
        pendingBuild = null;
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
        clearFieldErrors();
        memoryCustom.setSelected(false);
        memField.clear();
        javaCustom.setSelected(false);
        javaPathField.clear();
        argsCustom.setSelected(false);
        argsField.clear();
        envCustom.setSelected(false);
        envField.clear();
        iconPath = null;
        iconPreviewImage.setImage(null);
        iconPreviewImage.setVisible(false);
        iconPlaceholder.setVisible(true);
        iconName.setText("sin icono");
        iconHint.getStyleClass().remove("form-error");
        iconHint.setText("PNG, JPG o GIF");
        if (window == null) {
            window = new DialogWindow(ctx);
        }
        window.open(tab, "Nueva instancia", 832, true);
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
        editing = null;
        createButton.setText("Importar");
        setExtrasVisible(false);
        nameField.setText(info == null || info.name() == null ? "" : info.name());
        versionCombo.getItems().clear();
        versionCombo.setValue(null);
        pendingVersion = info != null ? info.minecraftVersion() : null;
        selectLoader(info != null ? info.loaderType() : null);
        updateBuildVisibility();
        buildCombo.getItems().clear();
        pendingBuild = info != null && info.loaderBuild() != null ? info.loaderBuild() : "latest";
        if (window == null) {
            window = new DialogWindow(ctx);
        }
        window.open(tab, "Importar instancia", 832, true);
        loadVersions();
    }

    /**
     * Modo edicion (2026-12-26): prellena desde instance.json (nombre, icono,
     * version, loader, java, memory) y al guardar emite onCreated con la
     * instancia actualizada — mismo handler que creacion.
     */
    public void openEdit(LocalInstance instance) {
        importMode = false;
        editing = instance;
        createButton.setText("Guardar");
        setExtrasVisible(true);
        nameField.setText(instance.name());
        versionCombo.getItems().clear();
        versionCombo.setValue(null);
        pendingVersion = instance.minecraftVersion();
        selectLoader(instance.loader() != null ? instance.loader().type() : null);
        updateBuildVisibility();
        buildCombo.getItems().clear();
        pendingBuild = instance.loader() != null && instance.loader().build() != null
            ? instance.loader().build() : "latest";

        LocalInstance.Java java = instance.java();
        boolean mem = instance.memory() != null && instance.memory().max() != null;
        memoryCustom.setSelected(mem);
        memField.setText(mem ? String.valueOf(instance.memory().max()) : "");
        boolean path = java != null && java.path() != null && !java.path().isBlank();
        javaCustom.setSelected(path);
        javaPathField.setText(path ? java.path() : "");
        boolean args = java != null && java.args() != null && !java.args().isBlank();
        argsCustom.setSelected(args);
        argsField.setText(args ? java.args() : "");
        boolean env = java != null && java.env() != null && !java.env().isBlank();
        envCustom.setSelected(env);
        envField.setText(env ? java.env() : "");

        clearFieldErrors();
        iconPath = instance.icon();
        if (iconPath != null && !iconPath.isBlank()) {
            javafx.scene.image.Image image = new javafx.scene.image.Image(iconPath);
            if (image.isError()) {
                iconPath = null;
            } else {
                iconPreviewImage.setImage(image);
                iconPreviewImage.setVisible(true);
                iconPlaceholder.setVisible(false);
                iconName.setText(new java.io.File(iconPath).getName());
                iconHint.setText("Click para cambiar");
            }
        }
        if (iconPath == null) {
            iconPreviewImage.setImage(null);
            iconPreviewImage.setVisible(false);
            iconPlaceholder.setVisible(true);
            iconName.setText("sin icono");
            iconHint.setText("PNG, JPG o GIF");
        }
        iconHint.getStyleClass().remove("form-error");
        if (window == null) {
            window = new DialogWindow(ctx);
        }
        window.open(tab, "Editar instancia", 832, true);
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
        if (window != null) {
            window.refit();
        }
    }

    /** Import: la columna JAVA + icono no aplican (el pack trae su propio
     *  java/memoria); la columna INSTANCIA toma el ancho completo. */
    private void setExtrasVisible(boolean visible) {
        javaColumn.setVisible(visible);
        javaColumn.setManaged(visible);
    }

    public void close() {
        if (window != null) {
            window.close();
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
                    if (pendingVersion != null) {
                        String version = pendingVersion;
                        pendingVersion = null;
                        versionCombo.setValue(version);
                    } else if (!ids.isEmpty()) {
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
            if (pendingBuild != null) {
                String build = pendingBuild;
                pendingBuild = null;
                buildCombo.setValue(build);
            } else {
                buildCombo.setValue("latest");
            }
            return;
        }
        /* orden descendente (pedido del usuario): la ultima build arriba y al
           scrollear se ven las anteriores; "latest" siempre de cabeecera. */
        List<String> sorted = new java.util.ArrayList<>(builds);
        sorted.sort(BUILD_DESC);
        buildCombo.getItems().setAll(sorted);
        if (pendingBuild != null) {
            String build = pendingBuild;
            pendingBuild = null;
            buildCombo.setValue(build);
        } else {
            buildCombo.setValue("latest");
        }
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

    /** FileChooser del runtime (misma validacion que settings Java: java/javaw). */
    private void pickJavaPath() {
        javafx.stage.FileChooser chooser = new javafx.stage.FileChooser();
        chooser.setTitle("Java runtime");
        java.io.File dir = new java.io.File(ctx.runtimePath());
        if (dir.isDirectory()) {
            chooser.setInitialDirectory(dir);
        }
        java.io.File file = chooser.showOpenDialog(window == null ? null : window.stage());
        if (file == null) {
            return;
        }
        String path = file.getAbsolutePath().replace('\\', '/');
        String check = path.replace(".exe", "");
        if (!check.endsWith("java") && !check.endsWith("javaw")) {
            markError(javaPathField, javaError, "El archivo debe llamarse java o javaw");
            return;
        }
        javaPathField.setText(path);
    }

    private void pickIcon() {
        javafx.stage.FileChooser chooser = new javafx.stage.FileChooser();
        chooser.setTitle("Icono de la instancia");
        chooser.getExtensionFilters().add(
            new javafx.stage.FileChooser.ExtensionFilter("Imagenes", "*.png", "*.jpg", "*.jpeg", "*.gif"));
        java.io.File file = chooser.showOpenDialog(window == null ? null : window.stage());
        if (file == null) {
            return;
        }
        iconPath = file.getAbsolutePath();
        javafx.scene.image.Image image = new javafx.scene.image.Image(iconPath);
        if (image.isError()) {
            iconHint.getStyleClass().add("form-error");
            iconHint.setText("No se pudo leer la imagen");
            iconPath = null;
            return;
        }
        iconHint.getStyleClass().remove("form-error");
        iconPreviewImage.setImage(image);
        iconPreviewImage.setVisible(true);
        iconPlaceholder.setVisible(false);
        iconName.setText(file.getName());
        iconHint.setText("Click para cambiar");
    }

    private void create() {
        /* nombre opcional: vacio → el nombre del placeholder; el dedupe
           "(n)" lo resuelve InstanceStore (Nueva instancia, (2), (3), ...). */
        String name = nameField.getText() == null ? "" : nameField.getText().trim();
        if (name.isEmpty()) {
            name = nameField.getPromptText();
        }
        String version = value(versionCombo);
        clearFieldErrors();
        boolean valid = true;
        if (version == null || version.isBlank()) {
            markError(versionCombo, versionError, "Elegi la version de Minecraft");
            valid = false;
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
                markError(memField, memError, "La memoria debe ser numerica (GB)");
                valid = false;
            }
        }
        if (!valid) {
            return;
        }
        String javaPath = javaCustom.isSelected() && !javaPathField.getText().isBlank()
            ? javaPathField.getText().trim() : null;
        String args = argsCustom.isSelected() && !argsField.getText().isBlank()
            ? argsField.getText().trim() : null;
        String env = envCustom.isSelected() && !envField.getText().isBlank()
            ? envField.getText().trim() : null;

        if (importMode) {
            onImport.accept(new ImportSpec(name, version, loaderType, build));
            close();
            return;
        }

        InstanceStore.CreateSpec spec = new InstanceStore.CreateSpec(name, iconPath, null,
            version, loaderType, build, javaPath, null, args, env, min, max);

        if (editing != null) {
            String existing = editing.name();
            ctx.exec(() -> {
                try {
                    LocalInstance updated = ctx.instanceStore().update(spec, existing, serverNames.get());
                    ctx.runLater(() -> onCreated.accept(updated));
                } catch (Exception e) {
                    ctx.runLater(() -> onError.accept(message(e)));
                }
            });
            return;
        }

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

    private static Label errorLabel() {
        Label label = new Label();
        label.getStyleClass().add("form-error");
        label.setVisible(false);
        label.setManaged(false);
        return label;
    }

    /** Borde rojo en el control + mensaje bajo el field (forms normales). */
    private static void markError(Node control, Label error, String message) {
        control.getStyleClass().add("input-error");
        error.setText(message);
        error.setVisible(true);
        error.setManaged(true);
    }

    private static void clearError(Node control, Label error) {
        control.getStyleClass().remove("input-error");
        error.setVisible(false);
        error.setManaged(false);
    }

    private void clearFieldErrors() {
        clearError(versionCombo, versionError);
        clearError(memField, memError);
        clearError(javaPathField, javaError);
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