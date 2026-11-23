package dev.voxelite.launcher.core.launch;

import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;

/**
 * Eventos del Launch engine (CLAUDE.md), espejo de los `ipcRenderer` de
 * `panels/home.js` + `Launch.js`: `download{start,end}`, `extract`,
 * `progress`, `check`, `estimated`, `speed`, `patch`, `data(stdout)`,
 * `close(exitCode)`, `error`.
 *
 * En el original `close` emite la cadena `'Minecraft closed'`; aquí (y en
 * `home.js`) el consumidor usa el exit code. `download{start,end}` no se emite
 * en `minecraft-core` (canal vestigial del UI); el port lo emite desde el
 * `Downloader` por archivo, según CLAUDE.md.
 */
public interface LaunchListener {

    default void download(String status, DownloadFile file) {
    }

    default void extract(String element) {
    }

    default void progress(long progress, long size, String element) {
    }

    default void check(long progress, long size, String element) {
    }

    default void estimated(double seconds) {
    }

    default void speed(double bytesPerSecond) {
    }

    default void patch(String data) {
    }

    default void data(String line) {
    }

    default void close(int exitCode) {
    }

    default void error(String message) {
    }
}
