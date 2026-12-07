package dev.voxelite.launcher.core.launch;

/**
 * `options` que `Minecraft-Loader.js` arma para los sub-loaders
 * (`{path, downloadFileMultiple, loader{type,version,build,config}}`): la
 * carpeta del loader es la raíz de paths, y `config` da el java del patcher,
 * el jar y el json de la versión de Minecraft. `timeout` (ms) es una
 * adición del port (L4): timeout de request para los downloads de
 * installers Forge/NeoForge (antes hardcodeado a 15 s en `Downloader`).
 */
public record LoaderContext(
    String path,
    int downloadFileMultiple,
    String type,
    String version,
    String build,
    String javaPath,
    String minecraftJar,
    String minecraftJson,
    long timeout) {
}
