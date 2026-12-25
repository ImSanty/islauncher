package dev.voxelite.launcher.core.presence;

/**
 * Entry de presencia remota recibida del backend (PLAN-PRESENCE F2).
 * `instance` y `head` pueden ser null (el servidor los normaliza a null).
 */
public record PresenceEntry(String uuid, String name, String instance, String state, String head) {
}