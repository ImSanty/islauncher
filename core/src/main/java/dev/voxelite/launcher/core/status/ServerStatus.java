package dev.voxelite.launcher.core.status;

/**
 * Modelo único `{icon, ping, players, online}` (T1.6/T1.7) — el mismo que
 * consume la UI (status-server card). Integer null = dato no disponible.
 */
public record ServerStatus(
    boolean online,
    Integer ping,
    Integer players,
    Integer playersMax,
    /** data URI png (SLP favicon o iconos de los APIs externos). */
    String icon,
    String version) {

    public static ServerStatus offline() {
        return new ServerStatus(false, null, null, null, null, null);
    }
}
