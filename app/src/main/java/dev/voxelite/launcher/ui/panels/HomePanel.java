package dev.voxelite.launcher.ui.panels;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.stream.JsonWriter;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.input.TransferMode;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.RotateTransition;
import javafx.animation.Timeline;
import javafx.scene.effect.ColorAdjust;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Rectangle;
import javafx.util.Duration;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import dev.voxelite.launcher.core.news.NewsItem;
import dev.voxelite.launcher.core.config.RemoteConfig.InstanceEntry;
import dev.voxelite.launcher.core.instance.LocalInstance;
import dev.voxelite.launcher.core.instance.ModpackExport;
import dev.voxelite.launcher.core.instance.ModpackImport;
import dev.voxelite.launcher.core.launch.Launch;
import dev.voxelite.launcher.core.launch.LaunchListener;
import dev.voxelite.launcher.core.launch.LaunchOptions;
import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;
import dev.voxelite.launcher.core.presence.PresenceClient;
import dev.voxelite.launcher.core.presence.PresenceEntry;
import dev.voxelite.launcher.core.skin.SkinHead;
import dev.voxelite.launcher.state.LauncherContext;
import dev.voxelite.launcher.ui.AppShell;
import dev.voxelite.launcher.ui.DialogWindow;
import dev.voxelite.launcher.ui.Fonts;
import dev.voxelite.launcher.ui.InstanceForm;
import dev.voxelite.launcher.ui.Popup;
import dev.voxelite.launcher.ui.ImageUtil;
import dev.voxelite.launcher.ui.Motion;

import static dev.voxelite.launcher.ui.panels.JsonUtil.doubleOrNull;
import static dev.voxelite.launcher.ui.panels.JsonUtil.intOrNull;
import static dev.voxelite.launcher.ui.panels.JsonUtil.longOrNull;
import static dev.voxelite.launcher.ui.panels.JsonUtil.obj;
import static dev.voxelite.launcher.ui.panels.JsonUtil.str;

/**
 * Panel home (T4.6, `panels/home.js`): status del server con poll, novedades
 * (poll 60 s con signature), selector de instancias + popup, JUGAR con
 * listener del Launch engine (ticker `Analizando archivos...`, velocidad
 * suavizada, taskbar, consola), settings-btn, player-head y presencia.
 * UI en código Java puro (sin FXML).
 */
public final class HomePanel implements Panel {

    private ImageView serverStatusIcon;
    private Label serverStatusName;
    private Label serverStatusText;
    private Region statusPlayerContainer;
    private HBox statusServerCard;
    private Label playerCount;

    private VBox newsList;

    private Region playerHead;
    private ImageView playerHeadImage;
    private Label playerHeadName;

    private Region playInstance;
    private Button playButton;
    private Region instanceSelectControl;
    private Label instanceSelectLabel;
    /** Play panel (right, rework v2): selección visible con icono + badge. */
    private ImageView playSelectedIcon;
    private Label playSelectedName;
    private Label playSelectedBadge;
    private HBox playSelectedCard;
    private Region infoStartingBox;
    private ProgressBar progressBar;
    private Label infoStartingText;

    // --- presence board (tarjeta de usuarios conectados): fila propia (local)
    // + presencia remota del backend (PLAN-PRESENCE F3), filtrando el uuid propio.
    private VBox presenceRows;
    private Label presenceCount;
    /** PLAN-PRESENCE F3: estado del board (hilo FX). La fila propia se recalcula
        en cada refresh; las remotas llegan del poll y se filtran por uuid propio. */
    private List<PresenceEntry> remotePlayers = List.of();
    private Map<String, String> remoteHeads = Map.of();
    private final Map<String, String[]> remoteHeadCache = new LinkedHashMap<>();
    private String selfUuid;
    private String selfName;
    private String selfInstance;
    private boolean selfPlaying;
    private String selfHeadUri;
    private boolean selfHasName;

    private Button settingsBtn;

    private VBox instancesList;
    private Button newInstanceButton;
    private Button importFileButton;
    // --- Fase 1 (PLAN-UI): ticker de novedades + selección ---
    /** Texto del título de la primera noticia dentro de la pill del strip. */
    private Label newsTickerText;
    /** Dot verde de la pill; pulse al renderizar noticia nueva. */
    private Circle newsDot;
    /** Entrada única a novedades (rework 2026-12-23): el campana del toolbar
        se quitó — aviso informativo y acción viven en la pill del strip. */
    private HBox newsPill;
    // --- rework v4: iconos de toolbar derecha (novedades + descargas flyout) ---
    private Button dlBtn;
    private StackPane dlPop;
    private VBox dlRows;
    /** rework v5: nodos persistentes del flyout (fase, barra, chips, lista). */
    private Label dlPhase;
    private Label dlSpeed;
    private Label dlCount;
    private ProgressBar dlProgressBar;
    private HBox dlMeta;
    private Region dlDivider;
    private ScrollPane dlScroll;
    private volatile boolean launchActive;
    private volatile boolean gameRunning;
    private volatile String runningInstance;
    private volatile Launch currentLaunch;
    /* popups en ventana propia (2026-12-23): lazy porque build() corre antes
       de que ctx este asignado en algunos flows. */
    private DialogWindow newsDialog;
    private DialogWindow importDialog;
    private VBox newsContent;
    /** Chip de count del header del dialog de novedades (section-count). */
    private Label newsCount;
    private VBox pickerTab;
    /** Cards del picker de importar (seam del harness E2E: hover por nodo). */
    private List<HBox> importCards = List.of();
    /** Nombre de la instancia seleccionada (lo usan el rail y el launch). */
    private volatile String currentSelected;
    /* Confirmacion de borrado en dos clicks sobre el mismo item del menu
       (feedback 2026-12-26); el arm expira para no colgar un estado viejo. */
    private volatile String pendingDelete;
    private volatile long pendingDeleteAt;
    /** coords del ultimo context menu (el re-show del arm las reutiliza). */
    private volatile double menuX;
    private volatile double menuY;
    private final Map<String, Region> tileByName = new HashMap<>();
    private final Map<String, ArmableMenu> menuByName = new HashMap<>();
    private final Map<String, MenuItem> deleteItemByName = new HashMap<>();
    /** Pack preparado esperando que la UI complete version/loader (4.3). */
    private ModpackImport.Prepared pendingImport;

    /** Dialog de creacion local (PLAN-INSTANCES Fase 3); se arma en attach (necesita ctx). */
    private InstanceForm instanceForm;
    private StackPane panelRoot;

    private LauncherContext ctx;
    private AppShell shell;

    // T2.4: cache de la lista de instancias — getInstanceList() era un GET de
    // red EN CADA llamada (popup de instancias, selección, startGame) → el
    // popup esperaba la red antes de renderizar. Se cachea (se calienta en
    // attach); instances.json cambia pocas veces (aceptable staleness).
    private volatile List<InstanceEntry> cachedInstances;

    private boolean keepLauncherVisible;
    private volatile String currentPhase = "preparing";
    private volatile double lastPercent;
    private volatile double lastSpeedBps;
    private volatile long tickTime;
    private volatile long tickValue;
    private volatile boolean tickerActive;
    private volatile DownloadEntry lastDownloadEntry;
    private final List<Double> speedSamples = Collections.synchronizedList(new ArrayList<>());
    private final Set<String> downloadLogKeys = Collections.synchronizedSet(new HashSet<>());

    // T2.3: throttle del progreso del launch — la UI se actualiza a ~100 ms
    // (el estado interno va por evento); un flush final asegura el último valor.
    private volatile long uiProgress;
    private volatile long uiSize;
    private volatile long lastProgressUiMs;
    private final java.util.concurrent.atomic.AtomicBoolean progressUiQueued =
        new java.util.concurrent.atomic.AtomicBoolean();

    private record DownloadEntry(DownloadFile file, String label) {
    }

    /** fila del log de descargas del flyout (label + estado). */
    private record DlRow(String label, String state) {
    }

    /** Upsert de fila del log de importacion (mismo criterio que el de launch). */
    private void importRow(String label, String state) {
        synchronized (importLog) {
            for (int i = 0; i < importLog.size(); i++) {
                if (importLog.get(i).label().equals(label)) {
                    importLog.set(i, new DlRow(label, state));
                    return;
                }
            }
            importLog.add(new DlRow(label, state));
        }
    }

    /** En fallo: la ultima fila no completada queda en Error. */
    private void markImportError() {
        synchronized (importLog) {
            for (int i = importLog.size() - 1; i >= 0; i--) {
                String state = importLog.get(i).state();
                if (!"Listo".equals(state) && !"Verificado".equals(state)) {
                    importLog.set(i, new DlRow(importLog.get(i).label(), "Error"));
                    return;
                }
            }
        }
    }

    /** Fuente del import para el log: carpeta / .zip / .mrpack / archivo. */
    private static String originLabel(java.nio.file.Path source) {
        if (java.nio.file.Files.isDirectory(source)) {
            return "Carpeta";
        }
        String name = source.getFileName() == null ? "" : source.getFileName().toString().toLowerCase();
        if (name.endsWith(".mrpack")) {
            return ".mrpack";
        }
        if (name.endsWith(".zip")) {
            return ".zip";
        }
        return "Archivo";
    }

    /** Duracion total del import (ms → "12.4 s"). */
    private static String duration(long startedMs) {
        return String.format(java.util.Locale.US, "%.1f s",
            (System.currentTimeMillis() - startedMs) / 1000.0);
    }

    private final List<DlRow> dlLog = Collections.synchronizedList(new ArrayList<>());

    /* Log de importacion (2026-12-25): categoria propia del log del flyout —
       pasos del pipeline + duracion total; sobrevive al launch (documenta
       cada importacion hasta el proximo import). */
    private final List<DlRow> importLog = Collections.synchronizedList(new ArrayList<>());
    private volatile boolean importActive;
    private volatile double importPercent;
    /** Paso activo del import ("Copiando" → "Descargando") para el % del flyout. */
    private volatile String importStep = "Copiando";
    private volatile String importName;
    private volatile long importStartedMs;
    private volatile long lastImportUiMs;

    /** Registra/actualiza la fila del log de descargas (start → Descargando, end → Listo). */
    private void trackDownloadRow(String label, String state) {
        synchronized (dlLog) {
            for (int i = 0; i < dlLog.size(); i++) {
                if (dlLog.get(i).label().equals(label)) {
                    dlLog.set(i, new DlRow(label, state));
                    return;
                }
            }
            dlLog.add(new DlRow(label, state));
            if (dlLog.size() > 80) {
                dlLog.remove(0);
            }
        }
    }

    // Accesorios para el harness E2E (Verificación Fase 4)
    public Button playButton() {
        return playButton;
    }

    public Region playInstance() {
        return playInstance;
    }

    public Region instanceSelectControl() {
        return instanceSelectControl;
    }

    public Label instanceSelectLabel() {
        return instanceSelectLabel;
    }


    public VBox instancesList() {
        return instancesList;
    }

    /** Seam del form de creacion para el harness E2E (shot del form). */
    public Button newInstanceButton() {
        return newInstanceButton;
    }

    public InstanceForm instanceForm() {
        return instanceForm;
    }

    /** Fase 2: primera tile clicable (userData = nombre); seam para el harness E2E. */
    public javafx.scene.Node firstInstanceTile() {
        for (javafx.scene.Node section : instancesList.getChildren()) {
            if (section instanceof VBox box) {
                for (javafx.scene.Node child : box.getChildren()) {
                    if (child instanceof FlowPane flow) {
                        for (javafx.scene.Node tile : flow.getChildren()) {
                            if (tile.getUserData() instanceof String) {
                                return tile;
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    public Button settingsBtn() {
        return settingsBtn;
    }

    public Button dlBtn() {
        return dlBtn;
    }

    /** Tiles de instancia en orden (seam del harness E2E: click por nodo). */
    public List<Node> instanceTiles() {
        List<Node> tiles = new ArrayList<>();
        for (Node box : instancesList.getChildren()) {
            if (box instanceof VBox vbox) {
                for (Node child : vbox.getChildren()) {
                    if (child instanceof FlowPane flow) {
                        tiles.addAll(flow.getChildren());
                    }
                }
            }
        }
        return tiles;
    }

    /** Seam del harness E2E: botón Importar del toolbar (abre el picker). */
    public Button importButton() {
        return importFileButton;
    }

    /** Seam del harness E2E: cards del picker (hover FX-level por nodo). */
    public List<HBox> importCards() {
        return importCards;
    }

    /** Seam del harness E2E: item de borrar por nombre (confirm dos-clicks). */
    public MenuItem deleteItem(String name) {
        return deleteItemByName.get(name);
    }

    /** Seam del harness E2E: context menu de la instancia (probe de celdas). */
    public ContextMenu menuFor(String name) {
        return menuByName.get(name);
    }

    /** Seam del harness E2E: tile de la instancia (robot right-click). */
    public Region tileFor(String name) {
        return tileByName.get(name);
    }

    /** Seam del harness E2E: primera instancia local de la lista unificada. */
    public String firstLocalInstanceName() {
        for (InstanceEntry instance : instancesCached()) {
            if (instance.isLocal() && instance.name() != null) {
                return instance.name();
            }
        }
        return null;
    }

    /** Seam del harness E2E: pill del strip abre el dialog para el shot. */
    public HBox newsPill() {
        return newsPill;
    }

    /** Seam del harness E2E: dialog de novedades (close tras el shot). */
    public DialogWindow newsDialog() {
        return newsDialog;
    }

    public Label serverStatusText() {
        return serverStatusText;
    }

    public Label playerHeadName() {
        return playerHeadName;
    }

    public VBox newsList() {
        return newsList;
    }

    public Label infoStartingText() {
        return infoStartingText;
    }

    @Override
    public String id() {
        return "home";
    }

    @Override
    public StackPane build() {
        StackPane root = new StackPane();

        // ---- status server: card centrada arriba (original .status-server) ----
        serverStatusIcon = new ImageView(ImageUtil.defaultIcon());
        serverStatusIcon.setFitWidth(36);
        serverStatusIcon.setFitHeight(36);
        serverStatusIcon.getStyleClass().add("server-status-icon");
        Region iconBox = new Region();
        iconBox.getStyleClass().add("server-status-icon-box");
        iconBox.setMinSize(44, 44);
        StackPane iconStack = new StackPane(iconBox, serverStatusIcon);

        serverStatusName = new Label("Minecraft");
        serverStatusName.getStyleClass().add("server-status-name");
        // .server-status-text del original: text-transform uppercase (JavaFX no lo tiene)
        serverStatusText = new Label("Estatus - 0 ms".toUpperCase());
        serverStatusText.getStyleClass().add("server-status-text");
        VBox serverStatusInfos = new VBox(2, serverStatusName, serverStatusText);
        serverStatusInfos.getStyleClass().add("server-status-infos");

        playerCount = new Label("0");
        playerCount.getStyleClass().add("player-count");
        HBox playerCountBox = new HBox(playerCount);
        playerCountBox.getStyleClass().add("status-player-count");
        playerCountBox.setAlignment(Pos.CENTER);
        statusPlayerContainer = playerCountBox;

        HBox statusServer = new HBox(10, iconStack, serverStatusInfos, statusPlayerContainer);
        statusServer.getStyleClass().add("status-server");
        statusServer.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(serverStatusInfos, Priority.ALWAYS);
        // rework v2: el status vive en el play panel → llena el ancho del panel
        statusServer.setMaxWidth(Double.MAX_VALUE);
        statusServerCard = statusServer;
        // el status por instancia solo se muestra si la instancia comparte server
        statusServer.setVisible(false);
        statusServer.setManaged(false);

        // ---- novedades (Fase 1): ticker en el strip + popup overlay; el dialog
        // completo con lista colapsable es Fase 5. newsList se sigue llenando
        // (renderNewsList) y vive dentro del popup de novedades. ----
        newsList = new VBox(16);
        newsList.getStyleClass().add("news-list");
        newsList.setMaxWidth(Double.MAX_VALUE);
        ScrollPane newsScroll = new ScrollPane(newsList);
        newsScroll.setFitToWidth(true);
        newsScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        newsScroll.getStyleClass().add("content-scroll");

        // ---- player head (toolbar derecha) ----
        playerHeadImage = new ImageView(ImageUtil.defaultHead());
        playerHeadImage.setFitWidth(36);
        playerHeadImage.setFitHeight(36);
        playerHeadImage.getStyleClass().add("player-head-image");
        playerHeadName = new Label("Player");
        playerHeadName.getStyleClass().add("player-head-name");
        HBox playerHeadBox = new HBox(10, playerHeadImage, playerHeadName);
        playerHeadBox.getStyleClass().add("player-head");
        playerHeadBox.setAlignment(Pos.CENTER_LEFT);
        playerHead = playerHeadBox;

        // ---- play panel (right, rework v2): selección visible (icono + nombre +
        // badge), CTA grande de launch, status del server y acciones por selección.
        // playInstance = playButton (Button es Region) para que showStartingUi/listener
        // (ocultar/mostrar el trigger de launch) sigan funcionando sin cambios. ----
        playSelectedIcon = new ImageView(ImageUtil.defaultIcon());
        playSelectedIcon.setFitWidth(56);
        playSelectedIcon.setFitHeight(56);
        playSelectedIcon.getStyleClass().add("play-selected-icon");
        playSelectedName = new Label("Sin instancia");
        playSelectedName.getStyleClass().add("play-selected-name");
        playSelectedBadge = new Label("—");
        playSelectedBadge.getStyleClass().add("badge");
        VBox selText = new VBox(4, playSelectedName, playSelectedBadge);
        selText.setAlignment(Pos.CENTER_LEFT);
        HBox playSelected = new HBox(12, playSelectedIcon, selText);
        playSelected.getStyleClass().add("play-selected");
        playSelected.setAlignment(Pos.CENTER_LEFT);
        playSelectedCard = playSelected;

        // CTA real (Button, no Label): verde, alto, para nuevos jugadores.
        playButton = new Button("JUGAR", iconView("play", 16));
        playButton.getStyleClass().add("play-cta");
        playButton.setMaxWidth(Double.MAX_VALUE);
        // con el juego corriendo el CTA se vuelve STOP (rojo, cuadrado) y lo
        // pulsado destruye el proceso; en verify/download el click se ignora.
        playButton.setOnAction(e -> {
            if (gameRunning) {
                stopGame();
                return;
            }
            if (launchActive) {
                return;
            }
            startGame();
        });
        Motion.attachAll(playButton);
        playInstance = playButton;

        // caption fija de la card de status ("Servidor"), no el nombre de la
        // instancia (ese ya vive en playSelected); vive/ muere con el status.
        instanceSelectLabel = new Label("SERVIDOR");
        instanceSelectLabel.getStyleClass().add("section-title");
        instanceSelectLabel.setMaxWidth(Double.MAX_VALUE);
        instanceSelectLabel.setWrapText(true);
        instanceSelectLabel.setVisible(false);
        instanceSelectLabel.setManaged(false);
        instanceSelectControl = instanceSelectLabel;

        progressBar = new ProgressBar(0);
        progressBar.setMaxWidth(Double.MAX_VALUE);
        progressBar.getStyleClass().add("progress-bar");
        infoStartingText = new Label("Descargando 0%");
        infoStartingText.getStyleClass().add("info-starting-game-text");
        StackPane progressStack = new StackPane(progressBar, infoStartingText);
        progressStack.getStyleClass().add("progress-bar-container");
        infoStartingBox = new StackPane(progressStack);
        infoStartingBox.getStyleClass().add("info-starting-game");
        infoStartingBox.setVisible(false);
        infoStartingBox.setManaged(false);

        // ---- toolbar (top): acciones globales (Fase 1.1) ----
        // OJO: add("a b") crea UNA clase con espacio → no matchea el CSS; usar addAll.
        newInstanceButton = new Button("Nueva instancia", Fonts.iconLabel("icon-account-add"));
        newInstanceButton.getStyleClass().addAll("toolbar-button", "primary");
        newInstanceButton.setOnAction(e -> openInstanceForm());
        // rework v5: Importar unificado (archivo + carpeta via mini popup);
        // el boton Carpeta separado desaparece (DnD sigue aceptando ambos).
        importFileButton = new Button("Importar", iconView("download", 14));
        importFileButton.getStyleClass().add("toolbar-button");
        importFileButton.setOnAction(e -> openImportPicker());
        Motion.attachAll(newInstanceButton);
        Motion.attachAll(importFileButton);
        // rework v4: descargas es icono SVG junto a los ajustes (derecha).
        // Novedades ya no tiene campana aquí: la entrada única es la pill del
        // strip inferior (aviso + acción), sin duplicar affordance.
        dlBtn = new Button("", iconView("download", 16));
        dlBtn.getStyleClass().addAll("toolbar-button", "icon-circle");
        dlBtn.setOnAction(e -> toggleDlPop());
        Motion.attachAll(dlBtn);
        settingsBtn = new Button("", iconView("menu", 16));
        settingsBtn.getStyleClass().add("toolbar-button");
        settingsBtn.setOnAction(e -> shell.openSettingsWindow(null));
        Motion.attachAll(settingsBtn);
        Region toolbarSpacer = new Region();
        HBox.setHgrow(toolbarSpacer, Priority.ALWAYS);
        /* el estado va DENTRO del bubble del botón de descargas (texto del
           botón), no como label aparte al lado. */
        HBox toolbar = new HBox(8, newInstanceButton, importFileButton,
            toolbarSpacer, dlBtn, settingsBtn, playerHead);
        toolbar.getStyleClass().add("toolbar");

        // ---- center: instance view persistente + overlay de progreso (el status
        // del server se mudó al play panel). La selección es DIRECTA acá. ----
        instancesList = new VBox(10);
        instancesList.getStyleClass().add("instances-List");
        instancesList.setMaxWidth(Double.MAX_VALUE);
        ScrollPane instanceScroll = new ScrollPane(instancesList);
        instanceScroll.setFitToWidth(true);
        instanceScroll.getStyleClass().add("content-scroll");
        VBox instanceArea = new VBox(instanceScroll);
        instanceArea.getStyleClass().add("instance-area");
        VBox.setVgrow(instanceScroll, Priority.ALWAYS);
        StackPane centerStack = new StackPane(instanceArea, infoStartingBox);
        // Fase 2.4: drag-drop de .mrpack/.zip/carpeta sobre el view → import.
        centerStack.setOnDragOver(e -> {
            if (e.getDragboard().hasFiles()) {
                e.acceptTransferModes(TransferMode.COPY);
            }
        });
        centerStack.setOnDragDropped(e -> {
            if (e.getDragboard().hasFiles()) {
                for (java.io.File dropped : e.getDragboard().getFiles()) {
                    importFrom(dropped.toPath());
                }
                e.setDropCompleted(true);
            }
        });

        // ---- presence board (usuarios conectados): header + card debajo del
        // status del server. Parte local: solo el perfil propio (cuenta activa
        // con skin head, instancia seleccionada, estado jugando/idle); las filas
        // ajenas se apilan en presenceRows cuando el backend comparta la
        // presencia (lista estilo amigos, sin sistema de amigos). ----
        Label presenceTitle = new Label("USUARIOS");
        presenceTitle.getStyleClass().add("section-title");
        presenceCount = new Label("1");
        presenceCount.getStyleClass().add("section-count");
        HBox presenceHeader = new HBox(8, presenceTitle, presenceCount);
        presenceHeader.setAlignment(Pos.CENTER_LEFT);

        presenceRows = new VBox(8);
        ScrollPane presenceScroll = new ScrollPane(presenceRows);
        presenceScroll.setFitToWidth(true);
        presenceScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        presenceScroll.getStyleClass().add("presence-scroll");
        /* la card crece hasta el fondo del rail (feedback 2026-12-25): el
           scroll interno absorbe las filas, no un max fijo que corta la
           seccion y deja hueco muerto debajo. */
        VBox.setVgrow(presenceScroll, Priority.ALWAYS);
        VBox presenceCard = new VBox(presenceScroll);
        presenceCard.getStyleClass().add("presence-card");
        presenceCard.setMaxWidth(Double.MAX_VALUE);

        // ---- play panel (right): selección + CTA + status + presence board
        // (rework v3: las opciones de management viven en el click de la instancia).
        // Feedback 2026-12-25: SIN línea entre grupos del rail — headers y cards
        // ya delimitan las secciones; la línea solo vive en el grupo de instancias
        // y bajo el toolbar.
        VBox playPanel = new VBox(12, playSelected, playButton, instanceSelectLabel, statusServer,
            presenceHeader, presenceCard);
        playPanel.getStyleClass().add("play-panel");
        playPanel.setAlignment(Pos.TOP_LEFT);
        VBox.setVgrow(presenceCard, Priority.ALWAYS);

        // ---- strip (bottom): aviso de novedades (pill clickeable con dot que
        // pulse al renderizar noticia nueva; abre el dialog de novedades) ----
        newsDot = new Circle(4);
        newsDot.getStyleClass().add("news-dot");
        Label newsPillTitle = new Label("Novedades");
        newsPillTitle.getStyleClass().add("news-pill-title");
        newsTickerText = new Label();
        newsTickerText.getStyleClass().add("news-pill-text");
        newsTickerText.setVisible(false);
        newsTickerText.setManaged(false);
        newsPill = new HBox(10, newsDot, newsPillTitle, newsTickerText);
        newsPill.getStyleClass().add("news-pill");
        newsPill.setAlignment(Pos.CENTER_LEFT);
        newsPill.setOnMouseClicked(e -> showNewsPopup());
        Motion.attachAll(newsPill);
        Region stripSpacer = new Region();
        HBox.setHgrow(stripSpacer, Priority.ALWAYS);
        HBox statusStrip = new HBox(12, newsPill, stripSpacer);
        statusStrip.getStyleClass().add("status-strip");

        // ---- popup de novedades: ventana propia (DialogWindow); la X nativa
        // del title bar cierra (la X propia era redundante, quitada 2026-12-23) ----
        Label newsTitle = new Label("Novedades");
        newsTitle.getStyleClass().add("instances-title");
        newsCount = new Label();
        newsCount.getStyleClass().add("section-count");
        Region newsSpacer = new Region();
        HBox.setHgrow(newsSpacer, Priority.ALWAYS);
        HBox newsHeader = new HBox(12, newsTitle, newsCount, newsSpacer);
        newsHeader.setAlignment(Pos.CENTER_LEFT);
        newsContent = new VBox(12, newsHeader, newsScroll);
        newsContent.getStyleClass().add("dialog-window");

        // ---- dropdown de descargas (rework v5): flyout arriba a la derecha con
        // header (titulo + count), fase + velocidad, barra slim, chips de meta y
        // lista de archivos con dot de estado; click en el icono ↓ abre/cierra.
        Label dlTitle = new Label("Descargas");
        dlTitle.getStyleClass().add("dl-title");
        dlCount = new Label();
        dlCount.getStyleClass().add("dl-count");
        dlCount.setVisible(false);
        dlCount.setManaged(false);
        Region dlHeaderSpacer = new Region();
        HBox.setHgrow(dlHeaderSpacer, Priority.ALWAYS);
        HBox dlHeader = new HBox(8, dlTitle, dlHeaderSpacer, dlCount);
        dlHeader.setAlignment(Pos.CENTER_LEFT);

        dlPhase = new Label();
        dlPhase.getStyleClass().add("dl-phase");
        dlSpeed = new Label();
        dlSpeed.getStyleClass().add("dl-speed");
        dlSpeed.setVisible(false);
        dlSpeed.setManaged(false);
        Region dlStatusSpacer = new Region();
        HBox.setHgrow(dlStatusSpacer, Priority.ALWAYS);
        HBox dlStatus = new HBox(10, dlPhase, dlStatusSpacer, dlSpeed);
        dlStatus.setAlignment(Pos.CENTER_LEFT);

        dlProgressBar = new ProgressBar(0);
        dlProgressBar.getStyleClass().add("dl-progress");
        dlProgressBar.setMaxWidth(Double.MAX_VALUE);
        dlProgressBar.setVisible(false);
        dlProgressBar.setManaged(false);

        dlMeta = new HBox(6);
        dlDivider = new Region();
        dlDivider.getStyleClass().add("section-divider");
        dlDivider.setMaxWidth(Double.MAX_VALUE);
        dlDivider.setVisible(false);
        dlDivider.setManaged(false);

        dlRows = new VBox(2);
        dlScroll = new ScrollPane(dlRows);
        dlScroll.setFitToWidth(true);
        /* pref = alto del contenido; max 280 → la lista crece hasta ahí y
           scrollea internamente (la card sigue al contenido, sin hueco muerto). */
        dlScroll.setMaxHeight(280);
        dlScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        dlScroll.getStyleClass().add("content-scroll");
        dlScroll.getStyleClass().add("dl-scroll");
        dlScroll.setVisible(false);
        dlScroll.setManaged(false);

        VBox dlCard = new VBox(12, dlHeader, dlStatus, dlProgressBar, dlMeta,
            dlDivider, dlScroll);
        dlCard.getStyleClass().add("dl-pop");
        /* el StackPane estira los hijos hasta su max → con max=pref la card
           sigue al contenido (idle compacto, lista larga capea en el scroll). */
        dlCard.setMaxHeight(Region.USE_PREF_SIZE);
        StackPane dlStack = new StackPane(dlCard);
        StackPane.setAlignment(dlCard, Pos.TOP_RIGHT);
        // abajo del toolbar (56) para no tapar los iconos
        StackPane.setMargin(dlCard, new Insets(56, 8, 0, 8));
        dlPop = new StackPane(dlStack);
        dlPop.setVisible(false);
        dlPop.setManaged(false);
        dlPop.setMouseTransparent(true);
        // click fuera de la card cierra el flyout (dropdown estándar)
        dlPop.setOnMouseClicked(e -> hideDlPop());

        HBox.setHgrow(instanceArea, Priority.ALWAYS);
        HBox main = new HBox(instanceArea, playPanel);
        /* Línea bajo el toolbar (feedback 2026-12-25): separa las acciones
           globales (Nueva instancia/Importar) del contenido. Vive en el top
           (VBox toolbar+divider): envolver el center en un VBox dejaba main a
           su pref height (rail cortado a mitad) — el top no se estira. */
        Region headerDivider = new Region();
        headerDivider.getStyleClass().add("section-divider");
        headerDivider.setMaxWidth(Double.MAX_VALUE);
        VBox topCol = new VBox(toolbar, headerDivider);
        BorderPane layout = new BorderPane();
        layout.setTop(topCol);
        layout.setCenter(main);
        layout.setBottom(statusStrip);
        root.getChildren().addAll(layout, dlPop);
        panelRoot = root;
        return root;
    }

    @Override
    public void attach(LauncherContext ctx, AppShell shell) {
        this.ctx = ctx;
        this.shell = shell;

        // PLAN-INSTANCES 3.3/3.4: dialog de creacion local (se arma acá porque
        // necesita ctx; el popup de lista ya esta en build()).
        instanceForm = new InstanceForm(ctx);
        instanceForm.serverNames(this::serverInstanceNames);
        instanceForm.onError(message -> shell.popupOpen("Error", message, "red", true, true, false));
        instanceForm.onCancel(this::cancelInstanceForm);
        instanceForm.onCreated(instance -> {
            instanceForm.close();
            ctx.launcherLog.info("Instancia local creada: " + instance.name());
            selectInstance(instance.name());
            renderInstanceView();
        });
        // PLAN-INSTANCES 4.3: el pack sin metadatos se completa desde el form
        instanceForm.onImport(spec -> {
            ModpackImport.Prepared prepared = pendingImport;
            pendingImport = null;
            if (prepared == null) {
                return;
            }
            importRow("Version y loader", "Listo");
            installPrepared(prepared, new ModpackImport.PackInfo(spec.name(), spec.minecraftVersion(),
                spec.loaderType(), spec.loaderBuild(), prepared.info().files(), prepared.info().warnings()));
        });


        shell.registerHomeStatusElements(serverStatusName, serverStatusText,
            statusPlayerContainer, playerCount, serverStatusIcon);
        shell.registerPlayerHead(playerHeadImage, playerHeadName);
        // el presence board se re-renderiza al cambiar la cuenta activa
        shell.setPresenceBoardRefresh(this::refreshPresenceAccount);
        // PLAN-PRESENCE F3: la lista remota llega del poll (thread del cliente);
        // los heads se decodifican acá (fuera del hilo FX) y se cachean por uuid
        // (se re-decodifican solo si el base64 cambió).
        ctx.presenceBoard.setPlayersConsumer(players -> {
            Map<String, String> heads = new LinkedHashMap<>();
            for (PresenceEntry p : players) {
                String headBase64 = p.head();
                if (headBase64 == null || headBase64.isEmpty()) {
                    continue;
                }
                String[] cached = remoteHeadCache.get(p.uuid());
                if (cached == null || !cached[0].equals(headBase64)) {
                    String uri = null;
                    try {
                        uri = SkinHead.createHeadTexture(headBase64);
                    } catch (Exception ignore) {
                        // skin rota → head default
                    }
                    cached = new String[] { headBase64, uri };
                    remoteHeadCache.put(p.uuid(), cached);
                }
                if (cached[1] != null) {
                    heads.put(p.uuid(), cached[1]);
                }
            }
            ctx.runLater(() -> {
                remotePlayers = players;
                remoteHeads = heads;
                repaintPresenceBoard();
            });
        });

        // V3: attach corre en el hilo FX — un runLater acá solo encolaba otra
        // tarea del mismo hilo y readConfigClient() (decrypt del .vdb) seguía
        // bloqueando la UI al arrancar. Con ctx.exec el trabajo va al worker;
        // presence.* es seguro desde workers (send() sincronizado, batch 0 X1).
        ctx.exec(() -> {
            try {
                JsonObject configClient = ctx.readConfigClient();
                boolean rpcEnabled = !(configClient.has("launcher_config")
                    && configClient.getAsJsonObject("launcher_config").has("discordPresenceEnabled")
                    && !configClient.getAsJsonObject("launcher_config").get("discordPresenceEnabled").getAsBoolean());
                ctx.presence.setEnabled(rpcEnabled);
            } catch (Exception e) {
                ctx.presence.setEnabled(true);
            }
            ctx.presence.setPage("home");
        });

        news();
        newsPoll = ctx.scheduleFixed(this::news, 60000);
        instancesSelect();

        playerHead.setOnMouseClicked(e -> shell.focusAccountSettingsTab());
        // playButton (rail launch) ya quedó cableado a startGame() en build().

        // Fase 2.3: atajos del home — F5 refresca la lista, Delete elimina la
        // seleccionada (con confirm). panelRoot necesita foco para recibir teclas.
        panelRoot.setFocusTraversable(true);
        panelRoot.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.F5) {
                renderInstanceView();
                e.consume();
            } else if (e.getCode() == KeyCode.DELETE && currentSelected != null) {
                /* mismo dos-clicks del item del menu: el primer DELETE arma y
                   re-muestra el menu de la tile con "Confirmar eliminación". */
                if (armedFor(currentSelected)) {
                    pendingDelete = null;
                    deleteInstance(currentSelected);
                } else {
                    Region tile = tileByName.get(currentSelected);
                    ContextMenu menu = menuByName.get(currentSelected);
                    if (tile != null && menu != null && tile.getScene() != null) {
                        armDelete(currentSelected);
                        menu.show(tile, menuX, menuY);
                    }
                }
                e.consume();
            }
        });
    }

    // ---------------------------------------------------------------- news

    private volatile String lastNewsSignature;
    private volatile boolean newsLoading;
    /** T7.4: el poll de news queda cancelable (se cancela al cerrar la ventana main). */
    private java.util.concurrent.ScheduledFuture<?> newsPoll;

    public void cancelNewsPoll() {
        if (newsPoll != null) {
            newsPoll.cancel(false);
        }
    }

    private void news() {
        if (newsLoading) {
            return;
        }
        newsLoading = true;
        ctx.exec(() -> {
            try {
                List<NewsItem> news;
                boolean failed = false;
                try {
                    news = ctx.remote.getNews();
                } catch (Exception e) {
                    news = List.of();
                    failed = true;
                }
                String signature = buildNewsSignature(news);
                if (!failed && signature.equals(lastNewsSignature)) {
                    return;
                }
                lastNewsSignature = signature;
                List<NewsItem> finalNews = news;
                boolean finalFailed = failed;
                ctx.runLater(() -> renderNewsList(finalNews, finalFailed));
            } finally {
                newsLoading = false;
            }
        });
    }

    /** `buildNewsSignature`: `publish_date|title|content` unido con `||`. */
    private static String buildNewsSignature(List<NewsItem> news) {
        List<String> parts = new ArrayList<>();
        for (NewsItem item : news) {
            String published = item.publishDate() == null ? "" : item.publishDate();
            String title = item.title() == null ? "" : item.title();
            String content = item.content() == null ? "" : item.content();
            parts.add(published + "|" + title + "|" + content);
        }
        return String.join("||", parts);
    }

    private void renderNewsList(List<NewsItem> news, boolean failed) {
        String first = news.isEmpty() || news.get(0).title() == null ? "" : news.get(0).title();
        if (newsTickerText != null) {
            newsTickerText.setText(truncateTitle(first, 48));
            boolean show = !first.isEmpty();
            newsTickerText.setVisible(show);
            newsTickerText.setManaged(show);
        }
        if (!news.isEmpty()) {
            pulseNewsDot();
        }
        newsList.getChildren().clear();
        if (newsCount != null) {
            newsCount.setText(String.valueOf(news.size()));
        }
        if (!news.isEmpty()) {
            for (int i = 0; i < news.size(); i++) {
                NewsItem item = news.get(i);
                newsList.getChildren().add(newsBlock(item.title(), dayOf(item.publishDate()),
                    monthOf(item.publishDate()), item.content(), item.author(), i == 0));
            }
            return;
        }
        if (failed) {
            newsList.getChildren().add(newsBlock("Error.", 1, "Enero",
                "No se pudo contactar con el servidor.\nPor favor verifique la configuracion :(", null, true));
        } else {
            newsList.getChildren().add(newsBlock("No se encontraron novedades.", 1, "Month",
                "Podes ver todas las novedades del server aca.", null, true));
        }
    }

    /** Título truncado con elipsis para la pill del strip (no rompe el layout). */
    private static String truncateTitle(String title, int max) {
        return title.length() <= max ? title : title.substring(0, max - 1) + "…";
    }

    /** Pulse del dot de la pill: escala 1 → 1.5 → 1 al renderizar noticia nueva. */
    private void pulseNewsDot() {
        if (newsDot == null) {
            return;
        }
        Timeline pulse = new Timeline(
            new KeyFrame(Duration.millis(450),
                new KeyValue(newsDot.scaleXProperty(), 1.5),
                new KeyValue(newsDot.scaleYProperty(), 1.5)),
            new KeyFrame(Duration.millis(900),
                new KeyValue(newsDot.scaleXProperty(), 1.0),
                new KeyValue(newsDot.scaleYProperty(), 1.0)));
        pulse.play();
    }

    /**
     * Card de novedad (rediseño 2026-12-23): fecha-tile verde (dia bold + mes
     * abreviado), titulo bold que crece, chevron a la derecha; el body (texto +
     * autor) colapsa al click del header. `open` decide el estado inicial
     * (el feed llega con la primera expandeda, como el accordion esperado).
     */
    private VBox newsBlock(String title, int day, String month, String content, String author, boolean open) {
        Label dayLabel = new Label(String.valueOf(day));
        dayLabel.getStyleClass().add("news-day");
        Label monthLabel = new Label(
            month.substring(0, Math.min(3, month.length())).toUpperCase(java.util.Locale.ROOT));
        monthLabel.getStyleClass().add("news-month");
        VBox dateTile = new VBox(0, dayLabel, monthLabel);
        dateTile.getStyleClass().add("news-date-tile");

        Label titleLabel = new Label(title == null ? "" : title);
        titleLabel.getStyleClass().add("news-title");
        titleLabel.setWrapText(true);
        /* maxWidth explícito antes de hgrow: sin él el Label con wrapText no
           absorbe el ancho extra del HBox y el chevron queda pegado al texto
           (mismo patrón que las filas del log de descargas). */
        titleLabel.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(titleLabel, Priority.ALWAYS);

        Label chevron = new Label(open ? "▾" : "▸");
        chevron.getStyleClass().add("news-chevron");

        HBox header = new HBox(12, dateTile, titleLabel, chevron);
        header.getStyleClass().add("news-header");
        header.setAlignment(Pos.CENTER_LEFT);

        Label contentLabel = new Label(content);
        contentLabel.setWrapText(true);
        contentLabel.getStyleClass().add("news-body");
        contentLabel.setMaxWidth(Double.MAX_VALUE);
        VBox bodyBox = new VBox(8, contentLabel);
        if (author != null && !author.isEmpty()) {
            Label authorLabel = new Label("Autor - " + author);
            authorLabel.getStyleClass().add("news-author");
            authorLabel.setMaxWidth(Double.MAX_VALUE);
            authorLabel.setAlignment(Pos.CENTER_RIGHT);
            bodyBox.getChildren().add(authorLabel);
        }
        bodyBox.setVisible(open);
        bodyBox.setManaged(open);

        VBox block = new VBox(10, header, bodyBox);
        block.getStyleClass().add("news-card");
        if (open) {
            block.getStyleClass().add("open");
        }
        header.setOnMouseClicked(e -> {
            boolean show = !bodyBox.isVisible();
            bodyBox.setVisible(show);
            bodyBox.setManaged(show);
            chevron.setText(show ? "▾" : "▸");
            if (show) {
                block.getStyleClass().add("open");
            } else {
                block.getStyleClass().remove("open");
            }
        });
        return block;
    }

    private static final String[] MONTHS = { "Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio",
        "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre" };

    /** Formatos extra además de los ISO: el RSS entrega `pubDate` RFC 822
     * (`Fri, 05 Dec 2025 20:00:00 GMT`), que `LocalDate.parse` no entiende. */
    private static final java.time.format.DateTimeFormatter[] DATE_FORMATS = {
        java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME,
        java.time.format.DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss z", java.util.Locale.ENGLISH),
        java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
        java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"),
    };

    private static LocalDate parseDate(String publishDate) {
        if (publishDate == null) {
            return null;
        }
        String s = publishDate.trim();
        try {
            return LocalDate.parse(s);
        } catch (Exception ignore) {
        }
        try {
            return OffsetDateTime.parse(s).toLocalDate();
        } catch (Exception ignore) {
        }
        try {
            return ZonedDateTime.parse(s).toLocalDate();
        } catch (Exception ignore) {
        }
        // OJO: fmt.parse() devuelve un Parsed interno (no instanceof LocalDateTime),
        // por eso se parsea explícitamente con cada tipo.
        for (java.time.format.DateTimeFormatter fmt : DATE_FORMATS) {
            try {
                // El original (`new Date(e)` + getDate()) muestra la fecha en zona
                // horaria local → convertir igual que JS.
                return ZonedDateTime.parse(s, fmt)
                    .withZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalDate();
            } catch (Exception ignore) {
            }
            try {
                return java.time.LocalDateTime.parse(s, fmt).toLocalDate();
            } catch (Exception ignore) {
            }
            try {
                return LocalDate.parse(s, fmt);
            } catch (Exception ignore) {
            }
        }
        return null;
    }

    private static int dayOf(String publishDate) {
        LocalDate d = parseDate(publishDate);
        return d != null ? d.getDayOfMonth() : 1;
    }

    private static String monthOf(String publishDate) {
        LocalDate d = parseDate(publishDate);
        return d != null ? MONTHS[d.getMonthValue() - 1] : "Month";
    }

    // ---------------------------------------------------------------- instancias

    /**
     * T2.4 + PLAN-INSTANCES 1.4: lista unificada. La parte del servidor se
     * cachea igual que antes (un fetch vacío NO se cachea: la próxima llamada
     * reintenta en vez de envenenar la sesión); las locales se leen de disco en
     * cada llamada (listado de carpetas, barato) para que crear/importar se vean
     * al instante sin invalidar la cache de red.
     */
    private List<InstanceEntry> instancesCached() {
        List<InstanceEntry> cached = cachedInstances;
        if (cached == null) {
            cached = ctx.remote.getInstanceList();
            if (!cached.isEmpty()) {
                cachedInstances = cached;
            }
        }
        return ctx.instanceStore().unified(cached);
    }

    private void instancesSelect() {
        ctx.exec(() -> {
            try {
                JsonObject configClient = ctx.readConfigClient();
                Integer accountSelected = intOrNull(configClient, "account_selected");
                String accountName = accountSelected != null
                    ? str(ctx.db.readData("accounts", accountSelected).orElse(null), "name")
                    : null;

                List<InstanceEntry> instances = instancesCached();
                String instanceSelect = str(configClient, "instance_selct");
                if (instanceSelect == null || find(instances, instanceSelect) == null) {
                    instanceSelect = null;
                }

                ctx.runLater(() -> {
                    if (instances.size() == 1) {
                        instanceSelectControl.setVisible(false);
                        instanceSelectControl.setManaged(false);
                    }
                });

                InstanceEntry selected = null;
                String chosen = instanceSelect;

                if (chosen == null) {
                    InstanceEntry next = LoginPanel.firstNonWhitelist(instances);
                    if (next != null) {
                        chosen = next.name();
                        selected = next;
                        configClient.addProperty("instance_selct", chosen);
                        ctx.updateConfigClient(configClient);
                    }
                }

                for (InstanceEntry instance : instances) {
                    if (Boolean.TRUE.equals(instance.whitelistActive())) {
                        boolean allowed = instance.whitelist() != null && instance.whitelist().contains(accountName);
                        if (!allowed && instance.name() != null && instance.name().equals(chosen)) {
                            InstanceEntry next = LoginPanel.firstNonWhitelist(instances);
                            if (next != null) {
                                chosen = next.name();
                                selected = next;
                                JsonObject cc = ctx.readConfigClient();
                                cc.addProperty("instance_selct", chosen);
                                ctx.updateConfigClient(cc);
                            }
                        }
                    }
                    if (instance.name() != null && instance.name().equals(chosen)) {
                        selected = instance;
                    }
                }
                if (selected == null) {
                    selected = find(instances, chosen);
                }

                InstanceEntry finalSelected = selected;
                String finalChosen = chosen;

                ctx.runLater(() -> {
                    currentSelected = finalChosen;
                    if (finalSelected != null) {
                        shell.setStatusTarget(finalSelected.name());
                        // el label de la card es el nombre del server del status
                        // (nameServer), no el nombre de la instancia.
                        shell.setStatus(AppShell.statusJson(finalSelected), null);
                    } else {
                        shell.setStatusTarget(null);
                        shell.setStatus(null, null);
                    }
                    updateStatusVisibility(finalSelected);
                    updateRail(finalSelected);
                });

                ctx.presence.setPlayerName(accountName);
                ctx.presence.setInstanceName(finalSelected != null ? finalSelected.name() : null);
                refreshPresenceBoard(finalChosen);
                renderInstanceView();
            } catch (Exception e) {
                ctx.launcherLog.error("instancesSelect: " + e.getMessage());
            }
        });
    }

    /**
     * Fase 1.4: la lista de instancias es un view persistente en el centro (ya no
     * es un popup). Renderiza secciones Instancias/Custom + rows, marca la
     * seleccionada, actualiza el label del rail y el enablement de las acciones.
     */
    private void renderInstanceView() {
        ctx.exec(() -> {
            try {
                JsonObject configClient = ctx.readConfigClient();
                String instanceSelect = str(configClient, "instance_selct");
                Integer accountSelected = intOrNull(configClient, "account_selected");
                String accountName = accountSelected != null
                    ? str(ctx.db.readData("accounts", accountSelected).orElse(null), "name")
                    : null;
                List<InstanceEntry> instances = instancesCached();

                ctx.runLater(() -> {
                    currentSelected = instanceSelect;
                    instancesList.getChildren().clear();
                    // Fase 2.1/2.2: tiles agrupados por seccion colapsable
                    // (Instancias/Custom). La whitelist solo filtra las del servidor.
                    FlowPane serverTiles = new FlowPane(12, 12);
                    serverTiles.getStyleClass().add("tile-flow");
                    FlowPane localTiles = new FlowPane(12, 12);
                    localTiles.getStyleClass().add("tile-flow");
                    boolean anyServer = false;
                    boolean anyLocal = false;
                    InstanceEntry selectedEntry = null;
                    for (InstanceEntry instance : instances) {
                        if (!instance.isLocal() && Boolean.TRUE.equals(instance.whitelistActive())) {
                            if (instance.whitelist() == null || !instance.whitelist().contains(accountName)) {
                                continue;
                            }
                        }
                        if (instance.name() != null && instance.name().equals(instanceSelect)) {
                            selectedEntry = instance;
                        }
                        if (instance.isLocal()) {
                            anyLocal = true;
                            localTiles.getChildren().add(instanceTile(instance, instanceSelect));
                        } else {
                            anyServer = true;
                            serverTiles.getChildren().add(instanceTile(instance, instanceSelect));
                        }
                    }
                    if (anyServer) {
                        instancesList.getChildren().add(sectionBox("Instancias", serverTiles));
                        if (anyLocal) {
                            /* línea 1px entre grupos (Instancias | Custom) para
                               que cada sección se lea como unidad. */
                            Region groupDivider = new Region();
                            groupDivider.getStyleClass().add("section-divider");
                            groupDivider.setMaxWidth(Double.MAX_VALUE);
                            instancesList.getChildren().add(groupDivider);
                        }
                    }
                    if (anyLocal) {
                        instancesList.getChildren().add(sectionBox("Custom", localTiles));
                    }
                    updateRail(selectedEntry);
                });
            } catch (Exception e) {
                ctx.launcherLog.error("renderInstanceView: " + e.getMessage());
            }
        });
    }

    /**
     * Fase 2.1: tile de instancia (icono + nombre + badge). Click selecciona;
     * doble-click lanza; click derecho abre el context menu (locales: Exportar/
     * Duplicar/Eliminar). Las del servidor no tienen icono → default.
     */
    /**
     * Tile estilo Modrinth (rework v4): card oscura con icono grande, círculo de
     * selección arriba a la derecha y chip de play abajo a la derecha; nombre +
     * subtítulo (versión · loader) debajo. Click selecciona, doble-click y chip
     * lanzan, click derecho abre el menú de opciones con iconos SVG.
     */
    private Region instanceTile(InstanceEntry instance, String instanceSelect) {
        javafx.scene.image.Image custom = null;
        LocalInstance local = instance.local();
        if (local != null && local.icon() != null && !local.icon().isBlank()) {
            try {
                javafx.scene.image.Image img = ImageUtil.file(local.icon());
                if (!img.isError()) {
                    custom = img;
                }
            } catch (Exception ignore) {
            }
        }
        ImageView icon = new ImageView(custom != null ? custom : defaultIconFor(instance));
        icon.setFitWidth(84);
        icon.setFitHeight(84);

        boolean selectedTile = instance.name() != null && instance.name().equals(instanceSelect);

        Circle sel = new Circle(8);
        sel.getStyleClass().add("tile-sel");
        if (selectedTile) {
            sel.getStyleClass().add("on");
        }
        StackPane.setAlignment(sel, Pos.TOP_RIGHT);
        /* Margen negativo: el badge vive en la esquina del padding de la
           tarjeta, fuera del icono (antes con margin 8 se superponía al
           icono; ahora casi del todo, sin salirse del borde redondeado). */
        StackPane.setMargin(sel, new Insets(-6));

        // con el juego corriendo el chip de play se vuelve stop rojo (cuadrado)
        // y cierra la instancia, igual que el CTA del play panel; SOLO en el tile
        // de la instancia lanzada (runningInstance), no en todas las visibles.
        StackPane chip;
        String iname = instance.name();
        boolean running = gameRunning && iname != null && iname.equals(runningInstance);
        boolean starting = launchActive && !gameRunning && iname != null
                && iname.equals(runningInstance);
        if (running) {
            Rectangle chipBg = new Rectangle(28, 28);
            chipBg.setArcWidth(8);
            chipBg.setArcHeight(8);
            chipBg.getStyleClass().add("tile-play-bg-stop");
            chip = new StackPane(chipBg, iconView("stop", 14));
        } else if (starting) {
            /* estado loading: arco girando (spinner), solo en el tile de la
               instancia lanzada; el chip verde plano no se leía como carga. */
            Circle ring = new Circle(11);
            ring.getStyleClass().add("tile-loading-ring");
            chip = new StackPane(ring);
            RotateTransition spin = new RotateTransition(Duration.millis(900), ring);
            spin.setByAngle(360);
            spin.setCycleCount(javafx.animation.Animation.INDEFINITE);
            spin.play();
        } else {
            Circle chipBg = new Circle(14);
            chipBg.getStyleClass().add("tile-play-bg");
            chip = new StackPane(chipBg, iconView("play", 13));
        }
        chip.getStyleClass().add("tile-play");
        StackPane.setAlignment(chip, Pos.BOTTOM_RIGHT);
        /* Idem sel: el chip de play queda en la esquina del padding, con solo
           un beso al icono (margin 8 lo superponía ~20px). */
        StackPane.setMargin(chip, new Insets(-8));
        chip.setOnMouseClicked(e -> {
            if (e.getButton() != MouseButton.PRIMARY) {
                return; /* derecho cae en el context menu del tile */
            }
            e.consume();
            if (gameRunning) {
                if (running) {
                    stopGame();
                }
                return; /* no relanzar otra instancia con una en curso */
            }
            if (launchActive) {
                return; /* verify/download en curso: click sin efecto */
            }
            startGame(instance.name());
        });
        Motion.attachAll(chip);

        // StackPane estira los Region hijos al área de contenido → el chip
        // (un StackPane) quedaba centrado pese al alignment; max-size lo fija.
        chip.setMaxSize(28, 28);
        StackPane card = new StackPane(icon, sel, chip);
        card.getStyleClass().add("tile-card");

        Label name = new Label(instance.name());
        name.getStyleClass().add("tile-name");
        name.setWrapText(true);
        name.setPrefWidth(116);
        Label sub = new Label(instanceSubtitle(instance));
        sub.getStyleClass().add("tile-sub");
        sub.setWrapText(true);
        sub.setPrefWidth(116);

        VBox tile = new VBox(6, card, name, sub);
        tile.getStyleClass().add("tile");
        tile.setUserData(instance.name());
        if (selectedTile) {
            tile.getStyleClass().add("active");
        }

        tile.setOnMouseClicked(e -> {
            // click derecho = menú contextual (context requested); nunca selección
            // ni launch (si no, un right-click tras un left-click cuenta clickCount
            // 2 y lanza la instancia en vez de abrir el menú).
            if (e.getButton() != MouseButton.PRIMARY) {
                return;
            }
            if (gameRunning) {
                if (instance.name() != null && instance.name().equals(runningInstance)) {
                    stopGame();
                }
                return;
            }
            if (launchActive) {
                return;
            }
            if (e.getClickCount() >= 2) {
                startGame(instance.name());
            } else {
                selectInstance(instance.name());
            }
        });
        Motion.attachAll(tile);

        ArmableMenu menu = new ArmableMenu();
        /* boton completo verde como el CTA JUGAR (-element-color) con glyph
           blanco; el icono play-green (glyph verde) leia flojo en la fila
           (feedback 2026-12-26). */
        MenuItem play = new MenuItem("Jugar", iconView("play", 15));
        play.getStyleClass().add("menu-play");
        play.setOnAction(e -> startGame(instance.name()));
        menu.getItems().add(play);
        // abrir la carpeta local de la instancia aplica a servidor y local:
        // todas viven en el instance store (pathOf(name)).
        menu.getItems().add(menuItem("Abrir carpeta", "folder", () -> openFolder(instance.name())));
        if (instance.isLocal()) {
            menu.getItems().add(menuItem("Editar", "edit", () -> editInstance(instance.name())));
            menu.getItems().add(menuItem("Duplicar", "copy", () -> duplicateInstance(instance.name())));
            menu.getItems().add(menuItem("Exportar", "archive", () -> exportInstance(instance.name())));
            /* sin separator antes del Eliminar: el boton rojo completo ya lo
               separa visualmente del resto (feedback 2026-12-26). */
            menu.getItems().add(deleteMenuItem(instance.name(), tile, menu));
        }
        tile.setOnContextMenuRequested(e -> {
            menuX = e.getScreenX();
            menuY = e.getScreenY();
            menu.show(tile, e.getScreenX(), e.getScreenY());
            e.consume();
        });
        return tile;
    }

    /** Icono SVG rasterizado (resources/icons) a un tamaño de display. */
    private static ImageView iconView(String name, double size) {
        ImageView iv = new ImageView(ImageUtil.icon(name));
        iv.setFitWidth(size);
        iv.setFitHeight(size);
        return iv;
    }

    private static MenuItem menuItem(String text, String icon, Runnable action) {
        MenuItem item = new MenuItem(text);
        item.setGraphic(iconView(icon, 15));
        item.setOnAction(e -> action.run());
        return item;
    }

    /** Abre la carpeta de la instancia local (Desktop.OPEN del SO). */
    private void openFolder(String name) {
        try {
            java.nio.file.Path dir = ctx.instanceStore().pathOf(name);
            java.awt.Desktop desktop = java.awt.Desktop.getDesktop();
            if (desktop.isSupported(java.awt.Desktop.Action.OPEN)) {
                desktop.open(dir.toFile());
            }
        } catch (Exception e) {
            shell.popupOpen("Error", errMsg(e), "red", true, true, false);
        }
    }

    /** Subtítulo de la tile: versión · loader; fallback Custom/Instancias. */
    private static String instanceSubtitle(InstanceEntry instance) {
        StringBuilder sb = new StringBuilder();
        if (instance.loadder() != null && instance.loadder().minecraftVersion() != null) {
            sb.append(instance.loadder().minecraftVersion());
            String loader = instance.loadder().loadderType();
            if (loader != null && !"none".equals(loader)) {
                sb.append(" · ").append(loader);
            }
        }
        if (sb.length() == 0) {
            sb.append(instance.isLocal() ? "Custom" : "Instancias");
        }
        return sb.toString();
    }

    /** Fase 2.2: seccion colapsable (header con count que muestra/oculta sus tiles). */
    private VBox sectionBox(String name, FlowPane tiles) {
        /* header redesign: chevron + titulo + chip de count (verde), no texto
           corrido "▾ SERVIDOR · 3" — el count pide acento y el chevron colapsa. */
        Label chevron = new Label("▾");
        chevron.getStyleClass().add("section-chevron");
        Label title = new Label(name.toUpperCase());
        title.getStyleClass().add("section-title");
        Label count = new Label(String.valueOf(tiles.getChildren().size()));
        count.getStyleClass().add("section-count");
        HBox header = new HBox(8, chevron, title, count);
        header.getStyleClass().add("section-header");
        header.setAlignment(Pos.CENTER_LEFT);
        header.setOnMouseClicked(e -> {
            boolean show = !tiles.isVisible();
            tiles.setVisible(show);
            tiles.setManaged(show);
            chevron.setText(show ? "▾" : "▸");
        });
        VBox box = new VBox(8, header, tiles);
        box.getStyleClass().add("instance-section-box");
        return box;
    }

    /**
     * Estado del play panel según la instancia seleccionada: selección visible
     * (icono + nombre + badge), CTA habilitado y Dup/Export/Eliminar solo locales.
     */
    private void updateRail(InstanceEntry selected) {
        boolean local = selected != null && selected.isLocal();
        playButton.setDisable(selected == null);

        playSelectedCard.getStyleClass().remove("active");
        if (selected != null) {
            playSelectedCard.getStyleClass().add("active");
        }
        playSelectedName.setText(selected != null ? selected.name() : "Sin instancia");
        playSelectedBadge.getStyleClass().removeAll("local", "server");
        if (selected != null) {
            playSelectedBadge.getStyleClass().add(local ? "local" : "server");
            playSelectedBadge.setText(local ? "CUSTOM" : "INSTANCIAS");
            playSelectedIcon.setImage(selectedIcon(selected));
        } else {
            playSelectedBadge.setText("—");
            playSelectedIcon.setImage(ImageUtil.defaultIcon());
        }
    }

    /** Icono de la instancia seleccionada para el play panel (56px; default si no hay). */
    private static javafx.scene.image.Image selectedIcon(InstanceEntry instance) {
        LocalInstance local = instance.local();
        if (local != null && local.icon() != null && !local.icon().isBlank()) {
            try {
                javafx.scene.image.Image image = ImageUtil.file(local.icon());
                if (!image.isError()) {
                    return image;
                }
            } catch (Exception ignore) {
            }
        }
        return defaultIconFor(instance);
    }

    /**
     * Icono default de una instancia sin icono custom (2026-12-22): por version
     * de Minecraft — latest_release → block de grass (vanilla), latest_snapshot →
     * mesa de trabajo (snapshot); el resto queda con el icono del launcher.
     */
    private static javafx.scene.image.Image defaultIconFor(InstanceEntry instance) {
        /* las instancias custom (locales) llevan custom.png como default
           (pedido 2026-12-26); el resto sigue por version (grass/mesa). */
        if (instance.isLocal()) {
            return ImageUtil.defaultCustom();
        }
        String version = instance.loadder() != null ? instance.loadder().minecraftVersion() : null;
        if ("latest_release".equals(version)) {
            return ImageUtil.defaultVanilla();
        }
        if ("latest_snapshot".equals(version)) {
            return ImageUtil.defaultSnapshot();
        }
        return ImageUtil.defaultIcon();
    }

    private void showNewsPopup() {
        ctx.runLater(() -> {
            if (newsDialog == null) {
                newsDialog = new DialogWindow(ctx);
            }
            /* 840x644: +20% de ancho y +10% de alto sobre la 700x585 anterior
               (pedidos sucesivos 2026-12-23); alto fijo, el scroll absorbe. */
            newsDialog.open(newsContent, "Novedades", 840, 644, true);
        });
    }



    /** Editar instancia local: el form de creacion reusado en modo edicion. */
    private void editInstance(String name) {
        ctx.exec(() -> {
            try {
                LocalInstance local = ctx.instanceStore().find(name).orElse(null);
                if (local != null) {
                    ctx.runLater(() -> instanceForm.openEdit(local));
                }
            } catch (Exception e) {
                ctx.launcherLog.error("editar instancia: " + e.getMessage());
            }
        });
    }

    private void duplicateInstance(String name) {
        ctx.exec(() -> {
            try {
                LocalInstance copy = ctx.instanceStore().duplicate(name);
                ctx.runLater(() -> {
                    ctx.launcherLog.info("Instancia duplicada: " + copy.name());
                    renderInstanceView();
                });
            } catch (Exception e) {
                ctx.runLater(() -> shell.popupOpen("Error", errMsg(e), "red", true, true, false));
            }
        });
    }

    private void exportInstance(String name) {
        javafx.stage.FileChooser chooser = new javafx.stage.FileChooser();
        chooser.setTitle("Exportar instancia");
        chooser.getExtensionFilters().add(
            new javafx.stage.FileChooser.ExtensionFilter("Modrinth pack (*.mrpack)", "*.mrpack"));
        chooser.getExtensionFilters().add(
            new javafx.stage.FileChooser.ExtensionFilter("Zip de instancia (*.zip)", "*.zip"));
        java.io.File file = chooser.showSaveDialog(window());
        if (file == null) {
            return;
        }
        java.nio.file.Path dest = file.toPath();
        ctx.exec(() -> {
            try {
                if (dest.toString().toLowerCase().endsWith(".mrpack")) {
                    ModpackExport.exportMrpack(ctx.instanceStore(), name, dest);
                } else {
                    ModpackExport.exportZip(ctx.instanceStore(), name, dest);
                }
                ctx.runLater(() -> shell.popupOpen("Export",
                    "Instancia exportada a " + dest.getFileName(), "var(--color)", true, true, false));
            } catch (Exception e) {
                ctx.runLater(() -> shell.popupOpen("Error", errMsg(e), "red", true, true, false));
            }
        });
    }

    /**
     * Confirmacion de borrado en dos clicks sobre el mismo item del menu
     * (feedback 2026-12-26): el primer click arma el estado — el item pasa a
     * "Confirmar" y el menu queda abierto (hide ignorado una vez) — el
     * segundo borra.
     * El popup con OK anterior era ruido (se re-mostraba fuera de contexto);
     * el arm expira a los 5 s para no dejar un estado colgado.
     */
    private MenuItem deleteMenuItem(String name, Region tile, ArmableMenu menu) {
        /* boton completo rojo via .danger (mismo #f25573 que el STOP) con
           glyph blanco; el feedback pidio el boton entero rojo (2026-12-26). */
        MenuItem item = new MenuItem("Eliminar", iconView("trash", 15));
        item.getStyleClass().add("danger");
        item.setOnAction(e -> {
            if (armedFor(name)) {
                pendingDelete = null;
                deleteInstance(name);
            } else {
                armDelete(name);
                /* el select cierra el menu con hide() en el mismo handler: se
                   ignoran (dos llamadas) para que el swap a "Confirmar" no
                   parpadee ni cierre el menu (hide→show era el blink). */
                menu.blockHides();
            }
        });
        menu.setOnShowing(e -> item.setText(armedFor(name) ? "Confirmar" : "Eliminar"));
        tileByName.put(name, tile);
        menuByName.put(name, menu);
        deleteItemByName.put(name, item);
        return item;
    }

    /**
     * Menu del tile que ignora los hide del select mientras se arma el estado
     * de confirmacion (blink 2026-12-26). hideAllMenus emite DOS hide() sobre
     * la raiz (contextMenu.hide() + parentPopup.hide()) en el mismo dispatch:
     * el bloqueo cubre ambas y cae en el proximo pulse, asi el auto-hide por
     * click fuera y el cierre del confirm siguen funcionando normales.
     */
    private static final class ArmableMenu extends ContextMenu {
        private boolean blockHide;

        void blockHides() {
            blockHide = true;
            javafx.application.Platform.runLater(() -> blockHide = false);
        }

        @Override
        public void hide() {
            if (blockHide) {
                return;
            }
            super.hide();
        }
    }

    /** Arma el estado de confirmacion: pending + texto del item directo. */
    private void armDelete(String name) {
        pendingDelete = name;
        pendingDeleteAt = System.currentTimeMillis();
        MenuItem item = deleteItemByName.get(name);
        if (item != null) {
            item.setText("Confirmar");
        }
    }

    private boolean armedFor(String name) {
        return name != null && name.equals(pendingDelete)
            && System.currentTimeMillis() - pendingDeleteAt < 5000;
    }

    private void deleteInstance(String name) {
        ctx.exec(() -> {
            try {
                ctx.instanceStore().delete(name);
                String selected = str(ctx.readConfigClient(), "instance_selct");
                ctx.runLater(() -> {
                    ctx.launcherLog.info("Instancia eliminada: " + name);
                    if (name.equals(selected)) {
                        // deja seleccionada la primera disponible de la lista unificada
                        InstanceEntry next = LoginPanel.firstNonWhitelist(instancesCached());
                        if (next != null) {
                            selectInstance(next.name());
                        }
                    }
                    renderInstanceView();
                });
            } catch (Exception e) {
                ctx.runLater(() -> shell.popupOpen("Error", errMsg(e), "red", true, true, false));
            }
        });
    }

    /**
     * El status por instancia no es forzoso: la card del server solo se muestra
     * si la instancia comparte `status` con ip (server real). Sin eso, la row
     * placeholder ("Server - 0 ms") no aporta → se oculta y se libera del layout.
     */
    private void updateStatusVisibility(InstanceEntry entry) {
        if (statusServerCard == null) {
            return;
        }
        JsonObject st = entry != null ? AppShell.statusJson(entry) : null;
        boolean show = st != null && st.has("ip") && !st.get("ip").isJsonNull()
            && !st.get("ip").getAsString().isBlank();
        statusServerCard.setVisible(show);
        statusServerCard.setManaged(show);
        instanceSelectLabel.setVisible(show);
        instanceSelectLabel.setManaged(show);
    }

    // ------------------------------------------------------- presence board

    /** Fila del presence board (perfil mostrado: propio o remoto del backend). */
    private record PresenceRow(String name, String instance, boolean playing, boolean self, String headUri) {
    }

    /** Refresh del presence board usando currentSelected (transiciones de juego). */
    private void refreshPresenceBoard() {
        refreshPresenceBoard(null, null);
    }

    /**
     * Render del presence board (parte local): mi propio perfil — cuenta activa
     * (nombre + skin head), instancia seleccionada y estado (jugando/idle).
     * Se dispara al cambiar cuenta (hook de AppShell), instancia o estado del
     * juego; además pushea la presencia al backend (PLAN-PRESENCE F2/F3) — la
     * fila propia se muestra con chip TÚ y las remotas llegan del poll filtrando
     * el uuid propio.
     *
     * `instanceOverride`: la instancia recién elegida — currentSelected aún no
     * se actualizó en el hilo FX y leerlo daría el valor viejo.
     * `accountOverride`: el account resuelto que dispara el hook de AppShell —
     * el configClient.account_selected se escribe DESPUES del select, así que
     * releerlo daría el perfil viejo (bug: había que reiniciar para verlo).
     */
    private void refreshPresenceBoard(String instanceOverride) {
        refreshPresenceBoard(null, instanceOverride);
    }

    /** Hook de AppShell: cuenta activa cambiada (account null = offline). */
    private void refreshPresenceAccount(JsonObject account) {
        refreshPresenceBoard(account, null);
    }

    private void refreshPresenceBoard(JsonObject accountOverride, String instanceOverride) {
        ctx.exec(() -> {
            String name = null;
            String base64 = null;
            JsonObject account = accountOverride;
            if (account == null) {
                try {
                    JsonObject configClient = ctx.readConfigClient();
                    Integer accountSelected = intOrNull(configClient, "account_selected");
                    account = accountSelected != null
                        ? ctx.db.readData("accounts", accountSelected).orElse(null)
                        : null;
                } catch (Exception e) {
                    ctx.launcherLog.error("presenceBoard: " + e.getMessage());
                }
            }
            if (account != null) {
                name = str(account, "name");
                base64 = AppShell.skinBase64(account);
            }
            String headUri = null;
            if (base64 != null) {
                try {
                    headUri = SkinHead.createHeadTexture(base64);
                } catch (Exception ignore) {
                    // skin rota → head default (fallback del original)
                }
            }
            String instance = instanceOverride != null ? instanceOverride : currentSelected;
            boolean playing = gameRunning;
            // PLAN-PRESENCE F2: push de mi presencia al backend (PUT síncrono
            // en el worker); sin cuenta activa se borra la entrada (clear).
            String uuid = account != null ? str(account, "uuid") : null;
            if (uuid != null && !uuid.isEmpty() && name != null && !name.isEmpty()) {
                ctx.presenceBoard.submit(uuid, name, base64, instance, playing);
            } else {
                ctx.presenceBoard.clear();
            }
            String finalName = name;
            String finalHeadUri = headUri;
            boolean hasName = name != null && !name.isEmpty();
            String finalInstance = instance;
            boolean finalPlaying = playing;
            String finalUuid = uuid;
            ctx.runLater(() -> {
                selfUuid = finalUuid;
                selfName = finalName;
                selfInstance = finalInstance;
                selfPlaying = finalPlaying;
                selfHeadUri = finalHeadUri;
                selfHasName = hasName;
                repaintPresenceBoard();
            });
        });
    }

    /** Combina la fila propia (local) + las remotas del poll (filtro uuid propio). */
    private void repaintPresenceBoard() {
        List<PresenceRow> rows = new ArrayList<>();
        rows.add(new PresenceRow(selfName, selfInstance, selfPlaying, true, null));
        for (PresenceEntry p : PresenceClient.others(remotePlayers, selfUuid)) {
            rows.add(new PresenceRow(p.name(), p.instance(), "playing".equals(p.state()), false,
                remoteHeads.get(p.uuid())));
        }
        paintPresenceRows(rows, selfHeadUri, selfHasName);
    }

    /** Pinta las filas del presence board (hilo FX): head, nombre, instancia, estado. */
    private void paintPresenceRows(List<PresenceRow> rows, String selfHeadUri, boolean hasName) {
        presenceCount.setText(String.valueOf(rows.size()));
        presenceRows.getChildren().clear();
        ImageView selfHead = null;
        for (PresenceRow row : rows) {
            ImageView head = new ImageView(ImageUtil.defaultHead());
            head.setFitWidth(40);
            head.setFitHeight(40);
            head.getStyleClass().add("presence-head");
            Rectangle clip = new Rectangle(40, 40);
            clip.setArcWidth(10);
            clip.setArcHeight(10);
            head.setClip(clip);
            if (!row.self() && row.headUri() != null) {
                // presencia remota con skin: head del payload (cacheado fuera de FX)
                head.setImage(ImageUtil.fromDataUri(row.headUri()));
            }
            if (row.self()) {
                selfHead = head;
            }
            /* Nombre de cuenta: max 16 chars (Mojang) pero la columna de texto
               del rail (320px) da ~140px y la fila propia lleva el chip TÚ →
               se trunca a 12 chars con elipsis y el tooltip muestra el
               nombre completo (sin perder info ni desbordar el badge). */
            String rawName = row.name() != null && !row.name().isEmpty() ? row.name() : "Offline";
            String displayName = rawName.length() > 12 ? rawName.substring(0, 11) + "…" : rawName;
            Label name = new Label(displayName);
            name.getStyleClass().add("presence-name");
            if (!displayName.equals(rawName)) {
                Tooltip.install(name, new Tooltip(rawName));
            }
            javafx.scene.Node nameNode = name;
            if (row.self()) {
                /* chip "TÚ" junto al nombre: distingue la fila propia de los
                   ajenos sin abultar (tinte de acento, 10px). */
                Label you = new Label("TÚ");
                you.getStyleClass().addAll("badge", "you");
                HBox nameRow = new HBox(6, name, you);
                nameRow.setAlignment(Pos.CENTER_LEFT);
                nameNode = nameRow;
            }
            Label instance = new Label(row.instance() != null && !row.instance().isEmpty() ? row.instance() : "—");
            instance.getStyleClass().add("presence-sub");
            instance.setMaxWidth(Double.MAX_VALUE);
            instance.setWrapText(true);
            VBox text = new VBox(1, nameNode, instance);
            HBox.setHgrow(text, Priority.ALWAYS);
            Label status = new Label(row.playing() ? "JUGANDO" : "EN ESPERA");
            status.getStyleClass().add("badge");
            if (row.playing()) {
                status.getStyleClass().add("playing");
            }
            HBox line = new HBox(12, head, text, status);
            line.getStyleClass().add("presence-row");
            line.setAlignment(Pos.CENTER_LEFT);
            presenceRows.getChildren().add(line);
        }
        if (selfHead != null) {
            if (selfHeadUri != null) {
                selfHead.setImage(ImageUtil.fromDataUri(selfHeadUri));
            } else if (!hasName) {
                /* sin cuenta activa: steve desaturado (mismo lenguaje que el
                   bubble offline del toolbar); cuenta sin skin queda a color. */
                ColorAdjust gray = new ColorAdjust();
                gray.setSaturation(-1);
                selfHead.setEffect(gray);
            }
        }
    }

    private void selectInstance(String name) {
        ctx.exec(() -> {
            try {
                JsonObject configClient = ctx.readConfigClient();
                configClient.addProperty("instance_selct", name);
                ctx.updateConfigClient(configClient);
                currentSelected = name;
                renderInstanceView();

                List<InstanceEntry> instances = instancesCached();
                InstanceEntry options = find(instances, name);
                if (options != null) {
                    shell.setStatusTarget(options.name());
                    shell.setStatus(AppShell.statusJson(options), null);
                    Integer sel = intOrNull(ctx.readConfigClient(), "account_selected");
                    JsonObject latest = sel != null ? ctx.db.readData("accounts", sel).orElse(null) : null;
                    ctx.presence.setPlayerName(str(latest, "name"));
                    ctx.presence.setInstanceName(options.name());
                }
                refreshPresenceBoard(name);
                ctx.runLater(() -> updateStatusVisibility(options));
            } catch (Exception e) {
                ctx.launcherLog.error("selectInstance: " + e.getMessage());
            }
        });
    }

    /** Nombres de las instancias del servidor (colision bloqueada al crear local). */
    private List<String> serverInstanceNames() {
        List<String> out = new ArrayList<>();
        for (InstanceEntry instance : instancesCached()) {
            if (!instance.isLocal() && instance.name() != null) {
                out.add(instance.name());
            }
        }
        return out;
    }

    private void openInstanceForm() {
        instanceForm.open();
    }

    /** Cancelar el form: si quedo un pack preparado Esperando datos, se libera. */
    private void cancelInstanceForm() {
        if (pendingImport != null) {
            ModpackImport.discard(pendingImport);
            pendingImport = null;
            importActive = false;
            importRow("Version y loader", "Cancelado");
            refreshDlPopUi();
        }
        renderInstanceView();
    }

    // ---------------------------------------------------------------- import

    /**
     * Importar unificado (rework v5, redesign 2026-12-25): dialog oscuro con
     * dos cards de opción (chip verde + nombre + hint) en vez de los botones
     * verdes planos del primer intento — mismo lenguaje que las tiles de
     * instancia (inset oscuro, hover -surface-hover + lift de Motion). Ambas
     * fuentes caen en el mismo pipeline (`importFrom` → ModpackImport.prepare);
     * el DnD sigue aceptando ambos sin popup.
     */
    private void openImportPicker() {
        if (importDialog == null) {
            importDialog = new DialogWindow(ctx);
            Label title = new Label("IMPORTAR");
            title.getStyleClass().add("import-title");
            Label subtitle = new Label("Elegí de dónde importar la instancia");
            subtitle.getStyleClass().add("import-sub");

            HBox fileCard = importOption("archive", "Archivo de modpack", ".mrpack o .zip", () -> {
                closePicker();
                importFromFile();
            });
            HBox folderCard = importOption("folder", "Carpeta de instancia",
                "Copia una instalación existente", () -> {
                    closePicker();
                    importFromFolder();
                });
            VBox options = new VBox(10, fileCard, folderCard);
            options.getStyleClass().add("import-options");
            importCards = List.of(fileCard, folderCard);

            /* botón secundario del tema (mismo que el Cancelar del form de
               instancia); el text-link muted del popup original leía como una
               label suelta dentro de las cards (feedback 2026-12-25). */
            Button cancelBtn = new Button("Cancelar");
            cancelBtn.getStyleClass().add("toolbar-button");
            cancelBtn.setOnAction(e -> closePicker());
            HBox cancelRow = new HBox(cancelBtn);
            cancelRow.setAlignment(Pos.CENTER);

            pickerTab = new VBox(14, title, subtitle, options, cancelRow);
            pickerTab.getStyleClass().add("dialog-window");
            Motion.attachAll(pickerTab);
        }
        importDialog.open(pickerTab, "Importar", 360, true);
    }

    /** Card de opción del picker: chip verde con glyph + nombre + hint. */
    private HBox importOption(String icon, String name, String hint, Runnable action) {
        StackPane chip = new StackPane(iconView(icon, 18));
        chip.getStyleClass().add("import-chip");
        Label nameLabel = new Label(name);
        nameLabel.getStyleClass().add("import-option-name");
        Label hintLabel = new Label(hint);
        hintLabel.getStyleClass().add("import-option-hint");
        VBox text = new VBox(3, nameLabel, hintLabel);
        HBox card = new HBox(14, chip, text);
        card.getStyleClass().add("import-option");
        card.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY) {
                action.run();
            }
        });
        return card;
    }

    private void closePicker() {
        if (importDialog != null) {
            importDialog.close();
        }
    }

    private void importFromFile() {
        javafx.stage.FileChooser chooser = new javafx.stage.FileChooser();
        chooser.setTitle("Importar modpack");
        chooser.getExtensionFilters().add(
            new javafx.stage.FileChooser.ExtensionFilter("Modpacks", "*.mrpack", "*.zip"));
        java.io.File file = chooser.showOpenDialog(window());
        if (file != null) {
            importFrom(file.toPath());
        }
    }

    private void importFromFolder() {
        javafx.stage.DirectoryChooser chooser = new javafx.stage.DirectoryChooser();
        chooser.setTitle("Carpeta de instancia");
        java.io.File dir = chooser.showDialog(window());
        if (dir != null) {
            importFrom(dir.toPath());
        }
    }

    private javafx.stage.Window window() {
        return instanceSelectControl.getScene() == null ? null : instanceSelectControl.getScene().getWindow();
    }

    /** Prepare + deteccion; si faltan metadatos se completa desde el form (4.3). */
    private void importFrom(java.nio.file.Path source) {
        ctx.exec(() -> {
            importStartedMs = System.currentTimeMillis();
            importLog.clear();
            importActive = true;
            importPercent = 0;
            String origin = "Origen: " + originLabel(source);
            importRow(origin, "En curso");
            refreshDlPopUi();
            try {
                ModpackImport.Prepared prepared = ModpackImport.prepare(source);
                ModpackImport.PackInfo info = prepared.info();
                importRow(origin, "Listo");
                if (info.minecraftVersion() == null) {
                    pendingImport = prepared;
                    /* flyout idle mientras el form completa los datos: no hay
                       descarga activa, solo la fila de datos pendientes. */
                    importActive = false;
                    importRow("Version y loader", "Pendiente");
                    refreshDlPopUi();
                    ctx.runLater(() -> instanceForm.openImport(info));
                    return;
                }
                refreshDlPopUi();
                installPrepared(prepared, info);
            } catch (Exception e) {
                importActive = false;
                markImportError();
                refreshDlPopUi();
                ctx.runLater(() -> shell.popupOpen("Error", errMsg(e), "red", true, true, false));
            }
        });
    }

    /** Instala el pack preparado con popup de progreso (cancel diferido: el Downloader no tiene hook). */
    private void installPrepared(ModpackImport.Prepared prepared, ModpackImport.PackInfo info) {
        List<String> notes = new ArrayList<>(info.warnings());
        importActive = true;
        importName = info.name();
        importPercent = 0;
        importStep = "Copiando"; /* la copia corre antes que cualquier descarga */
        String downloadLabel = info.files().isEmpty() ? null
            : "Descargar " + info.files().size() + " archivos";
        importRow("Copiar a instancia", "En curso");
        /* Sin popup de progreso: el flyout de descargas (fase + barra + log de
           importacion) y el label del toolbar ya representan el proceso; el
           popup re-mostraba OK en cada tick de porcentaje (feedback 2026-12-26). */
        refreshDlPopUi();
        ctx.exec(() -> {
            try {
                LocalInstance created = ModpackImport.installPrepared(ctx.instanceStore(), prepared, info,
                    serverInstanceNames(), new ModpackImport.Progress() {
                        @Override
                        public void error(String message) {
                            notes.add(message);
                        }

                        @Override
                        public void progress(long downloaded, long total, String element) {
                            long percent = total > 0 ? Math.min(100, downloaded * 100 / total) : 0;
                            importPercent = percent;
                            long now = System.currentTimeMillis();
                            if ("copy".equals(element)) {
                                /* copia de la carpeta/pack: % real por archivo
                                   (el flyout antes quedaba en 0 hasta el final). */
                                importStep = "Copiando";
                                if (now - lastImportUiMs >= 250 || percent >= 100) {
                                    lastImportUiMs = now;
                                    importRow("Copiar a instancia",
                                        percent >= 100 ? "Listo" : "Copiando " + percent + "%");
                                    refreshDlPopUi();
                                }
                                return;
                            }
                            importStep = "Descargando";
                            /* el flyout se repinta con throttle (el callback va
                               por cada chunk del downloader). */
                            if (downloadLabel != null && (now - lastImportUiMs >= 250 || percent >= 100)) {
                                lastImportUiMs = now;
                                if (percent >= 100) {
                                    importRow(downloadLabel, "Listo");
                                    importRow("Verificar hashes", "En curso");
                                } else {
                                    importRow(downloadLabel, "Descargando " + percent + "%");
                                }
                                refreshDlPopUi();
                            }
                        }
                    }, 5, 5 * 60 * 1000L);
                importActive = false;
                importRow("Copiar a instancia", "Listo");
                if (downloadLabel != null) {
                    importRow(downloadLabel, "Listo");
                    importRow("Verificar hashes", "Verificado");
                }
                importRow("Duración total", duration(importStartedMs));
                refreshDlPopUi();
                ctx.runLater(() -> {
                    ctx.launcherLog.info("Instancia importada: " + created.name());
                    if (!notes.isEmpty()) {
                        shell.popupOpen("Import", String.join("\n", notes), "var(--color)", true, true, false);
                    }
                    selectInstance(created.name());
                    renderInstanceView();
                });
            } catch (Exception e) {
                importActive = false;
                markImportError();
                refreshDlPopUi();
                ctx.runLater(() -> shell.popupOpen("Error", errMsg(e), "red", true, true, false));
            }
        });
    }

    private static String errMsg(Exception e) {
        String msg = e.getMessage();
        return msg != null && !msg.isBlank() ? msg : "Error desconocido";
    }

    private static InstanceEntry find(List<InstanceEntry> instances, String name) {
        for (InstanceEntry instance : instances) {
            if (instance.name() != null && instance.name().equals(name)) {
                return instance;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- startGame

    private void startGame() {
        startGame(null);
    }

    /** Launch de la instancia seleccionada; `force` lanza una instancia puntual
     * (doble-click / chip de play / menú) y sincroniza instance_selct. */
    private void startGame(String force) {
        // Sin cuenta activa (2026-12-23): en vez del popup/ventana de login, se
        // abre la ventana de settings en la seccion Cuentas (Microsoft / offline);
        // el launcher arranca igual sin cuentas, solo no deja abrir instancias.
        if (!shell.hasAccount()) {
            shell.focusAccountSettingsTab();
            return;
        }
        ctx.exec(() -> {
            try {
                JsonObject configClient = ctx.readConfigClient();
                JsonObject launcherConfig = obj(configClient, "launcher_config");
                String closeLauncher = str(launcherConfig, "closeLauncher");
                keepLauncherVisible = !"close-launcher".equals(closeLauncher);
                // T4.16: consoleMode solo decide si la consola se ABRE sola;
                // los logs siempre acumulan en el buffer de ConsoleUi.
                boolean consoleOn = "window".equals(str(launcherConfig, "consoleMode"));

                List<InstanceEntry> instances = instancesCached();
                Integer accountSelected = intOrNull(configClient, "account_selected");
                JsonObject authenticatorData = accountSelected != null
                    ? ctx.db.readData("accounts", accountSelected).orElse(null)
                    : null;
                InstanceEntry options = find(instances, force != null ? force : str(configClient, "instance_selct"));
                if (options != null) {
                    runningInstance = options.name(); /* solo su tile muestra stop */
                }
                if (force != null) {
                    configClient.addProperty("instance_selct", force);
                    ctx.updateConfigClient(configClient);
                    currentSelected = force;
                    renderInstanceView();
                }

                if (options == null) {
                    shell.popupOpen("Error", "Instancia no encontrada.", "red", true, true, false);
                    return;
                }

                Map<String, String> meta = new LinkedHashMap<>();
                meta.put("instance", options.name());
                String version = options.loadder() != null && options.loadder().minecraftVersion() != null
                    ? options.loadder().minecraftVersion() : "Desconocida";
                meta.put("version", version);
                String accountName = str(authenticatorData, "name");
                meta.put("account", accountName != null && !accountName.isEmpty() ? accountName : "Sin sesión");

                resetDownloadProgress();

                // T4.16: la meta (instancia/version/cuenta) y el estado van
                // SIEMPRE al buffer — los chips y el indicador quedan ahí
                // aunque la ventana se abra después desde Ajustes.
                ctx.consoleUi.state(null, null, meta);
                if (consoleOn) {
                    ctx.consoleWindow.open(false, null);
                }
                consoleLog("Preparando instancia " + meta.get("instance") + " (" + meta.get("version") + ")",
                    "status", "launcher");
                consoleState("preparing", "Preparando archivos...");

                long requestedTimeout = longOrNull(launcherConfig, "download_timeout_ms");
                long downloadTimeoutMs = requestedTimeout >= 60000 ? requestedTimeout : 5 * 60 * 1000L;

                LaunchOptions opt = buildLaunchOptions(configClient, launcherConfig, options,
                    authenticatorData, downloadTimeoutMs, closeLauncher);

                showStartingUi();

                baseGamePath = opt.path;
                if (options.isLocal()) {
                    ctx.instanceStore().touchLaunch(options.name());
                }
                // el getter del launch usa el timeout del launch (5 min por default);
                // los fetch de manifests/JavaResolver no deben morir en los 15 s de Http
                Launch launch = new Launch(url -> dev.voxelite.launcher.core.net.Http.get(url,
                    java.time.Duration.ofMillis(opt.timeout)), newLaunchListener(closeLauncher));
                currentLaunch = launch;
                launch.launch(opt);
            } catch (Exception e) {
                ctx.launcherLog.error("startGame: " + e.getMessage());
                shell.popupOpen("Error", e.getMessage(), "red", true, true, false);
            }
        });
    }

    /** Reset del estado de progreso del launch (verbatim del startGame original; Batch 3 #38). */
    private void resetDownloadProgress() {
        downloadLogKeys.clear();
        speedSamples.clear();
        lastDownloadEntry = null;
        lastPercent = 0;
        lastSpeedBps = 0;
        currentPhase = "preparing";
    }

    /** Construcción del LaunchOptions (verbatim del startGame original; Batch 3 #38). */
    private LaunchOptions buildLaunchOptions(JsonObject configClient, JsonObject launcherConfig,
        InstanceEntry options, JsonObject authenticatorData, long downloadTimeoutMs, String closeLauncher) {
        LaunchOptions opt = new LaunchOptions();
        opt.url = options.url();
        opt.authenticator = authenticatorData != null ? LauncherContext.toUser(authenticatorData) : null;
        opt.timeout = downloadTimeoutMs;
        opt.path = ctx.gamePath();
        opt.instance = options.name();
        opt.version = options.loadder() != null ? options.loadder().minecraftVersion() : null;
        opt.detached = !"close-all".equals(closeLauncher);
        opt.downloadFileMultiple = intOrNull(launcherConfig, "download_multi") != null
            ? intOrNull(launcherConfig, "download_multi") : 5;
        opt.intelEnabledMac = launcherConfig != null && launcherConfig.has("intelEnabledMac")
            && launcherConfig.get("intelEnabledMac").getAsBoolean();
        String loaderType = options.loadder() != null ? options.loadder().loadderType() : null;
        opt.loader = new LaunchOptions.LoaderConfig("./loader", loaderType,
            options.loadder() != null ? options.loadder().loadderVersion() : null,
            loaderType != null && !"none".equals(loaderType));
        opt.verify = options.verify() != null && options.verify();
        opt.ignored = options.ignored() != null ? new ArrayList<>(options.ignored()) : new ArrayList<>();
        JsonObject javaConfig = obj(configClient, "java_config");
        String javaPath = str(javaConfig, "java_path");
        opt.java = new LaunchOptions.JavaOptions(javaPath, null, "jre");
        /* java_args custom del usuario (settings Java): separados por espacios,
           se appendean a options.jvmArgs que el engine ya consume. */
        String javaArgs = str(javaConfig, "java_args");
        if (javaArgs != null) {
            for (String a : javaArgs.trim().split("\\s+")) {
                if (!a.isEmpty()) {
                    opt.jvmArgs.add(a);
                }
            }
        }
        /* java_env custom del usuario: pares KEY=VALUE separados por espacios. */
        String javaEnv = str(javaConfig, "java_env");
        if (javaEnv != null) {
            for (String pair : javaEnv.trim().split("\\s+")) {
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    opt.env.put(pair.substring(0, eq), pair.substring(eq + 1));
                }
            }
        }
        JsonObject screenSize = obj(obj(configClient, "game_config"), "screen_size");
        opt.screen = new LaunchOptions.ScreenOptions(
            intOrNull(screenSize, "width"), intOrNull(screenSize, "height"), false);
        JsonObject javaMemory = obj(javaConfig, "java_memory");
        double minMem = doubleOrNull(javaMemory, "min", 1);
        double maxMem = doubleOrNull(javaMemory, "max", 2);
        opt.memory = new LaunchOptions.MemoryOptions((int) (minMem * 1024) + "M", (int) (maxMem * 1024) + "M");

        // PLAN-INSTANCES 2.3: overrides por instancia local (java y memoria) +
        // assets locales escaneados de disco. verify queda false (la proyeccion
        // ya lo trae) para que checkFiles no borre los mods de la instancia.
        LocalInstance local = options.local();
        if (local != null) {
            if (local.java() != null && local.java().path() != null && !local.java().path().isBlank()) {
                opt.java = new LaunchOptions.JavaOptions(local.java().path(), local.java().version(), "jre");
            }
            /* args propios: reemplazan los globales (opt.jvmArgs solo lleva lo
               del usuario; el engine agrega los core despues). */
            if (local.java() != null && local.java().args() != null && !local.java().args().isBlank()) {
                opt.jvmArgs.clear();
                for (String a : local.java().args().trim().split("\\s+")) {
                    if (!a.isEmpty()) {
                        opt.jvmArgs.add(a);
                    }
                }
            }
            /* env propios: mismos KEY=VALUE que los globales; pisan las claves
               globales y agregan las nuevas. */
            if (local.java() != null && local.java().env() != null && !local.java().env().isBlank()) {
                for (String pair : local.java().env().trim().split("\\s+")) {
                    int eq = pair.indexOf('=');
                    if (eq > 0) {
                        opt.env.put(pair.substring(0, eq), pair.substring(eq + 1));
                    }
                }
            }
            if (local.memory() != null && local.memory().max() != null && local.memory().max() > 0) {
                double min = local.memory().min() != null ? local.memory().min() : local.memory().max();
                opt.memory = new LaunchOptions.MemoryOptions((int) (min * 1024) + "M",
                    (int) (local.memory().max() * 1024) + "M");
            }
            opt.verify = false;
            opt.localAssets = ctx.instanceStore().localAssets(options.name());
        }
        return opt;
    }

    /** UI de "starting" (verbatim del startGame original; Batch 3 #38). */
    private void showStartingUi() {
        launchActive = true;
        gameRunning = false;
        synchronized (dlLog) {
            dlLog.clear(); /* el log del flyout es del launch actual */
        }
        ctx.runLater(() -> {
            /* el CTA ya no se oculta en el launch: en verify/download muestra
               "Iniciando..." y en "running" se vuelve STOP (rosa + cuadrado). */
            setStartingLook();
            renderInstanceView(); /* tiles: chip intermedio en la lanzada */
            infoStartingBox.setVisible(true);
            infoStartingBox.setManaged(true);
            progressBar.setVisible(true);
            progressBar.getStyleClass().add("progress-bar-active");
        });
        shell.taskbarLoad();

        ensurePreparingTicker();
        updateLabel();
        refreshDlPopUi();
    }

    /** rework v4: flyout de descargas (estado + porcentaje, estilo Modrinth). */
    private void toggleDlPop() {
        ctx.runLater(() -> {
            boolean show = !dlPop.isVisible();
            dlPop.setVisible(show);
            dlPop.setManaged(show);
            dlPop.setMouseTransparent(!show); /* visible: intercepta clicks fuera */
            if (show) {
                refreshDlPopUi();
            }
        });
    }

    private void hideDlPop() {
        ctx.runLater(() -> {
            dlPop.setVisible(false);
            dlPop.setManaged(false);
            dlPop.setMouseTransparent(true);
        });
    }

    /** Refresca el flyout + label del toolbar según el estado del launch. */
    private void refreshDlPopUi() {
        ctx.runLater(() -> {
            dlPhase.getStyleClass().removeAll("done", "idle");
            if (launchActive) {
                String pctText;
                if (gameRunning) {
                    /* el proceso del juego ya emite stdout → "Jugando", no el % */
                    pctText = "Jugando";
                    dlPhase.getStyleClass().add("done");
                } else {
                    String phase = "download".equals(currentPhase) ? "Descargando"
                        : ("verify".equals(currentPhase) ? "Verificando" : "Preparando");
                    int percent = (int) Math.round(Math.max(0, Math.min(100, lastPercent)));
                    pctText = phase + " " + percent + "%";
                }
                dlPhase.setText(pctText);
                dlProgressBar.setVisible(true);
                dlProgressBar.setManaged(true);
                dlProgressBar.setProgress(gameRunning ? 1.0
                        : Math.max(0, Math.min(100, lastPercent)) / 100.0);
                String speedText = gameRunning ? null : formatSpeed(getEffectiveSpeed());
                dlSpeed.setText(speedText == null ? "" : speedText);
                dlSpeed.setVisible(speedText != null);
                dlSpeed.setManaged(speedText != null);
                dlMeta.getChildren().clear();
                if (currentSelected != null) {
                    Label chip = new Label(currentSelected);
                    chip.getStyleClass().add("dl-chip");
                    dlMeta.getChildren().add(chip);
                }
                dlBtn.setText(pctText);
            } else if (importActive) {
                /* import en curso (2026-12-25): fase/barra del flyout comparten
                   el espacio del launch — lectura "Copiando/Descargando X%". */
                int percent = (int) Math.round(Math.max(0, Math.min(100, importPercent)));
                String pctText = importStep + " " + percent + "%";
                dlPhase.setText(pctText);
                dlProgressBar.setVisible(true);
                dlProgressBar.setManaged(true);
                dlProgressBar.setProgress(percent / 100.0);
                dlSpeed.setVisible(false);
                dlSpeed.setManaged(false);
                dlMeta.getChildren().clear();
                if (importName != null) {
                    Label chip = new Label(importName);
                    chip.getStyleClass().add("dl-chip");
                    dlMeta.getChildren().add(chip);
                }
                dlBtn.setText(pctText);
            } else {
                dlPhase.setText("Sin descargas activas");
                dlPhase.getStyleClass().add("idle");
                dlProgressBar.setVisible(false);
                dlProgressBar.setManaged(false);
                dlSpeed.setVisible(false);
                dlSpeed.setManaged(false);
                dlMeta.getChildren().clear();
                dlBtn.setText("");
            }
            // log de archivos del launch (start → Descargando, end → Listo) +
            // categoria importacion (header propio; sobrevive al launch).
            List<DlRow> rows;
            synchronized (dlLog) {
                rows = List.copyOf(dlLog);
            }
            List<DlRow> importRows;
            synchronized (importLog) {
                importRows = List.copyOf(importLog);
            }
            if (rows.isEmpty()) {
                dlCount.setVisible(false);
                dlCount.setManaged(false);
            } else {
                dlCount.setText(rows.size() + (rows.size() == 1 ? " archivo" : " archivos"));
                dlCount.setVisible(true);
                dlCount.setManaged(true);
            }
            dlRows.getChildren().clear();
            if (!importRows.isEmpty()) {
                Label group = new Label("Importación");
                group.getStyleClass().add("dl-group");
                dlRows.getChildren().add(group);
                for (DlRow r : importRows) {
                    dlRows.getChildren().add(dlRowNode(r));
                }
            }
            for (DlRow r : rows) {
                dlRows.getChildren().add(dlRowNode(r));
            }
            boolean hasRows = !rows.isEmpty() || !importRows.isEmpty();
            dlDivider.setVisible(hasRows);
            dlDivider.setManaged(hasRows);
            dlScroll.setVisible(hasRows);
            dlScroll.setManaged(hasRows);
        });
    }

    /** Fila del log del flyout: dot por estado + label + estado. */
    private HBox dlRowNode(DlRow r) {
        String state = r.state();
        boolean done = "Listo".equals(state) || "Verificado".equals(state) || state.endsWith(" s");
        boolean error = "Error".equals(state) || "Cancelado".equals(state);
        Circle dot = new Circle(3);
        dot.getStyleClass().add(done ? "dl-dot done" : (error ? "dl-dot error" : "dl-dot active"));
        Label file = new Label(shortLogLabel(r.label()));
        file.getStyleClass().add("dl-log-label");
        file.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(file, Priority.ALWAYS);
        Label stateLabel = new Label(state);
        stateLabel.getStyleClass().add(done
                ? ("Listo".equals(state) ? "dl-log-state done" : "dl-log-state ok")
                : (error ? "dl-log-state error" : "dl-log-state active"));
        HBox row = new HBox(8, dot, file, stateLabel);
        row.getStyleClass().add("dl-row");
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    /** Label legible del log del flyout: nombre de archivo (la ruta relativa
     *  completa hacía filas de 3 líneas ilegibles); elipsis si es largo. */
    private String shortLogLabel(String label) {
        if (label == null) {
            return "";
        }
        int slash = Math.max(label.lastIndexOf('/'), label.lastIndexOf('\\'));
        String name = slash >= 0 ? label.substring(slash + 1) : label;
        if (name.length() > 24) {
            name = name.substring(0, 14) + "..." + name.substring(name.length() - 8);
        }
        // carpeta inmediata delante: nombres repetidos (LICENSE x3) se
        // distinguían solo así; si queda largo, vuelve al nombre solo.
        int pSlash = slash > 0 ? Math.max(label.lastIndexOf('/', slash - 1),
                label.lastIndexOf('\\', slash - 1)) : -1;
        String parent = pSlash >= 0 ? label.substring(pSlash + 1, slash) : "";
        if (!parent.isEmpty()) {
            if (parent.length() > 16) {
                parent = parent.substring(0, 14) + "...";
            }
            String display = parent + "/" + name;
            if (display.length() <= 40) {
                return display;
            }
        }
        return name;
    }

    /**
     * Seam del harness E2E (no se usa en producción): pinta el flyout de
     * descargas en estado activo simulado — fase/percent/velocidad/instancia +
     * filas del log — para capturas de paridad sin lanzar el juego.
     */
    public void dlSimulate(String phase, double percent, boolean playing,
            double speedBps, String instance, String[][] rows) {
        launchActive = true;
        gameRunning = playing;
        currentPhase = phase; /* "download" | "verify" | "preparing" */
        lastPercent = percent;
        currentSelected = instance;
        if (!playing && speedBps > 0) {
            speedSamples.add(speedBps); /* getEffectiveSpeed = media de samples */
        }
        synchronized (dlLog) {
            dlLog.clear();
            for (String[] r : rows) {
                dlLog.add(new DlRow(r[0], r[1]));
            }
        }
        refreshDlPopUi();
    }

    /**
     * Seam del harness E2E (no se usa en producción): pinta la categoria
     * importacion del log del flyout (pasos + duracion) en fase activa o
     * final — capturas del log de importacion sin importar packs de verdad.
     */
    public void dlSimulateImport(boolean active, double percent, String step, String name, String[][] rows) {
        importActive = active;
        importPercent = percent;
        importStep = step;
        importName = name;
        launchActive = false;
        gameRunning = false;
        synchronized (importLog) {
            importLog.clear();
            for (String[] r : rows) {
                importLog.add(new DlRow(r[0], r[1]));
            }
        }
        refreshDlPopUi();
    }

    /** Cierra el juego en ejecución (CTA stop / chip stop / doble-click).
     *  Public para el seam del harness E2E: cierra el juego automatizado. */
    public void stopGame() {
        Launch l = currentLaunch;
        if (l != null) {
            l.closeGame();
        }
    }

    /** CTA estado "Iniciando..." (verde apagado, sin icono) durante verify/download. */
    private void setStartingLook() {
        playButton.getStyleClass().remove("play-cta");
        playButton.getStyleClass().remove("play-cta-stop");
        if (!playButton.getStyleClass().contains("play-cta-starting")) {
            playButton.getStyleClass().add("play-cta-starting");
        }
        playButton.setText("INICIANDO...");
        playButton.setGraphic(null);
    }

    /** CTA con el juego corriendo: rosa + cuadrado de stop (cierra la instancia). */
    private void setStopLook() {
        playButton.getStyleClass().remove("play-cta");
        playButton.getStyleClass().remove("play-cta-starting");
        if (!playButton.getStyleClass().contains("play-cta-stop")) {
            playButton.getStyleClass().add("play-cta-stop");
        }
        playButton.setText("DETENER");
        playButton.setGraphic(iconView("stop", 16));
    }

    /** CTA vuelve a JUGAR verde cuando el juego cerró o hubo error. */
    private void setPlayLook() {
        playButton.getStyleClass().remove("play-cta-stop");
        playButton.getStyleClass().remove("play-cta-starting");
        if (!playButton.getStyleClass().contains("play-cta")) {
            playButton.getStyleClass().add("play-cta");
        }
        playButton.setText("JUGAR");
        playButton.setGraphic(iconView("play", 16));
    }

    /**
     * Listener del Launch engine (verbatim del startGame original; Batch 3 #38).
     * `closeLauncher` via parámetro: lo leen close()/error().
     */
    private LaunchListener newLaunchListener(String closeLauncher) {
        return new LaunchListener() {

            @Override
            public void download(String status, DownloadFile file) {
                String key = normalizeDownloadKey(file);
                String label = formatDownloadLabel(file);
                if (label != null) {
                    trackDownloadRow(label, "start".equals(status) ? "Descargando" : "Listo");
                }
                if ("start".equals(status)) {
                    if (key != null) {
                        if (downloadLogKeys.contains(key)) {
                            return;
                        }
                        downloadLogKeys.add(key);
                    }
                    lastDownloadEntry = new DownloadEntry(file, label);
                    if (label == null) {
                        return;
                    }
                    consoleLog("[Descarga] " + label, "info", "launcher");
                }
            }

            @Override
            public void extract(String element) {
                shell.taskbarLoad();
                consoleState("preparing", "Extrayendo librerías...");
                consoleLog("[Extract] " + element, "info", "launcher");
            }

            @Override
            public void progress(long progress, long size, String element) {
                stopPreparingTicker();
                currentPhase = "download";
                double percent = size > 0 ? (progress / (double) size) * 100 : 0;
                long now = System.currentTimeMillis();
                double deltaBytes = progress - tickValue;
                double deltaTime = (now - tickTime) / 1000.0;
                double derivedSpeed = lastSpeedBps;
                if (deltaTime > 0.2 && deltaBytes >= 0) {
                    derivedSpeed = deltaBytes / deltaTime;
                }
                tickTime = now;
                tickValue = progress;
                lastPercent = percent;
                if (Double.isFinite(derivedSpeed) && derivedSpeed > 0) {
                    recordSpeedSample(derivedSpeed);
                    lastSpeedBps = derivedSpeed;
                }
                // T2.3: el estado interno se actualiza por evento (barato); la
                // UI (barra/texto/taskbar/consola) se rate-limieta a ~100 ms.
                uiProgress = progress;
                uiSize = size;
                throttleProgressUi();
            }

            @Override
            public void check(long progress, long size, String element) {
                stopPreparingTicker();
                currentPhase = "verify";
                double percent = size > 0 ? (progress / (double) size) * 100 : 0;
                lastPercent = percent;
                uiProgress = progress;
                uiSize = size;
                throttleProgressUi();
            }

            @Override
            public void verified(DownloadFile file) {
                String label = formatDownloadLabel(file);
                if (label != null) {
                    trackDownloadRow(label, "Verificado");
                }
                throttleProgressUi(); /* el fast pass no emite check → refresca */
            }

            @Override
            public void estimated(double seconds) {
                // devtrace-only en el original
            }

            @Override
            public void speed(double bytesPerSecond) {
                if (Double.isFinite(bytesPerSecond) && bytesPerSecond > 0) {
                    recordSpeedSample(bytesPerSecond);
                    lastSpeedBps = bytesPerSecond;
                    if ("download".equals(currentPhase)) {
                        String label = updateLabel();
                        consoleState("download", label);
                    }
                }
            }

            @Override
            public void patch(String patchData) {
                currentPhase = "preparing";
                ensurePreparingTicker();
                shell.taskbarLoad();
                ctx.runLater(() -> infoStartingText.setText("Parche en proceso..."));
                consoleState("preparing", "Aplicando parches...");
                consoleLog("[Patch] " + patchData, "info", "launcher");
            }

            @Override
            public void data(String line) {
                stopPreparingTicker();
                ctx.runLater(() -> {
                    progressBar.setVisible(false);
                    progressBar.getStyleClass().remove("progress-bar-active");
                });
                if (!keepLauncherVisible) {
                    shell.mainWindowHide();
                    ctx.presence.setSuspended(true);
                }
                shell.taskbarReset();
                ctx.runLater(() -> {
                    infoStartingText.setText(keepLauncherVisible ? "Jugando..." : "Iniciando...");
                    if (!gameRunning) {
                        gameRunning = true; /* flyout/toolbar: "Jugando" en vez del % */
                        setStopLook();
                        refreshDlPopUi();
                        renderInstanceView(); /* tiles: chips → stop rojo */
                        refreshPresenceBoard(); /* presence board: JUGANDO */
                    }
                });
                consoleState("running", "Minecraft en ejecución");
                consoleLog(line, "stdout", "game");
            }

            @Override
            public void close(int exitCode) {
                stopPreparingTicker();
                launchActive = false;
                gameRunning = false;
                refreshDlPopUi();
                refreshPresenceBoard(); /* presence board: EN ESPERA */
                if ("close-launcher".equals(closeLauncher)) {
                    shell.mainWindowShow();
                }
                ctx.presence.setSuspended(false);
                shell.taskbarReset();
                ctx.runLater(() -> {
                    infoStartingBox.setVisible(false);
                    infoStartingBox.setManaged(false);
                    playInstance.setVisible(true);
                    playInstance.setManaged(true);
                    progressBar.getStyleClass().remove("progress-bar-active");
                    infoStartingText.setText("Verificando");
                    setPlayLook();
                    renderInstanceView(); /* tiles: chips → play verde */
                });
                consoleLog("Proceso de juego finalizado con código " + exitCode, "status", "game");
                consoleState("closed", exitCode == 0
                    ? "Juego cerrado correctamente"
                    : "Juego cerrado con código " + exitCode);
            }

            @Override
            public void error(String message) {
                stopPreparingTicker();
                launchActive = false;
                gameRunning = false;
                refreshDlPopUi();
                refreshPresenceBoard(); /* presence board: EN ESPERA */
                FormattedError formatted = formatLauncherError(message, lastDownloadEntry);
                shell.popupOpen("Error", formatted.html, "red", false, true, false);
                if ("close-launcher".equals(closeLauncher)) {
                    shell.mainWindowShow();
                }
                ctx.presence.setSuspended(false);
                shell.taskbarReset();
                ctx.runLater(() -> {
                    infoStartingBox.setVisible(false);
                    infoStartingBox.setManaged(false);
                    playInstance.setVisible(true);
                    playInstance.setManaged(true);
                    progressBar.getStyleClass().remove("progress-bar-active");
                    infoStartingText.setText("Verificando");
                    setPlayLook();
                    renderInstanceView(); /* tiles: chips → play verde */
                });
                consoleLog(formatted.debug != null ? formatted.debug : message, "error", "launcher");
                consoleState("error", formatted.rawMessage != null && !formatted.rawMessage.isEmpty()
                    ? formatted.rawMessage : "Error durante el lanzamiento");
            }
        };
    }

    private String baseGamePath;

    // ------------------------------------------------------- listener helpers

    private void consoleLog(String message, String level, String source) {
        if (message == null || message.trim().isEmpty()) {
            return;
        }
        // T4.16: siempre al buffer — el historial queda completo aunque
        // consoleMode sea "hidden" (la ventana se abre desde Ajustes y
        // restaura todo el historial).
        ctx.consoleUi.log(message, level, source);
    }

    private void consoleState(String phase, String label) {
        ctx.consoleUi.state(phase, label, null);
    }

    private static String normalizeDownloadKey(DownloadFile file) {
        if (file == null) {
            return null;
        }
        if (file.path() != null) {
            return file.path();
        }
        if (file.name() != null) {
            return file.name();
        }
        if (file.url() != null) {
            return file.url();
        }
        return file.type() != null ? "type:" + file.type() : null;
    }

    private String formatDownloadLabel(DownloadFile file) {
        if (file == null) {
            return null;
        }
        String normalizedPath = file.path() != null ? file.path().replace('\\', '/').trim() : null;
        String name = file.name() != null ? file.name().trim() : null;
        if (normalizedPath != null && !normalizedPath.isEmpty()) {
            String base = baseGamePath != null ? baseGamePath.replace('\\', '/') : null;
            if (base != null && normalizedPath.startsWith(base)) {
                String relative = normalizedPath.substring(base.length()).replaceFirst("^/", "");
                if (!relative.isEmpty()) {
                    return relative;
                }
            }
            return normalizedPath;
        }
        if (name != null && !name.isEmpty()) {
            return name;
        }
        if (file.type() != null) {
            return file.type();
        }
        if (file.url() != null) {
            return file.url().trim();
        }
        return null;
    }

    private void recordSpeedSample(double value) {
        if (!Double.isFinite(value) || value <= 0) {
            return;
        }
        synchronized (speedSamples) {
            speedSamples.add(value);
            if (speedSamples.size() > 50) {
                speedSamples.remove(0);
            }
        }
    }

    private Double getEffectiveSpeed() {
        double smoothed = 0;
        synchronized (speedSamples) {
            if (!speedSamples.isEmpty()) {
                double total = 0;
                for (double sample : speedSamples) {
                    total += sample;
                }
                smoothed = total / speedSamples.size();
            }
        }
        if (Double.isFinite(smoothed) && smoothed > 0) {
            return smoothed;
        }
        if (Double.isFinite(lastSpeedBps) && lastSpeedBps > 0) {
            return lastSpeedBps;
        }
        return null;
    }

    private String updateLabel() {
        String label = buildDownloadLabel(currentPhase, lastPercent,
            "download".equals(currentPhase) ? getEffectiveSpeed() : null, System.currentTimeMillis());
        ctx.runLater(() -> infoStartingText.setText(label));
        return label;
    }

    /**
     * T2.3: rate-limit del update de UI del progreso (barra, texto, taskbar,
     * consola) a ~100 ms. Si pasó el intervalo, flush inmediato; si no, se
     * encola un flush final (CAS: uno solo en cola) para no perder el último
     * valor cuando los eventos llegan más rápido que el throttle.
     */
    private void throttleProgressUi() {
        long now = System.currentTimeMillis();
        if (now - lastProgressUiMs >= 100) {
            flushProgressUi();
        } else if (progressUiQueued.compareAndSet(false, true)) {
            ctx.schedule(() -> {
                progressUiQueued.set(false);
                flushProgressUi();
            }, 100);
        }
    }

    private void flushProgressUi() {
        lastProgressUiMs = System.currentTimeMillis();
        String label = updateLabel();
        refreshDlPopUi();
        // currentPhase usa "verify" interno; la consola espera el literal "verifying"
        String consolePhase = "verify".equals(currentPhase) ? "verifying" : currentPhase;
        consoleState(consolePhase, label);
        shell.taskbarProgress(uiProgress, uiSize);
        double percent = lastPercent;
        ctx.runLater(() -> progressBar.setProgress(percent / 100.0));
    }

    private static String buildDownloadLabel(String phase, double percent, Double speedBps, long timestamp) {
        if ("preparing".equals(phase)) {
            int dotCount = (int) Math.floor(timestamp / 500) % 3 + 1;
            return "Analizando archivos" + ".".repeat(dotCount);
        }
        String safePhase = "verify".equals(phase) ? "Verificando" : "Descargando";
        double bounded = Math.max(0, Math.min(100, percent));
        String suffix = "";
        if ("Descargando".equals(safePhase)) {
            String speedText = formatSpeed(speedBps);
            if (speedText != null) {
                suffix = " · " + speedText;
            }
        }
        return safePhase + " " + Math.round(bounded) + "%" + suffix;
    }

    private static String formatSpeed(Double bytesPerSecond) {
        if (bytesPerSecond == null || !Double.isFinite(bytesPerSecond) || bytesPerSecond <= 0) {
            return null;
        }
        String[] units = { "B/s", "KB/s", "MB/s", "GB/s" };
        double value = bytesPerSecond;
        int unitIndex = 0;
        while (value >= 1024 && unitIndex < units.length - 1) {
            value /= 1024;
            unitIndex += 1;
        }
        int precision = value >= 100 ? 0 : value >= 10 ? 1 : 2;
        return String.format("%." + precision + "f %s", value, units[unitIndex]);
    }

    private void ensurePreparingTicker() {
        if (tickerActive) {
            return;
        }
        tickerActive = true;
        ctx.schedule(this::tick, 500);
    }

    private void stopPreparingTicker() {
        tickerActive = false;
    }

    private void tick() {
        if (!tickerActive) {
            return;
        }
        if (!"preparing".equals(currentPhase)) {
            tickerActive = false;
            return;
        }
        String label = updateLabel();
        consoleState("preparing", label);
        ctx.schedule(this::tick, 500);
    }

    // ------------------------------------------------------- formatLauncherError

    private record FormattedError(String html, String rawMessage, String debug) {
    }

    private FormattedError formatLauncherError(String message, DownloadEntry lastEntry) {
        List<String> segments = new ArrayList<>();
        if (message != null && !message.isEmpty()) {
            segments.add(message);
        }
        String fileLabel = lastEntry != null ? lastEntry.label() : null;
        if (fileLabel != null && !fileLabel.isEmpty()) {
            segments.add("Archivo: " + fileLabel);
        }
        String url = lastEntry != null && lastEntry.file() != null ? lastEntry.file().url() : null;
        if (url != null && !url.isEmpty()) {
            segments.add("URL: " + url);
        }
        String html;
        if (segments.isEmpty()) {
            html = "Se produjo un error durante la descarga.";
        } else {
            html = String.join("<br/>", segments.stream().map(HomePanel::escapeHtml).toList());
        }
        String debug = null;
        try {
            JsonObject payload = new JsonObject();
            payload.addProperty("error", message);
            if (lastEntry != null && lastEntry.file() != null) {
                payload.add("download", gson().toJsonTree(lastEntry.file()));
            } else {
                payload.add("download", com.google.gson.JsonNull.INSTANCE);
            }
            java.io.StringWriter out = new java.io.StringWriter();
            JsonWriter writer = new JsonWriter(out);
            writer.setIndent("  ");
            gson().toJson(payload, writer);
            debug = out.toString();
        } catch (Exception ignore) {
        }
        return new FormattedError(html, message, debug);
    }

    private static Gson gson() {
        return new Gson();
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

}