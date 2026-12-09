# PLAN.md — Migración de VoxeliteLauncher (Electron) a Java + JavaFX + jpackage

Port funcional del launcher desde `C:\Cosas\Dev\VoxeliteLauncher` (Electron v1.2.0, fork de CraftLaunch/Selvania) hacia un launcher nativo en **Java 21 + JavaFX**, empaquetado con **jpackage** (MSI y/o EXE).

> **Prioridad declarada:** primero la parte **funcional** (Fases 0–4), luego el **port visual 1:1** (Fase 5), y por último empaquetado/packaging (Fase 6). La implementación interna NO es 1:1 con el original — solo la funcionalidad y el aspecto visual deben ser equivalentes.

---

## Índice de fases y estado

| Fase | Nombre                                                        | Estado         |
| ---- | ------------------------------------------------------------- | -------------- |
| 0    | Scaffolding del proyecto y build base                         | ✅ Completada  |
| 1    | Fundamentos de core (config, DB, news, status, skins, logger) | ✅ Completada  |
| 2    | Autenticadores (Microsoft, Mojang)                            | 🔄 En progreso |
| 3    | Motor de lanzamiento de Minecraft (Launch engine)             | 🔄 En progreso |
| 4    | Shell de aplicación: ventanas, paneles y lógica UI funcional  | 🔄 En progreso |
| 5    | Port visual 1:1 (CSS/FXML → JavaFX)                           | ⬜ Pendiente   |
| 6    | Empaquetado jpackage (MSI/EXE), auto-update y CI              | ⬜ Pendiente   |
| 7    | Hardening: tests, QA E2E, performance                         | ⬜ Pendiente   |
| 8    | Aceptación final y paridad con el original                    | ⬜ Pendiente   |

**Leyenda de checkboxes:** `[ ]` pendiente → `[~]` en progreso → `[x]` completo. Cada fase debe cerrar con **todas** sus verificaciones marcadas antes de pasar a la siguiente. Registrar fecha de cierre al lado de cada `[x]`.

---

## Contrato de compatibilidad (lo que DEBE mantenerse idéntico)

El original comparte datos/protocolos con servidores externos y usuarios existentes. Esto NO es negociable:

1. **`config.json` remoto** (`https://api.imsanty.com/v1/launcher/config/config.json`): campos `client_id`, `online` (bool true=Microsoft / string URL=AZauth / false=offline; el esquema NO cambia —lo comparte el launcher Electron— pero el port ya no interpreta la string URL como AZauth, eliminada 2026-12-08 en T4.13: cualquier valor que no sea `true` se trata como offline), `maintenance`, `maintenance_message`, `rss`, `dataDirectory`.
2. **`instances.json`**: esquema exacto, **incluidos los typos originales** (`loadder`, `loadder_type`, `loadder_version`), `url`, `verify`, `ignored[]`, `whitelistActive`, `whitelist[]`, `status`, `name`.
3. **Endpoint de archivos** `GET /launcher/files?instance=<name>` (es el `url` del Launch).
4. **`.vdb`**: AES-256-CBC, key = `SHA256("VoxeliteLauncher")`, formato `iv_hex:cipher_hex`, tablas `accounts` y `configClient` como array `{id, json_data}`.
5. **userData path**: `%APPDATA%\voxelite-launcher` (Electron usa `package.json:name`). El launcher Java debe leer la misma ruta para no romper installs existentes.
6. **Microsoft OAuth**: chain OAuth2 → Xbox Live → XSTS → Minecraft Services, con `client_id` del config.
7. **Azul/Azul CDN (Celestia API)** para descarga de Java.
8. **SLP (Server List Ping)** estándar + fallbacks `api.mcstatus.io` y `api.mcsrvstat.us/icon/`.
9. **Eventos de Launch** (semántica exacta): `download{status: start/end, file}`, `extract`, `progress(progress,size,element)`, `check(progress,size,element)`, `estimated(seconds)`, `speed(bytes/s)`, `patch`, `data(stdout)`, `close(exitCode)`, `error(err)`.
10. **Discord RPC**: App ID `1447501963955535892`, asset key `voxelite_launcher`.
11. **Strings UI en español** (el original las mantiene en español).

**No se porta** (excluido a propósito): obfuscación de JS, `src/`→`app/` rewrite, nodemon/DEV_TOOL/devtools, `electron-updater` (se reemplaza), paths mac/linux, `easterEgg` mac `intelEnabledMac` (opcional, ver T5.9).

**Licencia**: esta versión **no tiene licencia** por ahora (D-6). El launcher porteado es un fork con libertad de uso: no hay atribuciones de autoría de terceros que mantener en el repo ni en el panel Créditos (que apunta a las redes de **SantiAgüero**).

---

## Stack propuesto

- **Java 21 LTS** + **JavaFX 21** (Gradle: `org.openjfx.javafxplugin`).
- **Gradle** multi-módulo: `app` (JavaFX UI) + `core` (lógica de launcher, sin dependencias de UI) — `core` testeable sin GUI.
- **Gson** para JSON (version JSON, manifests, config, news), **java.net.http.HttpClient**, **java.util.zip** para unzip, **java.util.prefs** no — todo en stdlib.
- **JUnit 5** para tests (el original no tiene tests; agregar cobertura en core es una mejora clave).
- **JNA** (solo Windows, opcional, ver D-3) para taskbar progress.
- **Discord IPC**: cliente propio sobre named pipe AF_UNIX (`java.net.UnixDomainSocketAddress`, Java 16+) — sin librería externa. Ver D-4.
- **jpackage** (incluido en JDK 21): `--type msi`, `--type exe`, runtime vía `jlink` (auto-contenido, usuario no necesita Java).
- **No hay IPC**: en Java UI y core viven en el mismo proceso → los canales `ipcMain/ipcRenderer` desaparecen; se reemplaza por servicios + event bus interno. **Esta es la mayor simplificación del port.**

## Decisiones cerradas (2026-11-20, usuario)

- **D-1 MSI vs EXE por defecto**: **EXE** como formato de distribución default; soportar ambos. `msi` = MSI, `exe` = bundle.
- **D-2 Scope de instalación**: **per-user** (no requiere admin para el MSI). El bundle EXE requiere elevación.
- **D-3 Taskbar progress**: **JNA** (ITaskBar3List, Windows-only).
- **D-4 Discord RPC**: **cliente IPC propio** sobre named pipe (`java.net.UnixDomainSocketAddress`), sin deps.
- **D-5 Auto-update**: **como está recomendado**: `msiexec /i "new.msi" /passive /norestart /L*v "update.log"` desde GitHub Releases.
- **D-6 Licencia**: esta versión **no tiene licencia** por ahora; los créditos son de **SantiAgüero** (el panel Créditos ya apunta a sus redes). El launcher porteado es un fork con libertad de uso: no impone atribuciones de terceros. *(2026-12-08: removidas del port las menciones de autoría/licencias de terceros — pedido del usuario, T4.14.)*
- **D-7 Firmado de código**: **por defecto** (ninguno, sin self-signed).

---

## Fase 0 — Scaffolding del proyecto y build base

**Objetivo**: repo Gradle funcional que compile JavaFX y produzca un app-image MSI/EXE con jpackage, ejecutándose en una máquina limpia.

- [x] **T0.1** (2026-11-20) Crear estructura Gradle multi-módulo (`app`, `core`), `settings.gradle`, Java 21 toolchain, plugin `org.openjfx.javafxplugin`.
- [x] **T0.2** (2026-11-20) Clase `Main` mínima con Stage vacío; `core` sin dependencias de JavaFX. (Gradle 9, toolchain 21 vía foojay, JDK 25 local)
- [x] **T0.3** (2026-11-20) Tarea Gradle `jpackage` custom invocando `jpackage.exe` del toolchain JDK 21 (`--runtime-image` es el flag correcto, no `--runtime`): `jpackageAppImage`, `jpackageMsi`, `jpackageExe`; icon `.ico` copiado. App-image verificado; MSI/EXE pendientes de WiX (T0.5).
- [x] **T0.4** (2026-11-20) Runtime `jlink` (módulo `jdk.jlink/jdk.tools.jlink.internal.Main` en JDK 21) con JavaFX (`javafx.controls/fxml/graphics` + base) → app auto-contenido. Verificado: exe del app-image arranca sin JAVA_HOME.
- [x] **T0.5** (2026-11-20) WiX 3.14 instalado en la máquina de dev. Verificado: `jpackageMsi` y `jpackageExe` generan instaladores y el ciclo install→launch→uninstall funciona.
- [x] **T0.6** (2026-11-20) Copiar activos visuales del original a `app/src/main/resources` (icon, pngs, svgs, fuentes) y definir layout de resources. Nota: woff2 se copia raw; conversión a ttf en T5.2.
- [x] **T0.7** (2026-11-20) README + CLAUDE.md inicial del nuevo repo; git init; `.gitignore` (build/, runtime/).
- [x] **T0.8** (2026-12-07) CI básico (GitHub Actions): `build` + `jpackage` para Windows x64. (workflow creado; primer run verde en `main`: 2026-11-21 y 2026-11-28 — verificado vía API anónima `api.github.com/repos/ImSanty/islauncher/actions/runs`, sin `gh` CLI. El trigger de push ahora incluye `feat/**` (2026-12-07): el repo es público (minutos ilimitados) y cada push de la rama de trabajo queda verificado por CI; además `pull_request` cubre las PR a `main`)

**Verificación Fase 0:**

- [x] (2026-11-20) `gradlew build` sin errores + SmokeTest PASSED.
- [x] (2026-11-20) `gradlew jpackageAppImage` → app-image con `VoxeliteLauncher.exe` que arranca con su runtime jlink propio (JAVA_HOME no requerido; verificado con tasklist).
- [x] (2026-11-20) `gradlew jpackageMsi` y `gradlew jpackageExe` → instaladores verificados con screenshots de la app instalada (título `VoxeliteLauncher v1.0.0`). Ciclo completo: MSI se instala per-user en `AppData\Local\VoxeliteLauncher` (no `Programs\...`), la app arranca, y `/x` limpia dir+registro. Traps: en Git-Bash invocar msiexec vía `cmd //c` (MSYS convierte `/i` `/qb` en paths); `/x` sin properties (`MSIINSTALLPERUSER` fuerza reconfigure); el bundle EXE (burn) requiere elevación y registra el MSI en HKLM.
- [x] (2026-12-07) CI verde (primer push): runs de `main` 2026-11-21 y 2026-11-28, ambos `success` (build + tests + jpackageAppImage). Job opcional MSI/EXE (`workflow_dispatch`, WiX 3.14 pinneado) sin correr aún — el smoke test de release es T6.8.
- [x] (2026-11-20) D-1..D-7 cerradas por el usuario.

## Fase 1 — Fundamentos de core

**Objetivo**: módulos `core` sin GUI replicando `utils/config.js`, `database.js`, `StatusServer`, `skin2D`, `news`, `logger`, con tests.

- [x] **T1.1** (2026-11-23) Módulo `RemoteConfig`: endpoints derivados de la base `https://api.imsanty.com/v1`; `GetConfig` con gate de `maintenance`/`maintenance_message` y `error` de conexión; modelo tipado (Gson).
- [x] **T1.2** (2026-11-23) `InstanceEntry` + `normalizeInstanceEntry` (default `url` a `${filesEndpoint}?instance=...`), preservando esquema/typos.
- [x] **T1.3** (2026-11-23) Base de datos `.vdb`: criptografía AES-256-CBC compatible (key SHA256("VoxeliteLauncher"), `iv:cipher`), tablas `accounts`/`configClient`, CRUD (`createData` con id seq, `readData`, `readAllData`, `updateData`, `deleteData`), ruta `%APPDATA%/voxelite-launcher/database`, semilla de `configClient` (defaults id=1).
- [x] **T1.4** (2026-11-23) Migración legacy: detección de `database.sqlite` y creación de `database/` (comportamiento original).
- [x] **T1.5** (2026-11-23) News: `news.json` + parser RSS (`xml-js` → StAX; campos title, content:encoded, dc:creator, pubDate). Nota: los names con prefijo se resuelven con `prefix:localName` (`XMLStreamReader` no expone QName como String; `getLocalName()` devuelve `encoded`/`creator` y se pierden los keys de xml-js).
- [x] **T1.6** (2026-11-23) SLP client (StatusServer): TCP, handshake, JSON, favicon, `ms`; `getStatus()` con timeout.
- [x] **T1.7** (2026-11-23) Fallbacks externos: mcstatus.io v2 + mcsrvstat.us icon → mismo modelo `{icon, ping, players, online}`.
- [x] **T1.8** (2026-11-23) Skin head renderer: recortar (8,8,8,8) + (40,8,8,8) sobre 8x8 (BufferedImage, sin JavaFX) → base64 PNG.
- [x] **T1.9** (2026-11-23) Logger facade con niveles y colores ANSI; hook para redirigir a consola UI después.
- [x] **T1.10** (2026-11-23) Harness CLI de demo (`core:demo`) que ejercita config→news→status→skin con datos reales.

**Verificación Fase 1:**

- [x] (2026-11-23) Tests unitarios: 20 tests verdes (`gradlew build`) — crypto round-trip + lectura de los `.vdb` reales del launcher Electron (`VdbCryptoTest.leeVdbDelLauncherElectron`, `-Dvoxelite.vdb.dir`), CRUD tablas, normalización de instances, parse RSS fixture, skin crop fixture.
- [x] (2026-11-23) Harness CLI: config real de api.imsanty.com (online=Microsoft, maintenance=false), 4 instancias normalizadas, news real (14 items), SLP contra `mc.hypixel.net` (online, ping 618ms, players 13475/200000), externo mcstatus.io, skin head de Steve real (data URI 8x8).
- [x] (2026-11-23) Compatibilidad bidireccional `.vdb` (`tools/vdb-interop/`): el `.vdb` escrito por `VdbCrypto` se descifra y parsea con el algoritmo literal de `database.js` (Node), y el `.vdb` cifrado por Node lo lee `VdbCrypto`; `zzz:zzz` → null. Verificado con Node v22 + jshell contra `core-1.0.0.jar`.

## Fase 2 — Autenticadores

**Objetivo**: `Microsoft`, `Mojang` con la misma forma de datos que `types.d.ts` (campos `access_token`, `client_token`, `uuid`, `name`, `user_properties`, `meta`, `xboxAccount`, `profile.skins`). *(AZauth se eliminó del alcance el 2026-12-08 por pedido del usuario — T4.13; las entradas T2.3/T2.5/T2.6 quedan como registro histórico de lo que se construyó en su momento.)*

- [x] **T2.1** (2026-11-23) **Microsoft (device code flow)**: `requestDeviceCode()` (devicecode endpoint), `login()` abre navegador del sistema (`Desktop.browse`, swallow de excepción como el `openExternal` del original) + `pollDeviceCode(code, canceled)` (`authorization_pending` sigue, `slow_down` suma al interval, `expired_token`/`cancel` → error), `exchangeCodeForToken`, `getAccount(oauth2)` con la cadena exacta: XBL (`RpsTicket d=`, RelyingParty `http://auth.xboxlive.com`) → XSTS RETAIL `rp://api.minecraftservices.com/` → `login_with_xbox` (`XBL3.0 x=uhs;token`) → `entitlements/mcstore` → `minecraft/profile` → segunda XSTS `http://xboxlive.com` (xuid/gtg/agg). Parámetros del original conservados: `client_id` default `00000000402b5328`, scope `XboxLive.signin offline_access`, redirect `https://login.live.com/oauth20_desktop.srf`, cobrandid `8058f65d-…` + `prompt=select_account` en `authorizationUrl()`.
- [x] **T2.2** (2026-11-23) `Microsoft.refresh(acc)`: gate en ms fiel al original (`Math.floor(Date.now())` → `System.currentTimeMillis()`, `expires - 7200`); si no expira → solo `getProfile` (skins/capes); si expira → token MSA `oauth20_token.srf` con `grant_type=refresh_token`. Errores de oauth2 NO llevan `refresh_token` (línea 126 del original); xbl/xsts/mcLogin/mcStore/mcProfile/xboxAccount sí. `meta.access_token_expires_in` en ms, `demo` false.
- [x] **T2.3** (2026-11-23) **AZauth**: base resuelta con `URI.resolve("/api/auth")` / `("/api/skin-api/skins")` (espejo de `new URL()`), `login{email,password,code}` (code null serializado — requiere `serializeNulls`), `pending`+`2fa` → `AuthOutcome.A2F`, `status error` → Failure `{error:true, reason, message}`, éxito → `client_token=uuid`, `user_info{id,banned,money,role,verified=email_verified}`, `meta{online:false,type:'AZauth'}`, skins desde skin API (404 → solo `url`), `signout` false iff `data.error`.
- [x] **T2.4** (2026-11-23) **Mojang**: login offline sin password → uuid de 16 bytes hex (32 chars) = access_token = client_token, `meta{online:false,type:'Mojang'}`, 0 requests; `/authenticate` con `agent{name:"Minecraft",version:1}` + `clientToken` + `requestUser`, `/refresh`, `/validate` (solo 204 → true), `/invalidate` (body `""` → true), `changeAuthApi` (nombre del original: `ChangeAuthApi`).
- [x] **T2.5** (2026-11-23) `AuthError{error, errorType, message, refresh_token, raw}` (`errorType` = endpoint, `message` = `error_description`/`errorMessage`/`message`), `AuthOutcome` sealed (`Success`/`Failure`/`A2F`) para popups UI.
- [x] **T2.6** (2026-11-23) Tests con fixtures offline: cadena Xbox/XSTS completa (orden de requests + bodies parseados con Gson, `=` escapado `=` → aserciones sobre JSON parseado, no string-contains), gates de refresh, A2F/verify/signout AZauth, Mojang offline/online/validate/204/changeAuthApi, round-trip `.vdb` de cuentas.
- [x] **T2.7** (2026-12-07) **Device flow con client_id registrado (app Azure del usuario)**: el "futuro client_id" que T2.1 dejaba pendiente ya existe — `109e74bb-1224-4c1b-9413-c5da01eaaf31` (constante `DEVICE_FLOW_CLIENT_ID`; `config.clientId` remoto sigue sobrescribiendo ambos flows). `requestDeviceCode`/`pollDeviceCode` van a los endpoints AAD con tenant `consumers` (`login.microsoftonline.com/consumers/oauth2/v2.0/devicecode` y `/token`, sin `grant_type` en el primero) — **corrección 2026-12-07**: con tenant `common` el devicecode se emitía pero el token fallaba con AADSTS90011 ("The scope 'XboxLive.signin offline_access' is not configured for this tenant", login real del usuario); `consumers` (cuentas personales) emite el token y el access_token es válido en la cadena XBL/XSTS (verificado con launcher de referencia MCUGLauncher PR #34 — `consumers` + mismo scope — y openiddict/openiddict-core#1763); `authorizationUrl`/`exchangeCodeForToken`/refresh MSA conservan el client oficial `00000000402b5328` + login.live.com (flujo verificado con login real 2026-11-28). `refresh()` detecta el origen de la cuenta **sin estado extra** (esquema `AuthUser.Meta` compartido con Electron, no se toca): los refresh tokens de AAD son rechazados por oauth20_token.srf con `invalid_grant` → reintento único en el endpoint AAD con el client de device flow; cuentas MSA = 1 request (paridad). Tests: 3 nuevos (endpoints AAD + client Azure, polling con client del config, fallback AAD en `invalid_grant` + no-reintento con otros errores) → 145 tests core, 0 fallos. **Prerrequisito del usuario**: "Allow public client flows" habilitado en la app Azure (Authentication tab) — el endpoint devicecode devuelve AADSTS70002 hasta que se habilite (verificado 2026-12-07 con curl; el client SÍ es reconocido: no es AADSTS700016). LoginPanel sin cambios (el fallback navegador+pegar código ya existía para cuando el device flow falla).

**Verificación Fase 2:**

- [x] (2026-12-07) Login Microsoft real con cuenta Xbox propia (flow completo, token guardado).  *(requiere cuenta del usuario; `gradlew :core:demo` no toca la red de auth — flow verificado con fixtures, pendiente de login real. Desde T2.7 el device flow usa la app Azure del usuario; "Allow public client flows" ya habilitado. Primer login real 2026-12-07: devicecode OK pero AADSTS90011 al pedir el token con tenant `common` → tenant corregido a `consumers`; segundo intento 2026-12-07: el token se emitía pero tras el signin el popup salía EN BLANCO (`AuthError.of` solo leía `error_description`; los errores XBL/XSTS y los sintéticos `NO_MINECRAFT_*` no lo traen) → fallback `error_description`→`errorMessage`→`message`→`error` (popup nunca en blanco) + log del payload raw en consola (`LoginPanel.finish`); tercer intento 2026-12-07 (con el popup ya informativo): error real = 403 "Invalid app registration, see https://aka.ms/AppRegInfo" desde `login_with_xbox` (McLogin) — XBL/XSTS responden OK, el corte es la **allowlist de AppIDs de Mojang** y el AppID del usuario no está; la revisión es por email en batches semanales (referencia: KomorebiLauncher issue #5 — aprobado en el 5.º envío con app nueva citando release + SHA-256 del instalador; device flow y flujo de navegador comparten AppID, así que ningún flow lo evita). Decisión: la UI vuelve al **flujo MSA del original** (client oficial 00000000402b5328 + navegador + pegar código; verificado 2026-11-28) y el device flow queda en core sin uso por la UI hasta que el AppID del usuario sea aprobado). Cuarto intento 2026-12-07 (pedido del usuario: "solo clickear el boton ... nada mas"): la UI abre una **ventana embebida (WebView)** que carga `authorizationUrl()` y captura el redirect `oauth20_desktop.srf?code=` in-process — equivalente al BrowserWindow del original —: click → pagina de la cuenta → listo, sin pegar codigo; `?error=` del redirect → Failure; si el WebEngine no carga (WebKit de JavaFX puede no renderizar el login de Microsoft), fallback automatico a navegador externo + pestana `login-code` (pegar codigo, comportamiento anterior). Build: `javafx.web` agregado a los modules de javafxplugin y al `--add-modules` de jlinkRuntime (el module-path de jlink ya auto-colecta los jars `javafx-*`; los natives viajan en el jar `-win` del `--input` de jpackage, mismo mecanismo que desde Fase 0). Quinto intento 2026-12-07 (el usuario corrige: el mismo procedimiento en Electron funciona en este preciso momento → la diferencia es de implementación, no de Microsoft): paridad con `GUI/Electron.js` — (1) UA Chromium real vía `engine.setUserAgent` (el default del WebEngine `...JavaFX/21 Safari/617.1` es señal de riesgo; probe lo confirmó); (2) cookies de dispositivo persistentes: `WebCookieStore` implementa `java.net.CookieHandler` (probe 2026-12-07: el WebEngine consulta `CookieHandler.getDefault()` — GET/PUT con `set-cookie`; los internals `com.sun.webkit.network.*` no se exportan, la SPI es la ruta pública), archivo propio `%APPDATA%\voxelite-launcher\webview_cookies.txt` (no toca `.vdb`/config/instances.json); (3) borrado de cookies `live.com` antes de cada login (Electron.js:17-22: sesión frescas, dispositivo reconocido conservado); (4) ventana 1000x650 no-resizable centrada (defaultProperties del BrowserWindow); (5) redirect sin `code=` ni `error=` = cancelación silenciosa (Electron resuelve `"cancel"` sin popup). Sin cookies, cada login WebView es un dispositivo nuevo → Microsoft exige 2FA push y el push falla ("Request wasn't sent / We couldn't send a request to your mobile device"); con el store persistido el segundo login en adelante debería saltearse como en Electron. CERRADO 2026-12-07: usuario confirma "si, inicia bien" — flow completo exitoso con la paridad Electron (click → pagina Microsoft → cuenta → token guardado → launcher inicia)*
- [x] (2026-11-23) `refresh` de una cuenta guardada tras cerrar sesión (expiración simulada): `refreshGateRefrescaSoloProfile` (expira en el futuro → 2 requests, profile+skin, nunca el endpoint de token) y `refreshTokenCuandoExpirado` (expirado → primer request `oauth20_token.srf` con `grant_type=refresh_token`).
- [x] (2026-12-08) Login offline (Mojang) + validación de nombre (>=3 chars, sin espacios) idéntico al original.  *(login offline verificado: tests + harness imprime uuid 32-hex `meta.online=false`; la validación de nombre vive en el renderer `login.js:84-100` — 'Su nombre debe tener mas de 3 caracteres.' / 'Su nombre no puede tener espacios.' → portada en el panel login (LoginPanel.java:369,373, literales exactos), verificada en la auditoría de Fase 4 2026-12-08)*
- [x] (2026-12-08) ~~Login AZauth (con A2F si el server lo permite) + verify~~ — **cancelada**: AZauth se eliminó del alcance por pedido del usuario (T4.13); el launcher solo tendrá offline (Mojang) y premium oficial (Microsoft). El flow había quedado verificado con fixtures (`pending`+`2fa`→A2F, `status error`→Failure, verify con access_token, signout, skin 404) pero el código se borró.
- [x] (2026-11-23) Cuentas guardadas en `.vdb` son leídas por el launcher Electron original: `tools/vdb-interop/java_auth.jsh` (Java escribe cuenta formato `getAccount` → `auth_java.vdb`) se descifra y parsea con el algoritmo literal de `database.js` (`node_auth_check.js` → `xuid=2535423982381234(number)`, base64 y `refresh_token` conservados); la cuenta con forma de `types.d.ts` escrita por Node (`auth_node.vdb`) se lee en Java como `AuthUser` (`java_auth_read.jsh`). Verificado con Node v22 + jshell contra `core-1.0.0.jar`.

## Fase 3 — Motor de lanzamiento (Launch engine)

**Objetivo**: reimplementar `minecraft-core/Launch` en `core`, con API de eventos espejo (`LaunchListener`).

- [x] (2026-11-23) **T3.1** Modelos de datos Gson: `MinecraftModels.java` — `VersionJson`, `Library`, `Rule`, `Downloads`+`Artifact`, `AssetIndex`, `LoggingConfig`, `Arguments{game,jvm,default-user-jvm}` (`@SerializedName`), `VersionManifest`, `DownloadFile` (con `withPath`). Test `MinecraftModelsTest` parsea un fixture 1.20.5 completo (rules, natives, classifiers, `default-user-jvm`, `nativesList` mutable).
- [x] (2026-11-23) **T3.2** Manifests: version manifest Mojang, Fabric/Quilt/legacy metadata, Forge promotions (`maven-metadata.json` del original + `latest.json`), `maven-metadata` para build `latest`/`recommended`.  *(`VersionResolver` — manifiesto Mojang con `?_t=`, shorthands `r/lr/s/ls`, mensaje literal `Minecraft <v> is not found.`; endpoints de loaders+mirrors en `Utils.loader()`/`Utils.MIRRORS`; resolución `latest`/`recommended` + `promotions_slim` verificada en `ForgeTest`/`FabricTest`)*
- [x] (2026-11-23) **T3.3** **Downloader** (`Downloader.java`) + **Bundle** (`Bundle.java`): `downloadFileMultiple(files,size,limit,timeout)` con pool de workers, dirs pre-creadas, small <1MB buffer único / grandes streaming, `progress` throttled 50ms + progreso final forzado con `element=null`, `speed`/`estimated` cada 500ms (window 5), timeout → borra parcial + `error`; `checkURL` HEAD y `checkMirror` primer 200; `checkBundle` fast-pass (CFILE, size, `ignored[]`) + hash paralelo (`check(checked,total,'Checking files')`, concurrency 64), `getTotalSize`, `checkFiles` (borra extras, respeta `loader/`/`runtime`/`ignored`, limpia dirs vacías). Original no tiene resume (re-descarga el archivo al fallar) → espejo literal. Eventos `download{start,end}` los emite la API Launch (T3.11). Tests: `DownloaderTest` (server local `com.sun.net.httpserver`: small/large, timeout→error, 404→archivo vacío como el original, checkURL/checkMirror), `BundleTest` (matrix checkBundle + checkFiles).
- [x] (2026-11-23) **T3.4** **Libraries** (`Libraries.java`): `getLibraries()` — rules[0].os short-circuit, natives `{os}`→`${arch}` (mojangArch x64→64, x86→32) + classifiers, client jar `versions/<id>/<id>.jar`, CFILE del json con `json.raw` (texto original del manifiesto); `getLogging()` → `assets/log_configs/<id>` type `Log_configs`; `getAssetsOthers(url)` (hash→sha1, type=primer segmento, prefijo `instances/<inst>/`); `natives(bundle)` extrae jars `Native` a `versions/<id>/natives` sin `META-INF` (`ZipUtil` con zip-slip guard para archives no confiables). Test `LibrariesTest`: `${arch}`+classifiers, CFILE raw, logging, assetsOthers con instancia, extracción sin META-INF.
- [x] (2026-11-23) **T3.5** **Assets** (`Assets.java`): `getAssets(json)` — assetIndex → CFILE `assets/indexes/<id>.json` (raw) + objects `assets/objects/<hash[0..2]>/<hash>` con url `resources.download.minecraft.net`; sin assetIndex → `[]`; fetch error → literal `Failed to fetch asset index: ...`. `copyAssets()` legacy: lee `assets/indexes/`, crea dirs de `resources/` (sin último segmento) y copia solo si el target no existe (logging xml lo cubre T3.4 `getLogging`). Test `AssetsTest`: index+objects, copyAssets a `resources/`, sin-index no-op, sin assetIndex vacío.
- [x] (2026-11-23) **T3.6** **Java resolver** (`JavaResolver.java`): `getJavaFiles(json)` — Mojang java-runtime `all.json` (archMapping windows-x64/x86/arm64, mac-os/arm64 según `intelEnabledMac`, linux-i386), manifest → files con `executable`, path `runtime/<name>/...` con `toDelete`, exe `bin/javaw.exe` (win32) / `bin/java`; component null → `jre-legacy`; sin mapping/manifest → fallback. `getJavaOther()` fallback Celestia/Zulu (`api.azul.com`), mensaje literal `No Java versions found for the specified parameters.`, zip a `runtime/jre-<major>` + extracción solo si el exe no existe. Nota: el original usa `bin/java` literal en Windows (bug del original — los zips de Zulu traen `bin/java.exe`); se conserva literal. `javaPath` custom (T3.9/T3.10). Tests `JavaResolverTest`: manifest con executable flags, Zulu sin descarga si existe, vacío con mensaje literal, `jre-legacy`.
- [x] (2026-11-23) **T3.7** **Loader Fabric/Quilt/LegacyFabric**: `FabricFamily` — metadata (`meta.fabricmc.net/v2/versions`), `latest`→primer loader entry, json `loader/${version}/${build}/profile/json`, literales `FabricMC doesn't support Minecraft <v>` y `Fabric Loader <b> not found, Available builds: ...` (+ fallback `An error occurred while fetching Fabric JSON`); un `check(checked++,libs.size(),'libraries')` por lib, url `lib.url + path/name`, workers `ctx.downloadFileMultiple` timeout 10s. `LegacyFabric`/`Quilt` comparten la familia con su metadata. Tests `FabricTest`: latest→primer build + lib descargada + `check(0,1,'libraries')`, literales, `GetLoader` (json indent 4 + copia del jar + inyección `loader`), `GetArguments` (`${version_name}`/`${library_directory}`/`${classpath_separator}`).
- [x] (2026-11-23) **T3.8** **Loader Forge/NeoForge**: `ForgeFamily` — installer por `maven-metadata.json` + `promotions_slim` (`latest`), `meta.json` classifier installer/client/universal, md5 + `delete` en `Invalid hash`, literales `Forge <v> not supported` / `Build <b> not found, Available builds: ...` / `Invalid forge installer`; `extractProfile` nuevo (`install`+`versionInfo`) y viejo (`json`+extra → `Invalid additional JSON in forge installer`); `extractUniversalJar`: `filePath`→nombre de la coordenada `net.minecraftforge:forge:<build>` + `data/client.lzma`→`-clientdata.lzma` con eventos `Extracting <name>...`, old-style→`skipFilter=false`; `downloadLibraries` dedupe + skip prefijo sin artifact + `checkMirror` con artifact fallback + `Library <name> not found` emite y sigue (`notFoundMessage` null); `ForgePatcher`: BINPATCH, `check` de existencias, spawn real, stdout→`patch`, literal byte-verificado `Le patcher Forge s'est terminado avec le code <code>`; NeoForge: `neoforgeVersionToMinecraft` (snapshot `0.x`, 4-parts `+snapshot-N`/`+pre-N`, `21.x`→`1.21.x`) + `oldApi`. Tests `ForgeTest` (9): installer latest hash-valida, literals, hash→delete, extractProfile nuevo/viejo, universal+lzma, libs skip/artifact/notFound, patch check-true, patcher real→exit 1, integración `Loader.GetLoader` forge.
- [x] (2026-11-23) **T3.9** **Argumentos** (`Arguments.java`): game — todos los placeholders del original (`xuid`→accessToken sin xbox, `user_type` `Xbox` por id 1.16+, dedupe loader por flag, `--width/--height`, `GAME_ARGS`); jvm — core list exacta, osSpecific solo sin `minecraftArguments`, bypassOffline hosts, `java.library.path` solo con `nativesList`, log4j, `default-user-jvm` con dedupe de key (`-Xmx`/`-D`); classpath — loader primero, dedupe semver `1.14.4–1.18.2`+windows (gt gana), skips rules/natives, `isOldForge`→forge jar, `mcp` reemplaza el jar, `-cp` sep `;`. Tests `ArgumentsTest` (8): game exacta, jvm core exacta, osSpecific/bypassOffline/nativesList, default-user-jvm keys, semver+skips+mainClass, isOldForge, mcp, dedupe por filename.
- [x] (2026-11-23) **T3.10** **Process launch**: spawn `[java, jvm..., -cp, classpath, loaderArgs.jvm..., mainClass, game..., loaderArgs.game...]` con ProcessBuilder en `logsPath()`, `redirectErrorStream` → stdout/err línea a línea → `data`, exit code → `close(code)`, `detached` según `closeLauncher`. En `LaunchTest` un `java` real con jar inválido → `close(1)` y `data` contiene `main class`; `Launching with arguments` enmascara tokens (`????????`) y recorta el prefijo `path/`.
- [x] (2026-11-23) **T3.11** API espejo `Launch.Launch(opts)` + `LaunchListener{download,extract,progress,check,estimated,speed,patch,data,close,error}` (todas default) + `LaunchOptions` completo con `normalize()` (loader lowercase, clamp `downloadFileMultiple` [1,30], default `./loader/<type>`, `java.type` jre). Pipeline: manifest→version json→bundle check (CFILE escritos inline, solo lo ausente se descarga)→libraries/logging/assetsOthers/assets→JavaResolver (saltado con `java.path`)→loader→natives→args→spawn. Tests `LaunchTest`: pipeline 3 descargas + CFILE inline + 0 checks en dir nuevo + `close(1)`; `Authenticator not found` → error, sin spawn.
- [x] (2026-11-23) **T3.12** Tests: fixtures de version JSON (1.20.5), argument builder, rules matrix (windows-x64), fabric json fixture, forge profile fixture, pipeline launcher.  *(hecho: 102 tests verdes — agregados `FabricTest`, `ForgeTest`, `ArgumentsTest`, `LaunchTest`, `NeoForgeVersionTest` sobre servidores HTTP locales; `BundleTest` ajustado (orden de `check` events no garantizado, workers paralelos). Falta: fixtures 1.8/1.16 legacy → con lanzamiento real de Fase 3)*

**Verificación Fase 3:**

- [x] (2026-11-28) **Vanilla**: lanzamiento real 1.20.5 → juego abre, `data` stream en consola, `close(0)` al salir. *(usuario: start=4361 end=4361, progressMax=853MB, data=51, close=0, BUILD SUCCESSFUL; login por flow de código del original — MSA no da device flow con el client_id oficial, ver 852fc15)*
- [ ] **Fabric**: instancia con fabric → `patch`/loader ok, juego abre. *(postergado 2026-11-28 a pedido; correr `-PdemoScenario=fabric`)*
- [ ] **Forge**: instalación de Forge real (processors ejecutan, jar íntegro) → juego abre. *(postergado 2026-11-28 a pedido; instancias remotas disponibles: `Modpack[forge 1.20.1-47.4.10]`, `Vanilla[none none]`, `Snapshot[none none]` — correr `-PdemoScenario=forge`)*
- [x] (2026-11-27) **Offline**: cuenta Mojang offline entra al juego. *(usuario: build correcto, descarga, juego inició, cierre con exit 0; sin log copiado)*
- [x] (2026-11-28) **Java auto-instalado**: con Java ausente en la máquina, el launcher descarga el runtime correcto y lanza. *(usuario: `-PdemoCleanRuntime=true` borra runtime → 2da corrida start=402 = solo runtime → `runtime/java-runtime-delta/bin/java.exe` presente, close=0, 36s; layout idéntico al original `runtime/<nombre>/bin/java.exe`)*
- [x] (2026-11-28) **Progress UI-ready**: eventos `progress/check/speed/estimated` se emiten con los mismos formatos que el original. *(usuario: check=4361 en ambas corridas, progressMax=853MB; formats verificados en `LaunchTest`/`Downloader`)*
- [x] (2026-11-28) **Mínima descarga incremental**: segunda ejecución no re-descarga lo ya verificado (hash check). *(usuario: 2da corrida vanilla start=0 end=0, check=4361, close=0, 53s)*
- [x] (2026-11-28) Comparar árbol de archivos generado contra `data/.voxelitelauncher` del original (mismas carpetas: assets/objects, libraries, versions, runtime). *(tree sobre `verify/vanilla` y `verify/java`: FALTAN `instances`/`loader` = esperado en vanilla sin loader; EXTRA `downloads/logs/resourcepacks/saves` = los crea Minecraft; `assets/objects` 3864 archivos, `assets/indexes [16.json]`, `libraries` 70, `versions [1.20.5]`, `runtime/java-runtime-delta/bin/java.exe=true`. Arreglos: `verify3` con `workingDir = rootDir` (cwd del daemon vaciaba el path relativo) y `runtime/<nombre>/bin/java.exe` en el harness)*

## Fase 4 — Shell de aplicación (UI funcional, estilo provisional)

**Objetivo**: la app completa funciona end-to-end con JavaFX; UI funcional con estilos mínimos (el port visual llega en Fase 5).

- [x] (2026-12-08) **T4.1** **Ventanas/stages**: `SplashStage` (undecorated 400x500), `MainStage` (1280x720, min 980x552, UNDECORATED, setResizable(true)), `ConsoleStage` (880x560, min 540x360). Singleton manager para las 3 (reemplaza `windows/*.js`).  *(auditado 2026-12-08: Splash UNDECORATED 400x500 (SplashWindow.java:44,73); Console UNDECORATED 880x560 min 540x360 (ConsoleWindow.java:74,135,138-139); Main 1280x720 min 980x552 (AppShell.java:143,147-148). Desviaciones documentadas: MainStage DECORATED — barra nativa + TitleBarTheme dark/light del SO (decisión 226e937/271d0a5), el frame custom 1:1 queda para Fase 5 T5.3; el "singleton manager" vive como refs splash/shell/consoleWindow/debugWindow en LauncherContext (48-51) en vez de clase dedicada — equivalente funcional)*
- [x] (2026-12-08) **T4.2** **Splash/update flow funcional**: animación, `Buscando actualizaciones...` (GitHub Releases API, versión vs app.version), `maintenanceCheck` gate, `Iniciando el launcher` → abre Main + cierra Splash. Update-available en Windows: download + `msiexec` (D-5) con progress; no disponible → mantenimiento → launcher.  *(auditado 2026-12-08: UpdateChecker GitHub Releases + semver (UpdateChecker.java:63-83,86), msiexec /i /passive /norestart /L*v con progress real + timeout 10min + cleanup (:140-159); gate config/maintenance (SplashWindow.java:140-154); "Iniciando el launcher" → Main + cierra Splash (:156-164). Nota: las opacity animations del splash las asigna el propio plan a T5.10 — no son gap de Fase 4)*
- [x] (2026-12-08) **T4.3** **Frame personalizado funcional**: header drag (region arrastrable), botones min/max/close, `Ctrl+W` cierra, `Ctrl+Shift+I` abre ventana de debug (log en vivo). Taskbar progress funcional (D-3).  *(auditado 2026-12-08: Ctrl+W (AppShell.java:160-163), Ctrl+Shift+I → DebugWindow con log en vivo (ring buffer 1000 líneas), taskbar progress real ITaskbarList3 vía JNA (TaskbarProgress.java:25-26,71-103; init AppShell.java:152). Desviación: el frame custom (dragbar + botones) NO existe — lo cubre la barra nativa DECORATED + TitleBarTheme; el 1:1 del frame lo lista el plan en Fase 5 T5.3)*
- [x] (2026-12-08) **T4.4** **Panel system funcional**: FXML + controllers `LoginPanel`, `HomePanel`, `SettingsPanel` + `Popup` component (title/content/options/exit) + `changePanel` equivalente en `AppShell`.  *(auditado 2026-12-08: paneles Java puro contra la interfaz Panel (id/build/attach), creados en AppShell.java:301-318; changePanel :345-368; Popup title/content/options/exit (Popup.java:68-91). Desviación de tecnología: sin .fxml — construcción Java pura, equivalente funcional)*
- [x] (2026-12-08) **T4.5** **Login funcional**: según `config.online` → Microsoft (device flow con popup "Iniciando sesión"), Offline (nombre + validaciones), AZauth (email/pass + A2F). `saveData` (crear cuenta en DB, seleccionar, `setInstance` por whitelist, `addAccount`, `accountSelect`, ir a Home).  *(auditado 2026-12-08: routing config.online (LauncherConfig.java:18-34); offline con literales exactos 'Su nombre debe tener mas de 3 caracteres.' / 'Su nombre no puede tener espacios.' (LoginPanel.java:369,373); AZauth email/pass + A2F (:392-451); saveData completo (:456-489). Desviación: Microsoft por WebView embebida en vez de device flow — decisión del usuario 2026-12-07 ("solo clickear el boton") + 403 "Invalid app registration" del AppID Azure en login_with_xbox; el device flow queda en core sin uso por la UI (T2.7))*
- [x] (2026-12-08) **T4.6** **Home funcional**: news list + polling 60s + signature, instance select + popup + whitelist logic, status server polling (SLP + external + tolerancia a fallos + snapshot guardado, 3s), play btn → `startGame()`, progress bar + label "Analizando archivos.../Descargando X% · Y KB/s", head skin + player name, settings btn, player-head click → Settings account tab.  *(auditado 2026-12-08: news 60s + signature (HomePanel.java:324,342,375); instance select + popup + whitelist (:505-646); status SLP+external 3s + snapshot lastGood (StatusPoller.java:193,183-190,Snapshot:51); play→startGame (:332,666); progress labels preparing/Descargando (:1050-1105); head+nombre (:302-304); settings btn + head click→tab cuenta (:327-331 + AppShell.focusAccountSettingsTab:401-408))*
- [x] (2026-12-08) **T4.7** **startGame() funcional**: `LaunchOptions` desde `configClient` (java_path, memory min/max\*1024M, screen, closeLauncher→detached, consoleMode, download_multi, timeout), console window open/meta, estado `preparing`, play btn/info box toggle display, `main-window-hide/show` según closeLauncher, `close()` resetea UI.  *(auditado 2026-12-08: startGame (HomePanel.java:666-723) + buildLaunchOptions (:736-767) — java_path, memoria (int)(min*1024)+"M" min/max, screen, detached=!"close-all", consoleMode, download_multi default 5, timeout 5min; console open+meta chips (:688-703); ticker preparing (:1082-1105); toggle play/info (showStartingUi:711); hide/show según closeLauncher (:883-919 vía AppShell.mainWindowHide/Show:642-648); close() reset (:900-919))*
- [x] (2026-12-08) **T4.8** **Settings funcional**: nav tabs (account, launcher, java, credits, save), accounts CRUD (add→Login, select+setInstance, delete+re-select), memory slider (total/free, max 80% de RAM, save min=max), java path (file chooser, validación java/javaw, reset), resolución (width/height, reset 1280x720), download_multi, consoleMode hidden/window (abre/cierra consola), Discord RP enable/disable, closeLauncher 3 opciones, credits links (open browser), `save` → Home.  *(auditado 2026-12-08: nav 5 tabs (SettingsPanel.java:160-166,354-369); accounts CRUD (:403-491); slider RAM tope 80% + commit por drag (:745-764,836-843); java path FileChooser+validación+reset (:766-815); resolución + reset 1280x720 (:516-540); download_multi (:499-506,722-725); consoleMode abrir/cerrar consola (:508-509,587-612); Discord RP enable/disable (:510-511,614-636); closeLauncher 3 opciones (:512-514,638-660); credits openExternal (:892-897); save→Home (:365-369))*
- [x] (2026-12-08) **T4.9** **Console window funcional**: layout mínimo, estado `preparing/download/verifying/running/closed/error` con colores, meta chips (instancia/versión/cuenta), append log (time/source/message), auto-scroll, copy-all, clear, close, restore de estado inicial.  *(auditado 2026-12-08: ConsoleWindow UNDECORATED 880x560 min 540x360 (ConsoleWindow.java:74,135,138-139); copy-all/clear/close (:84-102); meta chips (:111-116); append+auto-scroll (:150-159); restore del log al abrir (:143-148); estados+colores (ConsoleUi.java:29-36,175-187))*
- [x] (2026-12-08) **T4.10** **startLauncher() del launcher.js portado**: refresh de todas las cuentas al arrancar (Microsoft refresh / AZauth verify / Mojang login offline / refresh), delete-fail, `account_selected` cleanup, select saved/first, no accounts → Login.  *(auditado 2026-12-08: AppShell.java:665-831 — refresh Microsoft (:723) / verify AZauth (:726) / login+refresh Mojang (:729-733), delete por tipo no encontrado (:734-741) + delete en refresh fallido con cleanup account_selected (:750-764), re-lectura tras refresh (:785-792), selección saved/first (:794-809), sin cuentas→Login (:811-830))*
- [x] (2026-12-08) **T4.11** **Discord RPC** (D-4): cliente IPC sobre named pipe, `register(appId)`, handshake `IPC_SETPresence`, fields `details/state/largeImageKey=voxelite_launcher/startTimestamp`, `setPage/setPlayerName/setInstanceName/setEnabled/setSuspended`, auto-reconnect 15s, clear al cerrar.  *(auditado 2026-12-08 + verificado EN VIVO contra el Discord real del usuario (X1/X5, 2026-12-06/07): DiscordIpc named pipes Win32 `\\.\pipe\discord-ipc-0..10` vía JNA CreateFile/ReadFile/WriteFile (AF_UNIX del plan descartado: JDK 21 Windows no alcanza pipes Win32 — verificado), handshake {v:1,client_id}, SET_ACTIVITY op 1 con conversión al formato wire, PING→PONG, auto-reconnect 15s, cola writer único (X5), clear al cerrar (stop()); Presence largeImageKey=voxelite_launcher + startTimestamp siempre presente + setters con change-checks + setSuspended→clearActivity)*
- [x] (2026-12-08) **T4.12** **Easter egg background** funcional (0.5% easterEgg dir, dark dir, overlay gradients — Fase 5 lo hace 1:1) y `setStatus` display.  *(auditado 2026-12-08: easterEgg con Math.random() >= 0.005 → dark, si no easterEgg (AppShell.java:262-266) + manifest list.txt por carpeta (:280-297); overlay gradients (:238-250); setStatus display → StatusPoller (:621-628); recursos en app/src/main/resources/images/background/{easterEgg,dark}/)*
- [x] (2026-12-08) **T4.13** **Remoción completa de AZauth** (pedido del usuario): el launcher solo tendrá offline (Mojang) y premium oficial (Microsoft). Borrados `core/.../auth/AZauth.java` + `AZauthTest.java`, la variante `AuthOutcome.A2F` (+factory `a2f()`), `LauncherConfig.isAzauth()/azauthUrl()` (`isOffline()` = `!isMicrosoft()`; el esquema remoto NO cambia: la string URL de `online` pasa a tratarse como offline), el tab AZauth + A2F de LoginPanel (campos, handlers, `startAzauth`/`startA2f`), la rama `verify` de AppShell.startLauncher (cuentas tipo AZauth caen en "Account Type Not Found" como cualquier tipo desconocido), selectores CSS `*-AZauth*`/`.A2F*`, y refs en CoreDemo/package-info/HttpTransport/CLAUDE.md. Verificación: `gradlew build` verde (AZauthTest eliminado; resto de tests intactos).
- [x] (2026-12-08) **T4.14** **Remoción de atribuciones de terceros** (pedido del usuario): el launcher porteado es un fork con libertad de uso y las atribuciones de autoría/licencia de un tercero no corresponden al proyecto. Verificado con grep case-insensitive (incluyendo archivos ignorados): el código y los recursos NO tenían ninguna mención; el panel Créditos ya apuntaba a las redes de **SantiAgüero**. Reescritas las notas de licencia en PLAN.md (intro, contrato de compatibilidad, D-6) y README.md. El repo no tiene `LICENSE.md` (D-6: sin licencia por ahora).
- [x] (2026-12-09) **T4.15** **Consola de juego al estilo del launcher oficial** (pedido del usuario): la consola que se activa en config y abre al iniciar el juego (`ConsoleWindow`, T4.9) imita ahora la consola "game output" del launcher oficial de MC: columnas FILTRO (filtro de texto sobre mensaje/fuente), NIVELES (checkboxes `status/info/stdout/error` con contador vivo por nivel) y ACCIONES (Limpiar/Copiar todo), y líneas `hh:mm:ss.SSS (fuente) mensaje` con color por nivel y auto-scroll. Filtro y checkboxes reconstruyen la vista desde el buffer de `ConsoleUi` sin perder estado/meta; se conservan estado por fase, chips y copy/clear. La ventana de devtools (Ctrl+Shift+I, `DebugWindow`) se revierte a su forma original — espeja los logs internos del launcher, no los del juego —, así la única consola con el look oficial es la de juego. *(Posteriormente eliminada del todo en T4.16.)* CSS: `console-cols`, `console-col-head`, `console-filter`, `console-level`. Ajuste posterior del mismo día (pedido del usuario): fuera el botón Cerrar de ACCIONES — la ventana deja de ser frameless y usa la barra de título nativa de Windows (minimizar/maximizar/cerrar), y es escalable (min 540x360) con el log en `VBox.setVgrow(ALWAYS)` para que crezca con la ventana; la X nativa limpia los hooks vía `setOnHidden`, paridad con `closeWindow()`.
- [x] (2026-12-09) **T4.16** **Adiós devtools; todos los logs del launcher a la consola de juego** (pedido del usuario): eliminada la ventana de devtools (`DebugWindow`, Ctrl+Shift+I) — fuera el archivo, el campo `debugWindow` de `LauncherContext`, su creación y el atajo en `AppShell` (queda solo Ctrl+W), los hints "Revisá los logs (Ctrl+Shift+I)" reescritos para apuntar a la consola de juego y el CSS huérfano `.debug-log`. El backend (`Logger`) vuelca ahora a la consola de juego vía un sink puente registrado en el constructor de `LauncherContext`: la fuente es el nombre del logger ("Voxelite Launcher", "Discord IPC", "Minecraft") y los niveles se mapean a los checkboxes (WARN→`warn`, ERROR→`error`, LOG/INFO/DEBUG→`info`); el canal stdout/ANSI se conserva para el terminal de desarrollo. `ConsoleWindow` suma el checkbox `warn` (CSS `.console-line-warn` #ffd65f) — antes los WARN del backend no tenían contador ni filtro propio. En `HomePanel` fuera el gate `consoleEnabled`: los logs del launch y la meta/estado van SIEMPRE al buffer de `ConsoleUi` aunque `consoleMode` sea "hidden" (default del seed) — el historial es ilimitado (a diferencia del ring de 1000 líneas que descartaba lo viejo, acá nada se sobreescribe) y la ventana, al abrirse desde Ajustes, restaura todo. Verificación: `:app:compileJava` + `:core:test` + `:app:compileE2eJava` verdes.

**Verificación Fase 4 (E2E, sin pulido visual):**

> Corrido 2026-12-08: run1+run2 con todos los markers verdes (Minecraft real: phase=running -> `finalizado` -> ui-reset; persistencia `config "7"|"window"|"Vanilla"|3` = `r2-maxfiles 7`/`r2-config`). El 1er intento abortó en `maxfiles-stored`: el harness hacía `setText` y SettingsPanel V5 solo commitea con Enter/blur — fix en E2eHarness (invocar el `getOnAction()` real). Desviaciones de tooling, no del launcher: los shots 02-04/11 capturaron el frame de fase de lanzamiento (el harness corre más rápido que la latencia de PowerShell de shotwin.ps1); 06-15 no se guardaron (shotwin no halló ventana en esos instantes); `closemc` no encontró ventana 'Minecraft' en ese instante (MC ya había cerrado o aún no mostraba ventana — `game-closed`/`ui-reset` verdes de todos modos). Datos del usuario restaurados desde `voxelite-launcher.bak-20261208`.

- [x] (2026-12-08) Escenario completo: splash→config→login Microsoft→Home con news renderizadas→seleccionar instancia→JUGAR→descargas+progress visibles→MC abre→consola en window mode muestra stream→MC cierra→launcher vuelve→settings persisten.  *(E2E run1/run2 verdes: news 14 renderizadas, instancia Vanilla elegida, JUGAR -> phase=running, consola window mode (`consoleMode=window` + 05-console con stream), `finalizado` -> ui-reset, persistencia run2. Matiz: el login Microsoft no viaja en E2E (seed offline E2EPlayer; el login real con WebView embebida se verificó EN VIVO 2026-12-07), y la ventana de MC no se capturó — shotwin no la halló en ese instante — pero el proceso sí llegó a running y cerró limpio)*
- [ ] `close-launcher` oculta ventana al arrancar MC y la devuelve al cerrar; `close-all` cierra MC al cerrar launcher; `close-none` mantiene ambas.  *(pendiente: las 3 opciones no se ejercitaron en E2E; solo se observó el reset de UI al cerrar el juego. Lógica auditada T4.7 (:883-919))*
- [ ] Consola: estado cambia por fase, copy/clear/close funcionan, meta chips correctos.  *(parcial: chips correctos (05-console: Instancia—Vanilla, Versión—latest_release, Cuenta—E2EPlayer) y estados por fase vía markers; copy/clear/close no clickeó el harness. Auditados T4.9)*
- [x] (2026-12-08) Settings: cada setting persiste en `.vdb` y se lee al reiniciar.  *(E2E: download_multi=7, consoleMode=window, instance_selct=Vanilla, account_selected=3 persisten y se releen al reiniciar — run1 `config` marker == run2 `r2-config`; el resto auditado T4.8)*
- [ ] Multi-cuenta: add 2 cuentas, borrar la seleccionada → auto-select siguiente.  *(pendiente: el flujo add solo se ejercitó hasta cancel (addrow-login-visible -> addrow-cancelled); delete+auto-select no se ejercitó. CRUD auditado T4.8)*
- [ ] Discord: actividad visible en perfil Discord real (si D-4 elegido); reconexión al cerrar Discord.  *(parcial: actividad verificada EN VIVO contra el Discord real 2026-12-06/07 (T4.11 X1/X5) y el IPC conecta en ambos runs E2E (`Conectado a Discord IPC` + writes de frame); la reconexión al cerrar Discord no se ejercitó)*
- [ ] Sin cuentas al arrancar → Login; con cuentas → Home con cuenta seleccionada.  *(parcial: con cuentas -> Home con E2EPlayer seleccionado en run1 y run2 (r2-home/r2-player); sin cuentas -> Login no se ejercitó (el seed siempre deja cuentas). Lógica auditada T4.10 (:811-830))*
- [ ] Offline: sin internet, splash muestra gate de mantenimiento/error de conexión (popup con exit).  *(pendiente: no se ejercitó — el E2E requiere red para news/status)*

## Fase 5 — Port visual 1:1

**Objetivo**: la UI JavaFX es visualmente igual al original (layout, colores, tipografías, iconos, transiciones).

- [ ] **T5.1** **Design tokens**: volcar `theme.css` a tokens (Java no soporta `var()`): `app/.../theme.json` fuente de verdad; generar `base.css` JavaFX con `--background #292929`, `--color #f5f5f5`, `--background-element #424242`, `--background-transparent #2c2c2ccc`, `--shadow`, `--element-color #0dd166`, transitions cubic-bezier(1,0.46,0,1.29) ≈ `EASE` custom.
- [ ] **T5.2** **Fuentes**: `Font.loadFont` de CascadiaCode/NotoSans/Poppins/Minecraft-Bold/HelveticaNeue (converting woff2→ttf con fonttools para Icons/Social-icons); mapping `icon-*`→glyph codepoints (`\e90e` etc.) usando la fuente Icons.ttf en Label.
- [ ] **T5.3** **Ventanas & frame**: splash frameless centrado; Main con dragbar de 26px, botones `icon-minimize/maximize/close` con hover y `icon-restore-down` toggle; layout `dragbar` + `.frame` idéntico.
- [ ] **T5.4** **Background**: capas — overlays radial/linear gradients (`linear-gradient` de CSS no existe en JavaFX CSS: usar `Pane` con `Canvas`/multi `ImageView`+`LinearGradient`), `background-size: cover`, selección random `dark/` + 0.5% `easterEgg/`, backgroundColor `var(--background)`.
- [ ] **T5.5** **Popup visual**: popup-tab, title, content, color `var(--color)`/red, options OK button, background `#000000b3`/none.
- [ ] **T5.6** **Login visual**: tabs `.login-home/.login-offline` (las tabs `.login-AZauth/.login-AZauth-A2F` salen del alcance: AZauth eliminado 2026-12-08, T4.13), inputs, botones connect/cancel (clases login.css → FXML + CSS).
- [ ] **T5.7** **Home visual**: status-server card (glass gradient, border, blur ≈ JavaFX sin `backdrop-filter`: usar `blurLayer` de `Box` translucido, aproximación aceptada 1:1 "visualmente equivalente"), server icon/name/status/offline style, player-count, news blocks (header/day/month, content, author), sidebar player-head, play-instance/play-btn, instance-select icon, info-starting-game + progress-bar container, instance-popup.
- [ ] **T5.8** **Settings visual**: nav-settings (5 botones + active), `titre-tab` blocks, setting-text, boxes, slider visual (skin custom de Slider con touches left/right + line span, `value` label "X GB"), console/rpc/close button groups con `active-*` states, java path row, resolution inputs con `size-cross`, credits items con iconos social (svgs→ImageView) + arrow + handle.
- [ ] **T5.9** **Console visual**: shell, drag strip, header pill, meta chips, status indicator glow (`0 0 18px color55` → JavaFX `Glow`/`DropShadow`), log lines por nivel (`log-*` colors), toolbar icon buttons.
- [ ] **T5.10** **Transiciones & hover**: transitions 0.5s cubic-bezier en botones, opacity animations del splash, progress bar styles.
- [ ] **T5.11** **Scrollbars invisibles** (`content-scroll` width 0), `user-select: none` (labels no seleccionables), input spin buttons.
- [ ] **T5.12** **Composición visual por vista**: screenshot del original vs JavaFX, vista por vista, ajustando paddings/radiuses/sombras hasta paridad.

**Verificación Fase 5 (aceptación visual):**

- [ ] Capturas lado a lado: splash, Login, Home (con status online/offline), Settings (cada tab), Consola, Popup, Instance popup, con cuentas con head skin.
- [ ] Comparación con launcher Electron original ejecutándose en la misma máquina (misma config remota, misma cuenta).
- [ ] Fuentes y glyph icons renderizan idénticos (zoom 100%, mismo DPI).
- [ ] Frame buttons: hover states y maximize/restore toggle.
- [ ] Progress bar y labels (`Descargando 45% · 1.2 MB/s`) con la misma tipografía.
- [ ] No se ven scrollbars; textos cortos no wrappean; window min-size (980x552) sin layout roto.

## Fase 6 — Empaquetado, auto-update y distribución

**Objetivo**: MSI y EXE reproducibles, auto-update, release.

- [ ] **T6.1** Tareas Gradle `jpackageMsi`/`jpackageExe`: `--name VoxeliteLauncher`, `--icon`, `--input` (jar+libs), `--main-jar`, `--main-class`, `--java-options -Dapp.version=...`, `--type` parametrizable.
- [ ] **T6.2** Runtime jlink depurado (solo modules usados; sin JavaFX `web/swt`), verificado en app-image.
- [ ] **T6.3** **MSI specifics**: `upgrade-code` fijo + `upgrade-version` bump por release, `--win-install-dir-choice`/scope según D-2, desktop shortcut, `run-after-finish` (equivalente `runAfterFinish:true` del NSIS).
- [ ] **T6.4** **EXE specifics**: app-image en `exe` installer, mismas properties de upgrade.
- [ ] **T6.5** **Auto-update client**: GitHub Releases API, comparar `app.version`, descargar asset msi/exe, `msiexec /qb /i` + exit splash ("Finalizando..."), gate de mantenimiento en splash.
- [ ] **T6.6** Versioning: bump de versión Gradle property (equivalente a package.json version), changelog.
- [ ] **T6.7** Firmado (D-7): stub de task `signExe` (signtool) para cuando se tenga certificado.
- [ ] **T6.8** CI de release: build Win x64 + jpackage + GitHub Release (tags, `beta/alpha`=prerelease como el original), publish. Los assets ya salen renombrados `VoxeliteLauncher-win-x64.msi/.exe` desde jpackageMsi/jpackageExe (X4 resuelto 2026-12-07; el UpdateChecker filtra `.msi`+`win`; el check anónimo requiere repo público).
- [ ] **T6.9** Docs: README feature list parity + user guide (portar `docs/wiki.md` adaptado), `LICENSE.md` + créditos.

**Verificación Fase 6:**

- [ ] VM limpia de Windows (sin Java, sin VC++ redist): instala `.msi` → app arranca; instala `.exe` → app arranca.
- [ ] `msi` viejo + `msi` nuevo (upgrade code) → upgrade in-place sin desinstalar; datos `%APPDATA%\voxelite-launcher` intactos.
- [ ] Update desde v1.2.0 → release nuevo se aplica solo (splash "Actualización disponible", install, app nueva).
- [ ] Uninstall limpio (MSI); shortcuts correctos; iconos en taskbar/explorador.
- [ ] `dist` reproducido por CI sin intervención manual.
- [ ] App-image (sin instalar) también arranca.

## Fase 7 — Hardening, tests y performance

- [ ] **T7.1** Suite `core` ≥60 tests (config, db, launch args, loaders, downloader, auth fixtures).
- [ ] **T7.2** Tests de UI smoke (TestFX): popup, changePanel, settings toggles persisten.
- [ ] **T7.3** Manejo de errores: cada red/failure → popup con exit o retry, sin crashes; `uncaughtException` → log+popup (equivalente).
- [ ] **T7.4** Residencias de polling: news 60s, status 3s — cancelables, sin leaks al cerrar panel/ventana.
- [ ] **T7.5** Performance: arrancar <3s, downloads a velocidad comparable al original, memoria del launcher <150MB.
- [ ] **T7.6** Logging: log-file en `%APPDATA%/voxelite-launcher/logs` (mejora respecto al original).
- [ ] **T7.7** Casos borde: instancias 1 (oculta select), whitelist sin match, cuenta demo, sin Java, disco lleno, URL 404 de files, msi sin permisos.

**Verificación Fase 7:**

- [ ] Suite verde en CI.
- [ ] Matriz QA E2E manual completa (Fase 4 checklist + Fase 5 + Fase 6) sin fallos.
- [ ] Killers de paridad: 20 tareas cotidianas del launcher original se hacen igual de rápido en el port.

## Fase 8 — Aceptación final

- [ ] **T8.1** Paridad feature a feature contra la lista del README original (auto-update, maintenance, Microsoft, todas las versiones MC, Forge/NeoForge/Fabric/LegacyFabric/Quilt, news, Java panel, server status, Java auto-install, Discord RP, consola, multi-cuenta, settings).
- [ ] **T8.2** Paridad visual final (Fase 5 lista de firmas).
- [ ] **T8.3** Compatibilidad con installs preexistentes del launcher Electron (misma `%APPDATA%`, `.vdb` legibles, instances config remota sin cambios server-side).
- [ ] **T8.4** Documentación: README/CLAUDE.md/CHANGELOG, guide user-facing.
- [ ] **T8.5** Tag release v1.0.0 (Java port) en GitHub; binarios MSI+EXE adjuntos.

**Verificación Fase 8:**

- [ ] Checklist T8.1 marcado completo.
- [ ] Un usuario real del launcher original migra y confirma: mismas cuentas, mismas instancias, misma apariencia.
- [ ] MSI y EXE de la release descargados e instalados por un tercero.

---

## Sugerencias de optimización (ya incluidas en el plan)

1. **Eliminar IPC**: single-process → la arquitectura IPC/ventanas singleton desaparece, -30% de superficie de código.
2. **Device code OAuth** en vez de redirect+embedded browser (T2.1): menos código, sin servidor local, estándar de Minecraft Launcher.
3. **Discord IPC sin librerías** (T4.11): `UnixDomainSocketAddress` en Windows (Java 16+) sobre pipe `discords-ipc-*` — sin `discord-rpc` npm ni JNI.
4. **Modulo `core` sin JavaFX** → se puede lanzar el juego en modo CLI headless (útil para tests y para futuro `--launch-only`).
5. **jlink runtime** auto-contenido: usuarios sin Java instalado (el original también instala Java para MC, pero el launcher mismo no necesita JRE del sistema).
6. **Tests desde el día 1** (el original no tiene ninguno).
7. **Log files persistentes** (T7.6) — mejora de soporte.
8. **Obfuscation eliminada** (JS-only, valor cuestionable): jlink slimming cumple el rol de "empaquetado compacto".
9. **`easterEgg`/`intelEnabledMac`**: se portan en Fase 5 como datos de configuración, no código.

## Riesgos identificados

- **Forge processors** es la parte más frágil del original (el patch `fs.cpSync` de `home.js` existe por un bug de upstream). En Java los procesadores se ejecutan con ProcessBuilder y `java.util.zip` no sufre ese bug → riesgo bajo, pero testear múltiples versiones Forge.
- **`backdrop-filter`** de CSS no existe en JavaFX → aproximación translúcida aceptada (T5.7).
- **Taskbar progress** requiere JNA/Win32 (D-3).
- **Auto-update MSI upgrade** exige upgrade code estable y versioning estricto; los NSIS de electron-updater se auto-actualizaban solos → re-verificar en Fase 6.
- **woff2→ttf** y render de icon glyphs: riesgo de métricas levemente distintas; ajustar font-size en Fase 5.
- **Device code flow** requiere confirmación en navegador; UX levemente distinta al embedded login original (funcionalmente igual, visualmente no es parte del port 1:1 porque es flujo externo).

---

## Reglas de trabajo

- **No tocar** el repo original (`VoxeliteLauncher`) como fuente de verdad; es referencia de lectura.
- Cada fase termina con su verificación completa antes de empezar la siguiente.
- Los strings UI se copian del original en español, literal, para paridad.
- Al cerrar una tarea, marcar `[x]` con fecha; si algo se descubre tarde, agregarlo como tarea nueva.
