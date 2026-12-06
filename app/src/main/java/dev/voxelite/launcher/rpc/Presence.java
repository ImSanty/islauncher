package dev.voxelite.launcher.rpc;

import java.util.ArrayList;
import java.util.List;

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
    private long startTimestamp;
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
        enabled = value;
        if (!value) {
            ipc.clearActivity();
        } else {
            startTimestamp = System.currentTimeMillis();
            push();
        }
    }

    public void setPage(String page) {
        this.page = page;
        startTimestamp = System.currentTimeMillis();
        push();
    }

    public void setPlayerName(String name) {
        String norm = normalize(name);
        if (norm != null && !norm.equals(playerName)) {
            playerName = norm;
            push();
        }
    }

    public void setInstanceName(String name) {
        String norm = normalize(name);
        if (norm != null && !norm.equals(instanceName)) {
            instanceName = norm;
            push();
        }
    }

    public void setSuspended(boolean value) {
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
        if ("home".equals(p)) {
            return "Inicio · En espera";
        }
        if ("settings".equals(p)) {
            return "Ajustes del launcher";
        }
        if (p == null) {
            return null;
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
        if (startTimestamp > 0) {
            activity.addProperty("startTimestamp", startTimestamp / 1000);
        }
        ipc.setActivity(activity);
    }
}
