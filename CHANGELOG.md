# Changelog

Versionado del port: la fuente de verdad es `version` en `gradle.properties`
(equivalente al `version` de package.json del original). El port versiona de
forma independiente del launcher Electron original (1.0.0 es la primera
release del port, no una paridad de versiones con el 1.2.0 original).

Procedimiento de release:

1. Bump de `version` en `gradle.properties`.
2. Entry en este changelog.
3. Tag `v{version}` en GitHub → el job `release` del CI
   (`.github/workflows/build.yml`) compila, genera MSI+EXE y publica el
   release con los assets. Tags con `beta`/`alpha` se publican como
   prerelease (como el original).
4. El auto-update del launcher (T6.5) compara la versión del release contra
   `app.version` (`-Dapp.version` que inyecta jpackage) y, si hay versión
   mayor con asset `.msi`, descarga e instala (`msiexec /passive`).

## [1.0.7] - 2026-12-20

- Fix: el cache de la lista de instancias se llamaba a sí mismo
  (`StackOverflowError`) → las instancias no cargaban. Ahora el helper usa el
  fetch real de red y un fetch vacío no se cachea (un fallo transitorio ya no
  envenena la sesión).

## [1.0.6] - 2026-12-20

- Fix: el popup de instancias ya no espera la red — la lista se cachea (se
  calienta al abrir el home), así que abre instantáneo. También acelera la
  selección de instancia y el botón JUGAR.

## [1.0.5] - 2026-12-20

- Optimización de rendimiento (arranque, responsividad y memoria):
  - Splash en paralelo (update-check + config remota a la vez) y sleeps de
    arranque de 2.1 s → 0.4 s.
  - `startLauncher` optimista: el home se muestra ya con las cuentas
    cacheadas; el refresh de tokens corre en background (rompe la paridad
    serie del original).
  - Fondo re-codificado (PNG 4 MB → JPEG 210 KB, 1600x900) y fuentes de la
    consola de carga perezosa.
  - Consola con buffer acotado (5000 entradas) bajo lock + drain coalescido
    (elimina el O(n²) de sesiones largas); throttle del progreso del launch.
  - Workers 16 → 8, cache de imágenes estáticas, cap de heap `-Xmx512m`.

## [1.0.4] - 2026-12-19

- Fix del relanzado post-update: el proceso JVM del app instalado es hijo del
  stub, así que el relanzado apuntaba al `java.exe` interno (no abría nada).
  Ahora se relanza el stub (`VoxeliteLauncher.exe`, proceso padre), con
  fallbacks. El log de msiexec queda persistente (`%TEMP%\voxelite-update.log`)
  para diagnóstico.

## [1.0.3] - 2026-12-19

- El update automático **relanza la versión nueva** tras instalar (paridad con
  `runAfterFinish:true` del NSIS original): el script desacoplado relanza el
  exe del launcher solo si `msiexec` terminó con éxito. Flujo completo: abrir
  el launcher → detecta actualización → descarga e instala → se abre la
  versión actualizada.

## [1.0.2] - 2026-12-19

- Fix del update automático: el instalador se lanza **desacoplado** (paridad
  con `quitAndInstall` del original). El flujo viejo corría `msiexec` en
  proceso y lo esperaba — la JVM del launcher vivía con sus archivos locked
  durante el upgrade MSI, así que desinstalaba la versión vieja pero fallaba
  al instalar la nueva. Flujo nuevo: powershell desacoplado espera a que el
  PID del launcher termine y recién ahí corre `msiexec /passive` + cleanup de
  temporales; el splash sale inmediatamente tras lanzarlo.

## [1.0.1] - 2026-12-19

- Fix runtime TLS: `jdk.crypto.ec` en el runtime jlink (sin él TODO TLS
  fallaba en el runtime instalado — popup de conexión y update silencioso).
- Vendor/publisher `SantiAgüero` en version info + firma Authenticode
  autofirmada (antes salía "Unknown").
- Carpeta del menú inicio nombrada (`--win-menu-group`): antes "Unknown".
- Splash usa `icon.png` (logo viejo eliminado del repo).
- Hardening Fase 7: suite core 137 tests, smoke TestFX headless, handler de
  excepciones no capturadas, poll de news cancelable, log-file diario en
  `%APPDATA%/voxelite-launcher/logs`.

## [1.0.0] - 2026-12-19

- Primera release del port: Java 21 + JavaFX 21, jpackage MSI/EXE
  (`VoxeliteLauncher-win-x64.msi` / `.exe`, convención electron-builder del
  original).
- Paridad funcional con el launcher Electron (Fases 0–4: auth Microsoft,
  motor de lanzamiento, multi-cuenta, news, server status, consola, Discord
  RPC, auto-update) y paridad visual 1:1 (Fase 5).
- Datos compartidos con el original: `%APPDATA%\voxelite-launcher`, `.vdb`,
  esquemas remotos (`config.json`, `instances.json` con typos originales).