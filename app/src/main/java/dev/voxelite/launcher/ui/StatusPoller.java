package dev.voxelite.launcher.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import javafx.scene.control.Label;
import javafx.scene.image.ImageView;
import javafx.scene.layout.Region;

import com.google.gson.JsonObject;

import dev.voxelite.launcher.core.status.ExternalStatus;
import dev.voxelite.launcher.core.status.ServerStatus;
import dev.voxelite.launcher.core.status.StatusServer;
import dev.voxelite.launcher.state.LauncherContext;

/**
 * Poll de status del server (Batch 3 #38 — extraído verbatim de AppShell,
 * misma semántica): `setStatus`/`setStatusTarget` con sesión por instancia y
 * cierre por token (M1), fetch externo + muestras SLP locales en paralelo
 * (C4), fusión de ping/players con mediana + last-good, ícono con dedupe.
 * Los 5 elementos UI los registra HomePanel vía
 * AppShell.registerHomeStatusElements (AppShell delega).
 */
final class StatusPoller {

    private final LauncherContext ctx;

    StatusPoller(LauncherContext ctx) {
        this.ctx = ctx;
    }

    // elementos compartidos registrados por los paneles
    private Label serverStatusName;
    private Label serverStatusText;
    private Region statusPlayerContainer;
    private Label playerCountLabel;
    private ImageView serverStatusIcon;

    // estado del poll de status (cierre por token, como statusPollToken)
    // M1: setStatus se llama desde FX y workers, e isCurrent se lee en los
    // workers del poll — sin volatile/atómico, un lost-update de ++token
    // dejaba dos sesiones "current" con el MISMO token (doble poll cada 3 s
    // + fights de UI) y el worker podía no ver el statusGuard nuevo
    // (status de la instancia vieja pisaba al nuevo).
    private volatile String statusGuard;
    private final java.util.concurrent.atomic.AtomicInteger statusToken = new java.util.concurrent.atomic.AtomicInteger();

    /** Snapshot de `setStatus` (`lastGoodSnapshot`). */
    private record Snapshot(int ping, int players, String icon) {
    }

    /** Sesión de poll de una instancia (`consecutiveFailures`, `lastGoodSnapshot`, `isFirstPoll`). */
    private final class StatusSession {
        int token;
        String ip;
        int port;
        String displayLabel;
        String normalized;
        int failures;
        Snapshot lastGood;
        /** Ping crudo (sin *0.35) del ciclo previo: choosePing compara contra
            este, no contra el snapshot escalado (el delta quedaba sin sentido
            y el ping flasheaba entre fuentes). */
        Integer lastRawPing;
        /** Ciclos consecutivos con una sola fuente; al 3+ se adopta igual
            (un ciclo single-source transitorio no flasha el display). */
        int singleSourceStreak;
        String resolvedExternalIcon;
        boolean isFirstPoll = true;
        String lastAppliedIcon;
        ServerStatus external;
        boolean uiUpdated;
        /** El esquema de color neutro ya se aplicó en esta sesión (feedback
            2026-12-25: el esquema offline de la instancia anterior quedaba
            pintado sobre el texto online al cambiar offline→online). Los
            applyOnline/applyOffline exigen este reset antes de imprimir lo
            fetcheado. */
        volatile boolean neutralApplied;
        // C4: muestras SLP del ciclo ACTUAL (el original las crea locales por
        // pollStatus, utils.js:340-341). Se limpian al inicio de cada pollCycle
        // y las leen refreshUI (mediana de ping, players locales, fallback de
        // ícono). Thread-safe: el fetch externo (worker) y el loop SLP corren
        // en paralelo, igual que el .then() del original sobre el event loop.
        final List<Integer> pingSamples = new java.util.concurrent.CopyOnWriteArrayList<>();
        final List<ServerStatus> successfulSamples = new java.util.concurrent.CopyOnWriteArrayList<>();
    }

    /** `setStatusTarget(instanceName)` (guard). */
    public void setStatusTarget(String instanceName) {
        if (instanceName != null && !instanceName.trim().isEmpty()) {
            statusGuard = instanceName.trim();
        } else {
            statusGuard = null;
        }
    }

    /** `setStatus(opt, displayNameOverride)` con poll de 3 s. */
    public void setStatus(JsonObject opt, String displayNameOverride) {
        String normalized = displayNameOverride == null ? null : displayNameOverride.trim();
        if (statusGuard != null && normalized != null && !statusGuard.equals(normalized)) {
            return;
        }

        int token = statusToken.incrementAndGet(); // M1: atómico
        String displayLabel = displayNameOverride != null ? displayNameOverride
            : (opt != null && opt.has("nameServer") ? opt.get("nameServer").getAsString() : "Server");
        String ip = opt != null && opt.has("ip") ? opt.get("ip").getAsString() : null;
        int port = opt != null && opt.has("port") && !opt.get("port").isJsonNull()
            ? opt.get("port").getAsInt() : 25565;

        ctx.runLater(() -> {
            if (serverStatusName != null && displayLabel != null && !displayLabel.isEmpty()) {
                serverStatusName.setText(displayLabel);
            }
        });

        StatusSession session = new StatusSession();
        session.token = token;
        session.ip = ip;
        session.port = port;
        session.displayLabel = displayLabel;
        session.normalized = normalized;

        if (ip == null || ip.isEmpty()) {
            ctx.runLater(() -> applyOffline(session));
            return;
        }

        /* Estado neutro inmediato (feedback 2026-12-25): entre el cambio de
           instancia y el primer poll, la card mostraba el online/offline +
           número de la instancia ANTERIOR (color y jugadores bugeados hasta
           que el fetch resolvía) → gris sin afirmar estado ni número. */
        ctx.runLater(() -> applyNeutral(session));
        ctx.exec(() -> pollCycle(session));
    }

    private boolean isCurrent(StatusSession s) {
        // M1: statusToken es AtomicInteger (incremento atómico) y statusGuard
        // volatile — ambos se leen desde los workers del poll.
        return s.token == statusToken.get()
            && (statusGuard == null || s.normalized == null || statusGuard.equals(s.normalized));
    }

    private void pollCycle(StatusSession s) {
        if (!isCurrent(s)) {
            return;
        }
        int attempts = s.isFirstPoll ? 1 : 2;
        // C4: las muestras son por ciclo (original: locales en pollStatus) —
        // limpiar los campos de sesión que lee refreshUI, no crear locales
        // (antes nunca se asignaban → mediana/players/ícono locales vacíos
        // siempre, y el SLP directo no sostenía el estado online).
        s.pingSamples.clear();
        s.successfulSamples.clear();

        ctx.exec(() -> {
            try {
                ServerStatus ext = ExternalStatus.fetch(s.ip, s.port);
                if (ext != null && ext.icon() != null) {
                    s.resolvedExternalIcon = ext.icon();
                }
                if (isCurrent(s)) {
                    s.external = ext;
                    refreshUI(s);
                }
            } catch (Exception e) {
                s.external = null;
            }
        });

        for (int attempt = 0; attempt < attempts; attempt++) {
            if (!isCurrent(s)) {
                break;
            }
            try {
                ServerStatus sample = new StatusServer(s.ip, s.port).getStatus();
                s.successfulSamples.add(sample);
                if (sample.ping() != null && sample.ping() >= 0) {
                    s.pingSamples.add(sample.ping());
                }
                if (isCurrent(s)) {
                    refreshUI(s);
                }
            } catch (Exception e) {
                // sample falló, igual que .catch(() => ({error}))
            }
            if (attempt < attempts - 1) {
                try {
                    Thread.sleep(s.isFirstPoll ? 50 : 120);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }

        s.isFirstPoll = false;

        if (!s.uiUpdated && isCurrent(s)) {
            s.failures += 1;
            if (s.lastGood != null && s.failures <= 2) {
                ctx.runLater(() -> applyOnline(s, s.lastGood));
            } else {
                ctx.runLater(() -> applyOffline(s));
            }
        }

        if (isCurrent(s)) {
            ctx.schedule(() -> pollCycle(s), 3000);
        }
    }

    private void refreshUI(StatusSession s) {
        Integer currentLocalPing = null;
        List<Integer> sorted = new ArrayList<>(s.pingSamples);
        if (!sorted.isEmpty()) {
            Collections.sort(sorted);
            currentLocalPing = sorted.get(sorted.size() / 2);
        }
        Integer currentLocalPlayers = s.successfulSamples.isEmpty()
            ? null : normalizePlayerCount(s.successfulSamples.get(s.successfulSamples.size() - 1));

        Integer externalPing = s.external != null ? s.external.ping() : null;
        Integer externalPlayers = s.external != null ? s.external.players() : null;

        int finalPing = choosePing(s, currentLocalPing, externalPing);
        int finalPlayers = choosePlayers(s, currentLocalPlayers, externalPlayers);

        String iconCandidate = s.external != null && s.external.icon() != null ? s.external.icon() : null;
        if (iconCandidate == null) {
            for (ServerStatus sample : s.successfulSamples) {
                if (sample.icon() != null) {
                    iconCandidate = sample.icon();
                    break;
                }
            }
        }
        if (iconCandidate == null) {
            iconCandidate = s.resolvedExternalIcon;
        }
        if (iconCandidate == null && s.lastGood != null) {
            iconCandidate = s.lastGood.icon();
        }
        if (iconCandidate != null) {
            s.resolvedExternalIcon = iconCandidate;
        }

        boolean hasEvidenceOfLife = (currentLocalPing != null && currentLocalPing >= 0)
            || (s.external != null && s.external.online())
            || (currentLocalPlayers != null && currentLocalPlayers > 0)
            || (s.external != null && s.external.players() != null && s.external.players() > 0);

        /* El ciclo externo-only del arranque (antes del primer sample local)
           no tiene fuente de ping: pintar "ONLINE - 0 ms" era un flash falso →
           se espera la primera fuente real (neutro hasta entonces). */
        boolean noPingData = (currentLocalPing == null || currentLocalPing < 0)
            && (externalPing == null || externalPing < 0);
        if (hasEvidenceOfLife && !(noPingData && s.lastRawPing == null)) {
            s.failures = 0;
            s.lastRawPing = finalPing; /* crudo del ciclo aplicado (choosePing lo compara) */
            Snapshot snapshot = new Snapshot((int) Math.max(0, Math.round(finalPing * 0.35)),
                finalPlayers, s.resolvedExternalIcon);
            s.lastGood = snapshot;
            s.uiUpdated = true;
            ctx.runLater(() -> applyOnline(s, snapshot));
            return;
        }
        s.uiUpdated = false;
    }


    private int choosePing(StatusSession s, Integer localPing, Integer externalPing) {
        /* previous crudo del ciclo previo (no el snapshot *0.35): el delta de
           fuentes comparaba escalado contra crudo y elegía mal → flash. */
        Integer previous = s.lastRawPing;
        List<String> sources = new ArrayList<>();
        List<Integer> values = new ArrayList<>();
        if (localPing != null && localPing >= 0) {
            sources.add("local");
            values.add(localPing);
        }
        if (externalPing != null && externalPing >= 0) {
            sources.add("external");
            values.add(externalPing);
        }
        if (sources.isEmpty()) {
            return previous != null ? previous : 0;
        }
        if (sources.size() == 1) {
            /* Un ciclo con una sola fuente (un API falló) no debe flashear el
               display contra el valor estable de dos fuentes; se sostiene el
               previo hasta 3 ciclos single-source, luego se adopta. */
            s.singleSourceStreak++;
            if (previous != null && s.singleSourceStreak <= 3) {
                return previous;
            }
            return Math.max(0, Math.round(values.get(0)));
        }
        s.singleSourceStreak = 0;
        if (previous != null) {
            int bestIdx = 0;
            double bestDelta = Integer.MAX_VALUE;
            for (int i = 0; i < sources.size(); i++) {
                double delta = Math.abs(values.get(i) - previous);
                if (delta < bestDelta) {
                    bestDelta = delta;
                    bestIdx = i;
                }
            }
            if (!"external".equals(sources.get(bestIdx))) {
                for (int i = 0; i < sources.size(); i++) {
                    if ("external".equals(sources.get(i)) && values.get(i) <= values.get(bestIdx) * 0.8) {
                        int bestExt = Integer.MAX_VALUE;
                        for (int j = 0; j < sources.size(); j++) {
                            if ("external".equals(sources.get(j))) {
                                bestExt = Math.min(bestExt, values.get(j));
                            }
                        }
                        return Math.max(0, Math.round(bestExt));
                    }
                }
            }
            return Math.max(0, Math.round(values.get(bestIdx)));
        }
        // sin prev: external primero, luego menor valor
        int ext = Integer.MAX_VALUE;
        int local = Integer.MAX_VALUE;
        for (int i = 0; i < sources.size(); i++) {
            if ("external".equals(sources.get(i))) {
                ext = Math.min(ext, values.get(i));
            } else {
                local = Math.min(local, values.get(i));
            }
        }
        int chosen = ext != Integer.MAX_VALUE ? ext : local;
        return Math.max(0, Math.round(chosen));
    }

    private int choosePlayers(StatusSession s, Integer localPlayers, Integer externalPlayers) {
        Integer previous = s.lastGood != null ? s.lastGood.players() : null;
        boolean validLocal = localPlayers != null && localPlayers >= 0;
        boolean validExternal = externalPlayers != null && externalPlayers >= 0;
        if (validLocal && validExternal) {
            if (previous == null) {
                return Math.max(0, Math.round(Math.max(localPlayers, externalPlayers)));
            }
            double localDelta = Math.abs(localPlayers - previous);
            double externalDelta = Math.abs(externalPlayers - previous);
            if (externalDelta <= localDelta * 1.5) {
                return Math.max(0, Math.round(externalPlayers));
            }
            return Math.max(0, Math.round(localPlayers));
        }
        if (validLocal) {
            return Math.max(0, Math.round(localPlayers));
        }
        if (validExternal) {
            return Math.max(0, Math.round(externalPlayers));
        }
        return previous != null ? Math.max(0, Math.round(previous)) : 0;
    }

    private int normalizePlayerCount(ServerStatus sample) {
        return sample.players() != null ? Math.max(0, Math.round(sample.players())) : 0;
    }

    /** Estado neutro: gris, sin afirmar online/offline ni número; lo pisan
        applyOnline/applyOffline cuando el primer poll resuelve. */
    private void applyNeutral(StatusSession s) {
        if (!isCurrent(s)) {
            return;
        }
        if (serverStatusText != null) {
            serverStatusText.getStyleClass().remove("offline");
            if (!serverStatusText.getStyleClass().contains("neutral")) {
                serverStatusText.getStyleClass().add("neutral");
            }
            serverStatusText.setText("—");
        }
        if (playerCountLabel != null) {
            playerCountLabel.setText("—");
        }
        if (statusPlayerContainer != null) {
            statusPlayerContainer.getStyleClass().remove("offline");
            if (!statusPlayerContainer.getStyleClass().contains("neutral")) {
                statusPlayerContainer.getStyleClass().add("neutral");
            }
        }
        s.neutralApplied = true;
        applyServerIcon(s, null);
    }

    private void applyOnline(StatusSession s, Snapshot snapshot) {
        if (!isCurrent(s)) {
            return;
        }
        /* Reset del esquema de color ANTES de imprimir lo fetcheado: si el
           neutro aún no se aplicó (carrera offline→online), se aplica inline
           (mismo hilo FX) para que el esquema de la instancia anterior nunca
           quede pintado sobre el texto online. */
        if (!s.neutralApplied) {
            applyNeutral(s);
        }
        if (serverStatusText != null) {
            // .server-status-text del original: text-transform uppercase
            serverStatusText.setText(("Online - " + snapshot.ping() + " ms").toUpperCase());
            serverStatusText.getStyleClass().remove("offline");
            serverStatusText.getStyleClass().remove("neutral");
        }
        if (playerCountLabel != null) {
            playerCountLabel.setText(String.valueOf(snapshot.players()));
        }
        if (statusPlayerContainer != null) {
            statusPlayerContainer.getStyleClass().remove("offline");
            statusPlayerContainer.getStyleClass().remove("neutral");
        }
        applyServerIcon(s, snapshot.icon() != null ? snapshot.icon() : s.resolvedExternalIcon);
    }

    private void applyOffline(StatusSession s) {
        if (!isCurrent(s)) {
            return;
        }
        /* Mismo reset previo que applyOnline (ver ahí). */
        if (!s.neutralApplied) {
            applyNeutral(s);
        }
        if (serverStatusText != null) {
            serverStatusText.getStyleClass().remove("neutral");
            serverStatusText.getStyleClass().add("offline");
            /* "Offline - 0 ms" (el original usaba "Server - 0 ms", inconsistente
               con "Online - X ms"; feedback 2026-12-25: se unifica el par). */
            serverStatusText.setText("Offline - 0 ms".toUpperCase());
        }
        if (playerCountLabel != null) {
            playerCountLabel.setText("0");
        }
        if (statusPlayerContainer != null) {
            statusPlayerContainer.getStyleClass().remove("neutral");
            statusPlayerContainer.getStyleClass().add("offline");
        }
        applyServerIcon(s, null);
    }

    private void applyServerIcon(StatusSession s, String src) {
        if (serverStatusIcon == null) {
            return;
        }
        String next = src != null ? src : "default";
        if (next.equals(s.lastAppliedIcon)) {
            return;
        }
        s.lastAppliedIcon = next;
        int token = s.token;
        ctx.runLater(() -> {
            /* la sesión vieja no pisca el icono de la actual (cambio rápido de
               instancia dejaba el icono anterior por momentos) */
            if (token != statusToken.get()) {
                return;
            }
            try {
                if (src == null) {
                    serverStatusIcon.setImage(ImageUtil.defaultIcon());
                } else {
                    serverStatusIcon.setImage(ImageUtil.fromDataUri(src));
                }
            } catch (Exception e) {
                /* data URI corrupto: mantener el icono actual en vez de dejar
                   el ImageView vacío */
                ctx.launcherLog.warn("icono server: decode falló (" + e.getMessage() + ")");
            }
        });
    }

    public void registerHomeStatusElements(Label name, Label text, Region container, Label players,
        ImageView icon) {
        ctx.runLater(() -> {
            serverStatusName = name;
            serverStatusText = text;
            statusPlayerContainer = container;
            playerCountLabel = players;
            serverStatusIcon = icon;
        });
    }
}
