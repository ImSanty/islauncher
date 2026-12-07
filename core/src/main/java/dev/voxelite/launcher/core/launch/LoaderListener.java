package dev.voxelite.launcher.core.launch;

/**
 * Eventos de los loaders (`Minecraft-Loader/index.js`): `check`, `progress`,
 * `extract`, `patch`, `error`. Default noop para implementar solo lo que se
 * necesita.
 *
 * <p>L1/L2 (plan de reparación): {@link #error} es solo un hook de
 * notificación; el canal que ABORTA el install es `InstallRes.error` /
 * excepción (LoaderInstaller → Launch emite el mensaje una sola vez). En el
 * original `emit('error')` sin listener lanzaba → la promesa rechazaba → el
 * install abortaba, así que todo error del loader aborta (ninguno "sigue").
 */
public interface LoaderListener {

    default void check(long progress, long size, String element) {
    }

    default void progress(long progress, long size, String element) {
    }

    default void extract(String element) {
    }

    default void patch(String data) {
    }

    default void error(String message) {
    }
}
