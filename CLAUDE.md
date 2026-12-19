# CLAUDE.md

Port de VoxeliteLauncher (Electron, `C:\Cosas\Dev\VoxeliteLauncher` — repo de referencia, no editar) a Java 21 + JavaFX 21 + jpackage.

## Reglas del proyecto

- `PLAN.md` es la fuente de verdad del progreso: fases, tareas con checkbox, verificaciones. Marcar `[x]` con fecha al cerrar.
- **Funcional antes que visual** (Fases 0–4 → Fase 5 port visual 1:1 → Fase 6 packaging).
- Strings UI en español, literales del original.
- No cambiar esquemas de datos compartidos (config remoto, `.vdb`, `%APPDATA%\voxelite-launcher`); el launcher Electron actual lee los mismos datos.
- El esquema `instances.json` conserva los typos originales (`loadder`, `loadder_type`, `loadder_version`).

## Arquitectura

- **`core`** (java-library, sin JavaFX): RemoteConfig, Database (.vdb: AES-256-CBC, key SHA256("VoxeliteLauncher"), `iv_hex:cipher_hex`), News+RSS, StatusServer (SLP + mcstatus.io + mcsrvstat), SkinHead, Logger, auth (Microsoft device-code, Mojang), Launch engine (downloader paralelo, libs/rules, assets, Java resolver, Forge/NeoForge/Fabric/Quilt, args, ProcessBuilder).
- **`app`** (JavaFX): 3 stages (splash 400x500, main 1280x720 min 980x552, console 880x560 min 540x360), paneles FXML (login/home/settings), popup, consola, Discord IPC, taskbar progress (JNA).
- **Barras de título nativas**: toda ventana con barra nativa (main, consola, cualquier ventana que agreguemos) llama a `TitleBarTheme.applyToStage(stage)` — dark/light según el SO vía `DWMWA_USE_IMMERSIVE_DARK_MODE` + watcher que re-aplica a todas las ventanas registradas al cambiar el tema.
- **No hay IPC**: UI y core viven en el mismo proceso JVM → event bus interno; los canales `ipcMain/ipcRenderer` del original desaparecen.
- El `Launch engine` emite eventos con la misma semántica que `minecraft-core`: `download{start/end}`, `extract`, `progress(progress,size,element)`, `check`, `estimated`, `speed`, `patch`, `data(stdout)`, `close(exitCode)`, `error`.

## Build

- Toolchain Java 21 (auto-descargado), JavaFX 21.0.4 vía `org.openjfx.javafxplugin`.
- `gradlew build` / `run` / `jpackageAppImage` / `jpackageMsi` / `jpackageExe`.
- MSI/EXE requieren WiX 3.14. El runtime jlink se arma en `app/build/runtime` (módulos: javafx.controls/graphics/web — el web lo usa el WebView del login embebido; fxml y java.prefs fuera, sin uso — más java.net.http, java.xml, java.logging, java.desktop, jdk.management y **jdk.crypto.ec OBLIGATORIO**: sin él no hay SunEC provider y TODO TLS falla en el runtime instalado — SSLHandshakeException handshake_failure en config/update; dev no lo sufre porque usa el JDK completo; bug encontrado en la prueba de instalación 2026-12-19).
- **jlink 21.0.11+ rechaza automatic modules** en el module-path ("automatic module cannot be used with jlink") → el module-path del jlink solo lleva los jars JavaFX; core/app/gson/jna no son modulares y viajan en el `--input` de jpackage (classpath de la app). `iconPath` de jpackage debe ser ABSOLUTO (`rootDir`) — el CWD del daemon Gradle no es la raíz del repo.
- jpackage se invoca vía `jpackage.exe` del toolchain JDK 21 (se deriva de la ruta del `java.exe`; el flag es `--runtime-image`, no `--runtime`). El jar principal debe llamarse exactamente `app.jar` en el `--input` (`archiveFileName` fijo).
- jlink se invoca vía `java -m jdk.jlink/jdk.tools.jlink.internal.Main` (NO `jdk.jtools` — el módulo cambió en 21.0.11).
- **GRADLE_USER_HOME**: el path del usuario contiene `ü` (SantiAgüero), que rompe el worker daemon de Gradle. Usar `GRADLE_USER_HOME="C:/gradle_home"` para builds (en CI no aplica; los runners no tienen unicode).
- `--win-upgrade-uuid` fijo en `app/build.gradle` (6F2B1C9A-…) — el MSI de release se actualiza in-place; no cambiar.

## Traps

- JavaFX CSS **no soporta `var()`** → fuente de verdad `app/.../css/theme.json` (espejo verbatim de `theme.css` del original + bloque `fx`); la tarea Gradle `:app:generateBaseCss` genera `css/base.css` (**GENERADO, no editar a mano**; `processResources` lo corre solo). **`:root` NO matchea el scene root** en JavaFX 21 (verificado con sonda: los tokens ahí nunca resuelven) → los looked-up colors van en `.root` (clase legacy). El hex de 8 dígitos (`#RRGGBBAA`) lo acepta el parser pero se convierte a `rgba()` (sintaxis documentada = upgrade-safe). `base.css` se carga **antes** que `app.css` en las 3 ventanas. Lado Java: `ui.Theme` (loader Gson fail-fast) + `ui.Ease`.
- **No existe `javafx...Interpolation`** en JavaFX 21 → el tipo público es `javafx.animation.Interpolator` (abstracta, override `curve(t)`); su `SPLINE` integrado rechaza puntos de control fuera de [0,1] → la curva spring `cubic-bezier(1,0.46,0,1.29)` (overshoot ~1.06, efecto del original) exige solver propio: `ui.Ease.cubicBezier` (algoritmo CSS/WebKit, Newton + bisección; la bisección importa porque dx/dt se anula en t=0.5 con x1=1,x2=0). Ojo: `Interpolator.interpolate(int,int,double)` devuelve `int` (cuantiza la curva) — para animar dobles usar el overload `double` (el que usa `KeyValue`/`Timeline`).
- JavaFX **no carga woff2** → `Icons.woff2`/`social-icons.woff2` convertidos a ttf con fonttools (+brotli, requerido para woff2) y **name table renombrada a las familias literales del original** (`Icons`/`Social-icons`; las internas eran icomoon/Iconify Explorer Font y JavaFX CSS no tiene `@font-face` para aliasear → sin el rename el CSS no puede referenciarlas). Loader `ui.Fonts` (fail-fast, idempotente; lo llama `LauncherApp.start()` y `iconLabel()`) con el mapping verbatim del font.css: close E90E, minimize E90B, maximize E90C, restore E90D, add E901, delete E902, settings E909, monitor E90A, arrow E002. Las otras 5 familias bundleadas en el original (Poppins/Minecraft-Bold/NotoSans/CascadiaCode/HelveticaNeue) **no se referencian** en ningun CSS/HTML/JS (verificado) → no se cargan (1:1; la UI principal usa Segoe UI del sistema). Los iconos sociales del original eran SVG background-images → ImageView en T5.8. Las Google Fonts de la consola (Space Grotesk/JetBrains Mono, no bundleadas) → T5.9 las bundlea.
- Tooling (Claude Code): los parametros de las tools se procesan como JSON → una secuencia backslash-u-hex escrita literal llega como el caracter real (y a veces se corrompen otros literales) → inyectar escapes unicode en fuentes via python con `chr(92)` para el backslash, y **verificar los bytes del archivo despues de escribir**.
- JavaFX no tiene `backdrop-filter` → aproximación translúcida para glass cards.
- `backdrop`, `linear-gradient` y `box-shadow` CSS del original no mapean 1:1 a JavaFX; aproximar visualmente (Fase 5).
- No usar `preductname` (bug del original); la versión viene por `-Dapp.version` (java-option de jpackage).
- msiexec en Git-Bash: invocar vía `cmd //c "msiexec /qn /i path"` (MSYS convierte `/i` `/qb` en paths). `/x` sin properties (pasar `MSIINSTALLPERUSER=1` fuerza reconfigure, no uninstall).
- MSI per-user se instala en `%LOCALAPPDATA%\VoxeliteLauncher` (no `Programs\`). Bundle EXE (burn) requiere elevación; registra el MSI en HKLM. Su uninstall: `Start-Process exe -Verb RunAs -ArgumentList '/quiet /uninstall /log path' -Wait` (UAC).
- Screenshots: capturar solo la ventana del proceso por PID (`shotwin.ps1`: EnumWindows + PrintWindow con PW_RENDERFULLCONTENT para ventanas ocultas por fullscreen); nunca la pantalla completa.
