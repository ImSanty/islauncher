package dev.voxelite.launcher.rpc;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import com.google.gson.JsonObject;

/**
 * Presence semántica de `presence.js` (T4.11): contexto
 * `{playerName, instanceName, page, startTimestamp}` → `SET_ACTIVITY` con
 * `largeImageKey=voxelite_launcher`, `largeImageText=Voxelite Launcher`.
 * setPage resetea startTimestamp; setSuspended(true) clear; reconexión
 * re-envía la última presencia vía `onReady`.
 */
public final class Presence {

    private static final String PRODUCT_NAME = "Voxelite Launcher";

    private final DiscordIpc ipc;
    private String playerName;
    private String instanceName;
    private String page;
    // X8: inicializado al cargar la clase (presence.js:12) — push() lo
    // manda siempre, así que un arranque sin setPage/setEnabled tampoco
    // queda sin elapsed timer.
    private long startTimestamp = System.currentTimeMillis();
    private boolean enabled = true;
    private boolean suspended = false;

    public Presence() {
        ipc = new DiscordIpc(DiscordIpc.APPLICATION_ID);
        ipc.setOnReady(() -> {
            if (!enabled) {
                ipc.clearActivity();
            } else if (!suspended) {
                push();
            }
        });
        ipc.start();
    }

    public void setEnabled(boolean value) {
        // X8: change-check del original (presence.js:78-80) — re-habilitar
        // con RPC ya prendido no resetea el timer ni re-pushea.
        if (value == enabled) {
            return;
        }
        enabled = value;
        if (!value) {
            ipc.clearActivity();
        } else {
            startTimestamp = System.currentTimeMillis();
            push();
        }
    }

    public void setPage(String page) {
        // X8: normalize + change-check del original (presence.js:88-95) —
        // re-elegir la misma página no resetea el timer de Discord.
        String norm = normalize(page);
        if (Objects.equals(norm, this.page)) {
            return;
        }
        this.page = norm;
        startTimestamp = System.currentTimeMillis();
        push();
    }

    public void setPlayerName(String name) {
        // X8: null/blank CLEAN el campo y pushea (presence.js:64-70) —
        // antes el null se ignoraba y quedaba el nombre viejo.
        String norm = normalize(name);
        if (Objects.equals(norm, playerName)) {
            return;
        }
        playerName = norm;
        push();
    }

    public void setInstanceName(String name) {
        // X8: null/blank CLEAN el campo y pushea (presence.js:72-76) —
        // los callers ya pasan null cuando no hay instancia seleccionada.
        String norm = normalize(name);
        if (Objects.equals(norm, instanceName)) {
            return;
        }
        instanceName = norm;
        push();
    }

    public void setSuspended(boolean value) {
        // X8: change-check del original (presence.js:103-105) — un
        // setSuspended(false) repetido no resetea el timer ni re-pushea.
        if (value == suspended) {
            return;
        }
        suspended = value;
        if (value) {
            ipc.clearActivity();
        } else {
            startTimestamp = System.currentTimeMillis();
            push();
        }
    }

    public void stop() {
        ipc.stop();
    }

    private static String normalize(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private String describePage(String p) {
        if (p == null) {
            return null;
        }
        // X8: el original baja a minúsculas antes de comparar
        // (presence.js:24-28) pero el label muestra la página original.
        String normalized = p.toLowerCase(Locale.ROOT);
        if ("home".equals(normalized)) {
            return "Inicio · En espera";
        }
        if ("settings".equals(normalized)) {
            return "Ajustes del launcher";
        }
        return "Sección: " + p;
    }

    private void push() {
        if (suspended) {
            return;
        }
        if (!enabled) {
            ipc.clearActivity();
            return;
        }
        String pageLabel = describePage(page);
        String details = pageLabel != null ? pageLabel : PRODUCT_NAME + " listo";
        List<String> parts = new ArrayList<>();
        if (playerName != null) {
            parts.add("Jugador: " + playerName);
        }
        if (instanceName != null) {
            parts.add("Instancia: " + instanceName);
        }
        String state = parts.isEmpty() ? "Selecciona una instancia" : String.join(" · ", parts);
        JsonObject activity = new JsonObject();
        activity.addProperty("details", details);
        activity.addProperty("state", state);
        activity.addProperty("largeImageKey", "voxelite_launcher");
        activity.addProperty("largeImageText", PRODUCT_NAME);
        // X8: siempre presente (presence.js:58) — el campo se inicializa
        // al cargar la clase, ya no hay arranque sin elapsed timer.
        activity.addProperty("startTimestamp", startTimestamp / 1000);
        ipc.setActivity(activity);
    }
}
