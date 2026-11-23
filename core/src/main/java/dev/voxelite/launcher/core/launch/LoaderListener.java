package dev.voxelite.launcher.core.launch;

/**
 * Eventos de los loaders (`Minecraft-Loader/index.js`): `check`, `progress`,
 * `extract`, `patch`, `error`. Default noop para implementar solo lo que se
 * necesita.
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
