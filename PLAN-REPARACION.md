# PLAN-REPARACION.md — Plan de reparación/reestructuración temporal (complementa a PLAN.md, NO lo reemplaza)

> Estado: **COMPLETADO** — revisión terminada y verificada. **Batch 0 (críticos 1-4) y
> Batch 1 (majors 5-16) ejecutados 2026-12-06** con OK explícito del usuario; batch 2
> (minors 17-34) y batch 3 esperan su OK.
> Última actualización: 2026-12-06.
> **NOTA (usuario 2026-12-05): al terminar el plan, DETENERSE y dar reporte
> completo. NO iniciar las reparaciones automáticamente — el usuario dirá cuándo.**
> Propósito: registrar bugs y deficiencias encontradas al repasar toda la estructura
> (pedida explícita del usuario 2026-12-04) y servir de guía para reparar el código
> actual sin tocar el plan de fases original (PLAN.md).

## Estado de la revisión

- Baseline verificado 2026-12-04: `:core:test` verde (102 tests), `:app:compileJava` OK.
- 5 agentes de revisión lanzados en paralelo (launch engine / auth+db+config+net /
  app shell+stages / paneles UI / misceláneos+build-CI). La primera ola fue cancelada por
  un reinicio del proceso; se relanzaron. **Los 5 entregaron y TODO hallazgo fue verificado
  contra el código por el asistente principal antes de registrarse**: paneles UI (V1-V9),
  launch engine (L1-L13), auth/db/config/net (A1-A7), misceláneos+build/CI (X1-X9),
  app shell (C1-C6 + M1-M7). El reporte del agente app shell se perdió en el reinicio
  (archivo de output vacío, 3 intentos de recuperación fallidos); sus hallazgos se
  RECUPERARON re-leyendo directamente AppShell/SplashWindow/LauncherContext/DebugWindow/
  ConsoleUi (sección correspondiente más abajo).
- Verificaciones de paridad contra el original (solo lectura): `discord-rpc ipc.js` (nombre de
  pipe), `presence.js`/`rpc.js` (semántica de presencia), `Minecraft-Arguments.js` (L9/L13),
  `.github/workflows/build.yml` + `app/build.gradle` (build/CI).
- `launch.log` (mención previa del usuario) eliminado por el usuario; fuera de alcance.
- **Revisión COMPLETADA 2026-12-06.** Batch 0 (críticos 1-4) ejecutado y verificado el
  2026-12-06 (OK del usuario). Batch 1 (majors 5-16) ejecutado y verificado el
  2026-12-06 (OK del usuario); batches 2-3 esperando OK.

## Hallazgos propios (preliminares, verificados por el asistente principal)

1. **Ruidos de repo sin .gitignore**: `app/bin/`, `core/bin/` (salidas de IDE) y logs
   E2E (`e2e-orch.log`, `e2e-run1.log`, `e2e-run2.log`, `e2e-seed.log`,
   `run-manual.log`) aparecen como untracked en `git status`.
   → Agregar al `.gitignore` (bin/, *.log de e2e/run-manual) o eliminar.
2. **Índice de PLAN.md desactualizado**: la tabla de fases marca Fase 2 y Fase 3 como
   "⬜ Pendiente" pero sus secciones tienen tareas `[x]` con fechas (Fase 2: 4/6 tareas
   + 2/5 verificaciones; Fase 3: 12/12 tareas + 6/8 verificaciones). Fase 0 también
   "En progreso" por T0.8 (CI). → Corregir la tabla a "🔄 En progreso" cuando se
   retome el trabajo de fases (no bloquea esta reparación). *(HECHO 2026-12-08: tabla
   corregida al retomar el trabajo de fases — Fase 3 y Fase 4 a "🔄 En progreso";
   Fase 2 ya estaba "🔄".)*
3. **Módulo `app` sin ningún test**: 0 archivos de test; toda la validación de UI es
   E2E manual/harness. (T7.2 TestFX lo cubre a posteriori; anotar como deuda.)
4. **Coverage gaps en `core`**: sin tests de `StatusServer` (SLP), `ExternalStatus`,
   `Logger`, `DiscordIpc`, `UpdateChecker`, `TaskbarProgress`. `SmokeTest` es un
   placeholder trivial (1 assert de Gson).
5. **Estructura de fases vs reality**: Fase 4 (shell UI) está implementada en el
   árbol de trabajo pero PLAN.md la tiene toda `[ ]` — el usuario pausó el cierre de
   Fase 4 para esta revisión; no marcar nada aún. *(REANUDADO 2026-12-08: revisión
   completada — Fase 4 auditada tarea por tarea (10/12 implementadas, 3 parciales por
   desviaciones documentadas: barra nativa DECORATED, WebView en vez de device flow,
   paneles Java sin .fxml) y marcada en PLAN.md con notas; quedan pendientes las
   verificaciones E2E (tools/e2e.sh listo) y la decisión de frame custom vs barra
   nativa para Fase 5 T5.3.)*

## Hallazgos de los agentes de revisión

### Agente "paneles UI" (entregado 2026-12-05) — VERIFICADOS por el asistente principal

- **V1 [critical] LoginPanel.java:196-219 + Popup.java:75-81 — callejón sin salida en login Microsoft.**
  Verificado: `Popup.open()` siempre pone `overlay.setMouseTransparent(false)` (línea 81) y el
  overlay es el último hijo del root (`AppShell.java:156`) → cubre los paneles y bloquea todos los
  clicks; con `options=false` la fila OK queda oculta (75-76). La rama de error de
  `requestDeviceCode` (LoginPanel 202-211) re-abre el popup sin OK y muestra `loginCodeTab`
  DEBAJO del overlay. No hay handler Escape (solo Ctrl+W / Ctrl+Shift+I, AppShell 170-173).
  Este es el flujo que corre HOY: MSA bloquea el device flow con el client_id oficial
  (commit 852fc15) → el login Microsoft por UI es inutilizable.
- **V2 [major] SettingsPanel.java:313-321 — `attach()` lee/escribe la DB en el hilo FX.**
  Verificado: `ctx.readConfigClient()` directo en attach (hilo FX); `initRam` puede llamar
  `updateConfigClient` (reencrypt+write completo). El catch solo cubre `IOException`.
- **V3 [major] HomePanel.java:264-275 — `runLater` desde el hilo FX no descarga la DB.**
  Verificado: attach corre en FX; `runLater` encola otra tarea del mismo hilo →
  `readConfigClient()` (decrypt del .vdb completo) corre igualmente en el hilo FX al arrancar.
- **V4 [major] SettingsPanel.java:675-695 — slider de memoria commitea el .vdb entero en cada tick.**
  Verificado: listener de `valueProperty()` dispara `ctx.exec{readConfigClient+updateConfigClient}`
  por cada cambio de valor (cada píxel del drag). El original commitea una vez por drag
  (`slider.on('change')` solo en onStop/mouseup). Tormenta de I/O + carrera last-writer-wins.
- **V5 [minor] SettingsPanel.java:476-505 — inputs de texto escriben config en cada tecla**
  (el original usa evento `change` = blur/Enter). Commitea estados intermedios inválidos.
- **V6 [minor] SettingsPanel.java:534-538 — default screen_size "1280"/"720" vs 1920x1080
  del original** (`settings.js:267-270`). El reset sí matchea. Desviación de paridad sobre dato
  compartido (internamente consistente porque el seed siembra 1280/720).
- **V7 [minor] LoginPanel.java:318-321 — `startA2f` castea `Failure` sin rama `A2F`** →
  ClassCastException en hilo worker si el server re-challengea 2FA; el popup sin OK queda colgado.
  `startAzauth` sí maneja A2F antes (289-294).
- **V8 [minor] LoginPanel.java:363-370 — `firstNonWhitelist` acepta `whitelistActive == null`;
  el original exige `== false`** (`home.js:330,347`). Más robusto pero semánticamente distinto.
- **V9 [minor] HomePanel.java:638-639 — `intOrNull(launcherConfig,"download_multi")` evaluado 2 veces.**

Watch-list del agente — verificación 2026-12-06 (asistente principal):

- **news sin backoff — VERIFICADO** (HomePanel 299-326): `getNews` catcheado → `failed=true` →
  re-render "Error." cada 60s mientras el servidor siga caído (la firma "" se setea igual en
  318 pero la comparación se salta por `!failed`). No es crash, pero es ruido de UI permanente.
  Bonus: el task nunca se cancela (no hay path de detach → `scheduleFixed` corre para siempre).
- **`scheduleFixed` descarta el Future — VERIFICADO** (LauncherContext 133-135): único caller es
  `news()` (HomePanel 278). `news()` catchea todo internamente → riesgo de supresión de
  `scheduleAtFixedRate` (muere en silencio para siempre si algún día lanza unchecked) hoy no se
  materializa, pero la API no permite cancelación ni propagación de errores.
- **`consoleEnabled`/`keepLauncherVisible` no volatile — VERIFICADO, riesgo bajo en la práctica**
  (HomePanel 78-79): escritos en `launcher-worker` (589-590), leídos en `minecraft-stdout`
  (775/780) y FX. Funciona porque la escritura precede a `out.start()` en la misma cadena de
  hilos (Thread.start() da happens-before), pero es frágil: cualquier reordenamiento lo rompe.
  → hacerlos `volatile` (costo cero).
- **`Popup.open()` bloquea mouse incluso con `background=false` — VERIFICADO** (Popup.java:81):
  ya cubierto por V1 (es la causa raíz del callejón de login Microsoft).
- **call-sites `shell.setStatus`/`addAccount`/`accountSelect` desde worker — RESUELTO
  (2026-12-06, re-lectura de AppShell)**: LoginPanel.saveData los llama directo desde `ctx.exec`.
  AppShell SÍ envuelve en `runLater` las operaciones sobre `accountsList` (accountSelect
  534-540), pero NO las escrituras de status/presence: `setStatusTarget`/`setStatus` (644-679) y
  `presence.setPage`/`setPlayerName` (392, 550) corren en el hilo del llamador → ver M1/M3 en la
  sección app shell.
- **`download_multi` string vs int — paridad noted**: el input persiste string (como settings.js:310)
  y el reset int (settings.js:317). No es bug del port; es paridad del bug del original.
- **HomePanel 434 `instancesSelect` resetea `instance_selct` si el nombre guardado no existe —
  SIN VERIFICAR** (el original solo chequea falsy, home.js:328). Menor; queda anotado.

Deuda estructural reportada: `startGame()` ~250 líneas (HomePanel 583-835); helpers
`obj/str/intOrNull/doubleOrNull` duplicados en los 3 paneles; `initResolution` dead code.

### Agente "core/launch engine" (entregado 2026-12-06) — VERIFICADOS por el asistente principal

- **L1 [major] Errores de loader perdidos → install "feliz" con jars faltantes.**
  Verificado: el `LoaderListener` anónimo de `Launch.java:239-259` sóbrescribe
  extract/progress/check/patch; `error` queda no-op (`LoaderListener.java:22-23`).
  `ForgeFamily.java:355-364`: si una lib no tiene URL, `listener.error("Library ... not found")`
  + `continue` — el evento se pierde. Igual `FabricFamily.java:143-160` (error del Downloader
  no-op en libs de Fabric/Quilt) y `ForgePatcher.java:154,158`. El original abortaba el install
  (emit('error') sin listener lanza). Impacto: se lanza el juego con libs faltantes →
  crash runtime sin mensaje de loader.
- **L2 [major] Excepciones con `getMessage()==null` se tratan como éxito → la versión modded
  lanza como vanilla.** Verificado: `LoaderInstaller.java:60-62` `catch → InstallRes(null,
  e.getMessage())` (puede ser null); `Launch.java:262` solo chequea `res.error() != null` →
  con error==null y json==null el flujo continúa sin loader. Cadena confirmada:
  `FabricFamily.java:107-109` (catch externo SIN fallback — el interno 103-106 sí tiene
  `fetchErrorFallback()`) → `JsonRes(null,null)` → `LoaderInstaller.java:139-140` `j.has("id")`
  NPE → `InstallRes(null,null)`. `ForgePatcher.java:157-160` `lastError = e.getMessage()`
  (null) → `patch()` devuelve null → éxito. Además `Launch.java:61/168` pueden emitir
  `error(null)` → popup "null".
- **L3 [major] `close` se emite antes de drenar stdout/stderr.** Verificado: `Launch.java:98-103`
  `waitFor()` → `close(code)` sin `join()` de los threads `minecraft-stdout/stderr` (98-101)
  que siguen emitiendo `data` (133-135). El original cerraba los streams antes de `close`.
  `ForgePatcher.java:151-160`: igual (`waitFor` antes de que termine `forge-patcher-output`).
  Impacto: la UI recibe `close` (re-muestra launcher / taskbarReset) antes que las últimas
  líneas de consola; `data` fuera de orden o tras el cierre.
- **L4 [major] `downloadFile` con timeout fijo 15 s.** Verificado: `Downloader.java:86`
  `.timeout(Duration.ofSeconds(15))` hardcodeado, ignora `options.timeout` (5 min). Lo usan
  `JavaResolver.java:175` (zip Zulu ~200 MB), installer de Forge y de NeoForge. El original
  usaba fetch sin timeout. Impacto: TTFB > 15 s en mirrors lentos → falla la instalación del
  JRE/Forge con error críptico.
- **L5 [major] Sin relay de progreso en el fallback Zulu (~200 MB sin feedback).** Verificado:
  `Launch.java:175` `new JavaResolver(options, getter, new Downloader())` — Downloader con
  listener no-op; `JavaResolver.java:175` `downloadFile` emite `progress` al no-op. El original
  relayeaba (Minecraft-Java.js:198-200 → Launch.js:137-142). El propio javadoc de `Launch.java:27-28`
  lo documenta como gap. Impacto: la descarga del runtime Java corre sin progress/speed.
- **L6 [major] `speed`/`estimated` emitidos desde el thread del timer SIN sincronizar.**
  Verificado: `Downloader.java:140-152` el task del timer invoca `listener.speed/estimated`
  directo, fuera de los `synchronized emit*` (212-230); `:207-208` `shutdownNow()` no espera el
  tick en curso → un `speed` tardío puede emitirse después del `progress` final forzado. El
  original (JS single-thread) serializaba todo. Impacto: race sobre el estado compartido del
  listener (HomePanel se defiende con CopyOnWriteArrayList pero tiene campos plain race-y).
- **L7 [minor] `writeVersionJson` traga todas las excepciones, incluida la copia del jar vanilla;
  el comentario miente.** Verificado: `LoaderInstaller.java:150-165` catch-all (162-164) con
  comentario "mkdirSync/cpSync del original no aborta" — el original SÍ propaga (verificado por
  el agente contra forge.js/index.js). Impacto: versión modded sin `<id>.jar` se lanza igual →
  crash sin causa visible.
- **L8 [minor] `Bundle.java:116` — `awaitTermination(10, MINUTES)` con el boolean ignorado.**
  Verificado: si expira/hay interrupt, `checkBundle` retorna mientras los workers siguen
  mutando `toDownload` (105/108) → pool fuga + ConcurrentModification. El original esperaba
  sin límite (Promise.all).
- **L9 [major] Dedupe por basename del classpath descarta jars legítimos (regresión).**
  Verificado directamente contra el original (`Minecraft-Arguments.js:345-352`): `uniquePaths`
  guarda rutas COMPLETAS y se compara contra `fileName` → la comparación nunca matchea → el
  chequeo es no-op y conserva todas las entradas. El port (`Arguments.java:384-391`) implementa
  dedupe REAL por basename → si dos libs de distintos grupos comparten filename, elimina una →
  ClassNotFoundException/NoSuchMethodError en runtime. Regresión introducida por "arreglar" un
  chequeo muerto.
- **L10 [minor] `Arguments.java:122-125` — sustitución de placeholders con `!= null` en vez del
  truthy del original.** Con `user_properties` vacío el port pasa arg vacío; el original dejaba
  el literal `${user_properties}`. Divergencia no documentada.
- **L11 [minor] CFILE escribe el JSON/índice raw en vez de re-serializarlo compacto.**
  `Libraries.java:105-107` + `Assets.java:55-56` guardan `json.raw`/`dataText`; el original
  re-serializa con `JSON.stringify` compacto. Bytes distintos en datos compartidos (los lee el
  launcher Electron). (+ Gson HTML-escaping en `writeVersionJson` — watch-list.)
- **L12 [minor] `Arguments.java:178-192` — bloque darwin `-Xdock:icon` en try/catch noop; el
  original aborta el launch si falta el asset index.** Divergencia benigna (más robusto).
- **L13 [minor] `Arguments.java:395-397` — `mainClass` cae a `versionJson.mainClass` cuando
  `loaderJson` no trae `mainClass`; el original devuelve `undefined`.** Verificado contra
  `Minecraft-Arguments.js:358`. El port es más robusto; divergencia en edge raro.

Watch-list del agente (sin verificar a fondo): `close(exitCode)` vs `close('Minecraft closed')`
(intencional, documentado); `detached` ignorado en ProcessBuilder (el juego muere si muere el
launcher); quirk `Files.readString(bin)` de macOS reproducido fielmente; AtomicLong de progreso
a nivel de instancia (frágil si se reutiliza el Downloader); timeout fijo 10 s en libs de loader
(paridad con default del original pero corto); constructor `Launch(LaunchListener)` de 1 arg usa
`Http::get` 15 s (HomePanel lo evita); threads daemon de stdout pueden perder últimas líneas si
la JVM sale; ZipUtil SÍ tiene protección zip-slip (mejora sobre el original).

Deuda estructural (launch engine): **el modelo de errores es inconsistente** — la misma clase de
fallo se maneja de tres formas (Result sellados con campo `error`, excepciones lanzadas,
`listener.error()` como efecto secundario) y el manejo de mensajes null es irregular en las tres
vías. Raíz causal de L1/L2/L7. Recomendación: unificar a un único canal de error (mensaje
nunca-null) y que `listener.error` sea sólo notificación. Menores: `downloadGame` ~142 líneas
(método-dios); duplicación de `Downloader.Listener` no-op en ForgeFamily/FabricFamily/NeoForge.

### Agente "core auth/db/config/net" (entregado 2026-12-06) — VERIFICADOS por el asistente principal

- **A1 [major] `VdbDatabase` sin sincronización: read-modify-write concurrente → pérdida de datos.**
  Verificado: no hay un solo `synchronized`/lock en `VdbDatabase.java`; `createData` (:80-96),
  `updateData` (:121-130), `deleteData` (:137-148) hacen loadTable → modificar → saveTable
  completo (writeString NO atómico, :73-77). `LauncherContext.java:37` comparte UNA instancia
  (`db = VdbDatabase.forUserData()`) y `:59` usa `newCachedThreadPool` (paralelismo real).
  Escritores concurrentes confirmados: worker de `startLauncher` en AppShell (auth de red de
  varios segundos, después escribe) vs `LoginPanel.java:329-332` (`createData` en `ctx.exec`)
  vs SettingsPanel (deleteData). Impacto: ids duplicados; cuenta borrada "revive" cuando un
  worker escribe su snapshot viejo; lectura a mitad de escritura → archivo truncado → decrypt
  null → `[]` → un updateData posterior PERSISTE la tabla vaciada (pérdida total de cuentas).
  El original Electron era un solo hilo de JS. Arreglo: sincronizar operaciones públicas +
  escritura atómica (temp + ATOMIC_MOVE).
- **A2 [major] Microsoft: errores XBL/XSTS en forma de OBJETO crashan y se reportan como "network".**
  Verificado: `Microsoft.java:219,236,249-250,261-262,299-300` — `get("error").getAsString()`
  lanza `UnsupportedOperationException` si el endpoint devuelve `{"error":{code,message}}`
  (forma real de varios fallos XBL/XSTS) → lo atrapa el catch global `:322-324` →
  `AuthError.network(e.getMessage())` (mensaje suele ser null → log "null"). El original usaba
  truthy check y aceptaba cualquier forma, conservando errorType y refresh_token. Test sólo
  cubre la forma string (`MicrosoftAuthTest.java:130`). Impacto: login fallido real se muestra
  como error de red genérico; se pierde refresh_token → sin auto-recuperación.
- **A3 [major] `LauncherConfig.clientId` sin `@SerializedName("client_id")` → el contrato remoto
  nunca se lee.** Verificado: `LauncherConfig.java:11` sin anotación (mientras `maintenanceMessage`
  :14 y `dataDirectory` :16 sí la tienen). Gson mapea por nombre de campo → `client_id` del JSON
  no matchea `clientId` → queda null. Hoy enmascarado: el config.json en vivo NO incluye
  `client_id` (verificado con curl por el agente) y `Microsoft.java:52` cae a DEFAULT_CLIENT_ID.
  En cuanto el servidor agregue `client_id` (está en el contrato), el port lo ignora
  silenciosamente → errores MSA sin síntoma hasta que falle el login.
- **A4 [minor] `Http.java` javadoc obsoleto + InterruptedException se traga el flag.** Verificado
  (estado actual del archivo): el javadoc dice "devuelve null" pero el código lanza
  `HttpException`; `ExternalStatus.java:75` `bytes != null` es chequeo muerto; los catches
  `:41-43,:58-60` no restauran el flag de InterruptedException (a diferencia de
  `JdkHttpTransport.java:51-54` que sí).
- **A5 [minor] RemoteConfig: error de parseo de config.json se confunde con error de conexión.**
  Verificado: `RemoteConfig.java:65-69` cualquier fallo de parseo → `ConfigException.connection("parse")`
  → "No se puedo conectar con el servidor". El original distinguía SyntaxError (mensaje real) de
  no-200. Además no-200 se codifica "HTTP nnn" en vez del statusText.
- **A6 [minor] Microsoft.java:267 — item de mcstore sin `name` tira NPE y aborta la cadena.**
  Verificado: `item.getAsJsonObject().get("name").getAsString()` → NPE si falta `name` →
  catch global → "network". El original comparaba `item.name === "game_minecraft"` (undefined-safe).
- **A7 [minor] Microsoft.java:315-316 — `expires_in` ausente tira NPE y falla el login entero.**
  Verificado. El original guardaba NaN→descartado y el login COMPLETABa con expiry desconocido
  (el gate de refresh hace refresh completo la próxima vez).

Watch-list del agente (sin verificar a fondo): gate de refresh `expires - 7200` (quirk del
original en ms, paridad exacta — NO corregir sin decidir); timeouts fijos 15 s en Http
(divergencia deliberada y razonable); `getInstanceList` solo acepta 200 vs `response.ok` del
original; `isAzauth()` acepta cualquier string (el original exigía regex; string basura →
excepción unchecked de URI escapa del `catch (IOException)` de AppShell → worker muerto en
silencio con popup abierto); `readAllData` con `json_data` corrupto → JsonSyntaxException
unchecked escapa los `catch (IOException)` de los callers; `Mojang.apiUrl` mutable no-volatile;
AZauth "ok" sin campos → NPE → "network"; `pollDeviceCode`: cualquier excepción transitoria es
terminal (dead code hoy: device flow bloqueado con el client_id oficial); cross-process: si el
launcher Electron sigue abierto puede leer el `.vdb` a mitad de escritura.

Verificado SIN hallazgo por el agente: cripto .vdb compatible byte-a-byte con `database.js`
(IV fresco por encrypt, AES/CBC/PKCS5, key SHA256("VoxeliteLauncher"), `iv_hex:cipher_hex`);
paridad de auth completa (gate de refresh, Meta null-skip, REQ_GSON.serializeNulls, Mojang
offline, LegacyMigration); NO hay fuga de tokens a logs (`AuthError.raw` conserva payloads pero
ningún caller lo loguea); `"Erreur"` en LoginPanel:320 es paridad fiel de login.js:195.

Deuda estructural (auth/db/net): tres `HttpClient` estáticos con pools propios (Http,
JdkHttpTransport, UpdateChecker) → consolidar; `new Gson()` por llamada en VdbDatabase (:75/:90/
:125) vs GSON estático del resto; `AuthOutcome` sealed es buena decisión pero
`AppShell.java:1067-1068` puede loguear "null"; faltan tests: forma-objeto de error XBL,
`client_id` mapeado, concurrencia de VdbDatabase.

### Agente "app shell + stages" (reporte perdido en el reinicio) — hallazgos RECUPERADOS y
### VERIFICADOS por el asistente principal re-leyendo el código (2026-12-06)

- **C1 [critical] Falta `Platform.setImplicitExit(false)` → la JVM muere al esconder la última
  ventana.** Verificado: grep `setImplicitExit` no matchea en TODO el repo. `mainWindowHide()`
  (AppShell 966-968) solo hace `stage.hide()`; con `consoleMode="hidden"` (default del seed,
  LauncherContext 95) la ventana de consola nunca se muestra → al esconder el main stage (path
  gatillado por la lógica consoleEnabled/keepLauncherVisible de HomePanel 775-780) JavaFX queda
  sin ventanas "showing" → idle(implicitExit) → `stop()` → termina la JVM. Impacto: al lanzar el
  juego con consola oculta el launcher pierde control — sin consola, sin evento `close`, sin
  taskbarReset, sin poder relanzar. Los paths explícitos (close button 218, Ctrl+W 173-176) sí
  hacen `System.exit(0)` a propósito. Arreglo: `Platform.setImplicitExit(false)` al arrancar +
  auditar quién llama `mainWindowHide` y qué debe pasar después.
- **C2 [critical] `startLauncher()` corre en hilo worker con accesos JSON sin guarda + popup
  dead-end.** Verificado: init() lo invoca dentro del bloque `ctx.exec` (179-190, hilo worker);
  `LauncherContext.exec` (121-123) NO tiene catch → cualquier RuntimeException mata al worker en
  silencio (stderr invisible en producción jpackage). Dentro: `:1006` `account.get("ID").getAsInt()`,
  `:1015` `account.getAsJsonObject("meta").get("type").getAsString()`, `:1096`
  `accounts.get(0).get("ID").getAsInt()` — sin chequear null/missing/JsonNull. Además abre
  `popupOpen("Iniciando sesión",…,false,false,false)` (1018-1020): overlay que bloquea el mouse
  SIN fila OK (mismo dead-end que V1). Combinado: un campo JSON ausente → worker muerto + popup
  que no se puede cerrar (no hay Escape) → launcher inutilizable hasta matarlo desde el taskbar.
  Arreglo: guards + popup con salida + catch en `exec` (log visible).
- **C3 [major] SplashWindow cierra el launcher si falla la actualización.** Verificado (además
  reportado por DOS agentes de forma independiente): SplashWindow 107-115 `try {
  UpdateChecker.downloadAndInstall } catch (Exception) { log }` y DESPUÉS 117-118 `setBar(1.0);
  System.exit(0)` incondicional. Viola el contrato no-fatal del propio UpdateChecker (javadoc
  28-29: "nunca cierra el launcher") y difiere del original: electron-updater solo hacía
  `quitAndInstall` cuando la update YA estaba descargada; ante fallo de descarga seguía arrancando.
  Impacto: red inestable / GitHub 403 / msiexec roto con update pendiente → el launcher se CIERRA
  en vez de abrir. Arreglo: en catch → continuar el arranque (log o popup no bloqueante);
  exit(0) solo tras instalar exitosamente.
- **C4 [major] Las muestras del status local (SLP) nunca se guardan → el estado del servidor
  depende 100% de mcstatus.io.** Verificado por grep + lectura: `pollCycle` (693-756) crea
  `pingSamples`/`successful` LOCALES (698-699) y les agrega (722/724) pero NUNCA los asigna a los
  campos final de la sesión `s.pingSamples`/`s.successfulSamples` (121-122); `refreshUI` (758-808)
  lee los campos de sesión (760, 765-766) y el fallback de ícono local (776-781) → siempre vacíos.
  Consecuencias: la mediana de ping local es siempre null; `currentLocalPlayers` siempre null;
  `hasEvidenceOfLife` (793-796) solo puede dispararse con `s.external` → si mcstatus.io está caído
  o rate-limited, el servidor se muestra OFFLINE aunque el SLP directo funcione; el loop SLP de
  hasta 2 intentos por ciclo (cada 3 s) es trabajo muerto salvo por `s.external`.
- **C5 [minor] DebugWindow: el sink de Logger se agrega una vez y jamás se remueve.** Verificado:
  build() 65-75 con flag `sinkAdded`; toggle() (32-43) solo hide/show. Cada `Logger.emit` →
  `ctx.runLater` → append a Label SIN límite (crecimiento de memoria en sesiones largas) + spam de
  la cola FX aunque la ventana esté oculta.
- **C6 [minor] ConsoleUi no es thread-safe.** Verificado: `meta` es `LinkedHashMap` (33) mutado
  desde workers vía `state()` (57-63) y leído desde FX (`metaValue` 108-110, `meta()` 100-102) —
  sin sincronización (entradas perdidas/corruptas); los hooks `logHook/stateHook/clearHook`
  (36-38) no son volatile, se setean desde FX (76-80) mientras workers hacen check-then-act
  (45-46, 64-65, 71-72) contra `clearHooks()` (82-86) → race de NPE (doble lectura del campo) +
  falta de visibilidad entre hilos. (`entries` CopyOnWriteArrayList 32 y `phase/label` volatile
  34-35 sí están bien.)

Minors propios recuperados de la re-lectura (verificados por el asistente principal):

- **M1 [minor] Estado del polling de status no es thread-safe (AppShell).** `statusGuard`/
  `statusToken` (96-97) no volatile; `++statusToken` (659) no atómico y llamado desde FX (paneles)
  y workers; `isCurrent` (688-691) lo lee en workers → un lost-update puede dejar dos sesiones con
  el MISMO token "current" (doble polling cada 3 s + fights de UI), y `statusGuard` sin volatile
  puede no ser visto por el worker (status de la instancia vieja pisa al nuevo).
- **M2 [minor] `createPanels` (350-367) sin try/catch.** Si un `build()` de panel lanza, `ui()`
  (1166-1186) espera el latch 15 s y devuelve null → `panelRoots` vacío → ventana en BLANCO sin
  error visible (y el bloque `ctx.exec` de init muere en silencio — mismo patrón que C2).
- **M3 [minor] Llamadas a Presence desde el hilo del llamador sin sincronizar.** `changePanel` →
  `ctx.presence.setPage(...)` (392) y `accountSelect` → `setPlayerName(...)` (550) corren en el
  hilo del caller (FX o worker); `Presence`/`DiscordIpc` no tienen sincronización interna →
  riesgo de entrelazado de frames en `send()` concurrente (ver X1).
- **M4 [minor] El overlay de fondo (Canvas) solo escucha `widthProperty` (281).** Un resize que
  cambia solo la altura deja el gradiente/skin estirado (stale) hasta el próximo cambio de width.
- **M5 [minor] `headTexture` (606-612) catchea solo IOException.** `SkinHead` puede lanzar NPE
  (42: `ImageIO.read` devuelve null con bytes no-imagen) e `IllegalArgumentException` (32:
  `Base64.getDecoder().decode` con base64 inválido) — ambas RuntimeException escapan → matan al
  worker `ctx.exec` en silencio (esclarea de X6).
- **M6 [estructural] Harness E2E en el sourceset MAIN.** AppShell 1145-1452 (Robot + markers,
  gateado por `-Dapp.e2e`) y `tools/E2eSeed.java`/`tools/E2eDump.java` viven en
  `app/src/main/java` (verificado por Glob) → se empaquetan en el jar de producción. Deberían
  estar en un sourceset de test o excluirse del jar.
- **M7 [nota] Salidas duras sin cleanup.** Close button (218) y Ctrl+W (173-176) hacen
  `System.exit(0)` sin `Platform.exit`/hooks: el taskbar progress queda en estado stale en Windows
  y `DiscordIpc.stop()` no corre. Bajo impacto (el original también sale "hard") pero anotar.

Deuda estructural (app shell): AppShell.java 1452 líneas (shell + status polling + paneles + E2E)
— extraer StatusSession/polling a clase propia y el harness E2E fuera del sourceset main;
`LauncherContext.exec` sin manejo de excepciones es el amplificador silencioso de C2/M2/M5 →
agregar catch+log centralizado (una línea de arreglo con el mayor radio de impacto de todo el plan).

### Agente "misceláneos + build/CI" (entregado 2026-12-06) — VERIFICADOS por el asistente principal

- **X1 [critical] DiscordIpc no puede conectarse nunca en Windows (typo + transporte equivocado).**
  Verificado contra el original (`node_modules/discord-rpc/src/transports/ipc.js:18`):
  `DiscordIpc.java:84` usa `UnixDomainSocketAddress.of("\\\\.\\pipe\\discords-ipc-" + i)` —
  (a) typo `discords-ipc-` (el real es `discord-ipc-`); (b) prefijo `\\.\pipe\` en vez de
  `\\?\pipe\`; (c) AF_UNIX de Java en Windows no alcanza named pipes Win32 arbitrarios (probe
  empírico del agente, consistente con el comportamiento conocido del JDK). Además: :87-92 traga
  las excepciones por pipe; :64-66 catch vacío SIN log (el original rpc.js:70/77 loguea warn);
  :57-59 `connected=true` antes de completar el handshake (race); escanea ids 0-15 vs el rango
  0-10 del original (ipc.js:29); `stop()` no interrumpe el sleep de retry (72-73); :162-163
  heurísticas INVALID_CLIENT_ID/NOT_AUTHORIZED/NOT_ACTIVE que no se parecen a los payloads reales
  de Discord (watch-list). Net effect: Rich Presence muerte EN SILENCIO siempre. Arreglo:
  transporte real de named pipes (JNA `CreateFileW` sobre `\\?\pipe\discord-ipc-N`, ids 0-10) o
  validar primero si AF_UNIX con el nombre correcto funciona (barato); logs en cada fallo;
  `send()` sincronizado.
- **X2 [major] TaskbarProgress usa COM fabricado → la feature está 100% muerta en Windows.**
  Verificado contra el SDK de Windows: :22-23 los GUIDs son inventados (reales: CLSID_TaskbarList
  `56FDF344-FD6D-11d0-958A-006097C9A090`, IID_ITaskbarList3 `ea1afb91-9e28-4b86-90e9-9e9f8a5eefaf`);
  :72 invoca slot 11 y :91 slot 12 (vtable real de ITaskbarList3: 9=SetProgressValue,
  10=SetProgressState; 11/12 son RegisterTab/UnregisterTab); :25 `TPF_INDETERMINATE=4` en realidad
  es TBPF_ERROR (indeterminado = 0x1). Cadena: CoCreateInstance falla (GUID falso) → obj null →
  `ready=false` → todo no-op silencioso. Menor: :42 `CoInitializeEx(null, 2)` — el comentario dice
  MULTITHREADED pero 2=APARTMENTTHREADED (el comentario miente; STA sí es lo correcto para
  ITaskbarList3). Arreglo: GUIDs/slots/flags reales + verificar con la taskbar viva.
- **X3 [major] = C3** (SplashWindow sale incondicionalmente si falla la update). Dos agentes lo
  reportaron de forma independiente; un solo arreglo (ítem 6 de la lista).
- **X4 [minor] UpdateChecker.downloadAndInstall: msiexec mal lanzado.** Verificado :122-124:
  `cmd /c msiexec /i <dest> /passive …` con path SIN comillas — el wrapper cmd re-parsea en
  codepage OEM y `%TEMP%` contiene `ü` (SantiAgüero) → path roto; `waitFor()` sin timeout; el
  .msi y el .log temporal nunca se borran. :88-89 el filtro de asset `contains("win")` + `.msi` es
  más laxo que el original (`includes('win32')`) → podría elegir un MSI no-win32. Arreglo:
  ProcessBuilder directo a msiexec (args separados, sin cmd), timeout en waitFor, cleanup en
  finally, filtro `win32`.
- **X5 [minor] Logger: output doble y swap de sinks no atómico.** Verificado: :21-23 sink estático
  plain + :75 println ANSI INCONDICIONAL → antes de que la UI reemplace el sink cada mensaje se
  imprime DOS veces (plain + ANSI), y después de reemplazado :75 sigue imprimiendo para siempre
  (ruido permanente en consola/producción). :38-48 `setSink/setSinks` hacen clear+add en dos pasos
  sobre la COW list → un `emit` concurrente puede ver la lista vacía → mensajes perdidos. Arreglo:
  un solo canal de salida + swap atómico (reemplazar la referencia, no clear+add).
- **X6 [minor] SkinHead lanza RuntimeExceptions no declaradas.** Verificado: :34 `ImageIO.read`
  devuelve null con bytes corruptos/no-imagen → :42 `src.getWidth()` NPE (el método solo declara
  IOException); :32 `Base64.getDecoder().decode` lanza IllegalArgumentException con base64
  inválido. El caller directo (AppShell.headTexture) solo catchea IOException (M5) → escapan al
  worker. Arreglo: null-check + manejo de base64 inválido.
- **X7 [minor] StatusServer: allocation sin límite y excepciones no-IOException.** Verificado:
  :52-53 `new byte[readVarint(in)]` con length controlado por el servidor remoto — negativo por
  overflow del shift (:133 `<< (count*7)`) → NegativeArraySizeException; gigante →
  OutOfMemoryError; :72 `json.get("favicon").getAsString()` → UnsupportedOperationException si
  `"favicon": null` (JsonNull); :60-62 `readNBytes` truncado → JsonSyntaxException; :75-77 solo
  convierte SocketTimeoutException a IOException. Hoy contenido por el `catch (Exception)` de
  pollCycle (AppShell 711/729) pero cualquier otro caller muere. :124-158 dos `readVarint`
  duplicados con tipos de excepción distintos. Arreglo: cap de length, favicon null-safe,
  unificar readVarint.
- **X8 [minor] Presence: divergencias semánticas vs el original.** Verificado 2026-12-06 contra
  `src/assets/js/utils/presence.js` + `rpc.js`: (a) `describePage` matchea case-sensitive
  (Java 93-104) pero el original baja a minúsculas antes de comparar (presence.js:25); (b) el
  original inicializa `startTimestamp` al cargar el módulo (:12) y SIEMPRE lo manda (:58) — Java
  arranca en 0 y solo lo manda si > 0 (129-131) → en un arranque sin setPage/setEnabled no hay
  elapsed timer; (c) `setPlayerName(null)`/`setInstanceName(null)` en el original CLEAN el campo y
  pushean (:64-76) — Java ignora null (55-61); (d) los setters del original tienen change-check
  (`if (next === enabled) return` etc.) — Java `setPage` resetea `startTimestamp` y pushea en CADA
  llamada aunque la página no cambie (el timer de Discord se reinicia al re-elegir la misma
  página). Neutro: `resetPresence` del original nunca se llama (verificado por grep) → su omisión
  en Java es inocua; el kill-switch `DISABLE_DISCORD_RPC` SÍ está portado (DiscordIpc:40 ≈
  rpc.js:16/46) y `APPLICATION_ID` respeta la env var (DiscordIpc:21 ≈ rpc.js:8).
- **X9 [minor] tools/e2e.sh:100 — `taskkill //F //IM java.exe` mata TODO java.exe de la máquina**
  (daemon de Gradle, IDE, otros proyectos). Debería matar por PID del proceso del run.
- **Estructural build/CI (verificado):** `app/build.gradle:30` `iconPath` es ruta RELATIVA
  ('app/src/main/resources/images/icon.ico') — frágil según el CWD del daemon (el proyecto ya
  sufrió exactamente este trap: commit e339373 "workingDir=rootDir"); el `--input` de jpackage
  (build.gradle:111) copia app.jar+core.jar+runtimeClasspath completo (estándar, pero crece con
  las deps); CI (`.github/workflows/build.yml`) corre `build` + `jpackageAppImage` pero NUNCA
  `jpackageMsi`/`jpackageExe` — el artefacto de release REAL (MSI, cf. memory
  update-check-port-scheme) no se construye ni prueba en CI (requiere WiX 3.14).

## Lista de reparación (ORDENADA — ejecutar solo con OK explícito del usuario)

Convenciones: cada ítem cita su hallazgo (V/L/A/C/M/X) con archivo:línea. ⚠ = toca datos
compartidos con el launcher Electron (`.vdb`, config remoto, CFILE) → byte-compat a revisar.
Después de cada batch: `GRADLE_USER_HOME=C:/gradle_home ./gradlew :core:test :app:compileJava`
(baseline verde 2026-12-04: 102 tests + compilar). E2E/screenshot solo si el usuario lo pide.

### Batch 0 — críticos (rompen el app hoy) — ✅ EJECUTADO 2026-12-06

Verificación del batch: `:core:test` verde (102 tests, `--rerun`) + `:app:compileJava` OK;
X1 verificado EN VIVO con harness (PresenceHarness) contra el Discord real del usuario:
`Conectado a Discord IPC (pipe discord-ipc-0)` + handshake + SET_ACTIVITY sin errores.

1. **C1** ✅ 2026-12-06 — `Platform.setImplicitExit(false)` al arrancar (LauncherApp/AppShell.init) + auditar
   callers de `mainWindowHide` (AppShell 966-968). Verify: lanzar con `consoleMode=hidden`,
   esconder el main stage → la JVM sigue viva y se puede relanzar.
   → Hecho en `LauncherApp.start()`; auditados los 3 callers de hide/show (HomePanel:776
   hide al lanzar partida, :789/:813 show al cerrar/error) y `ConsoleWindow.closeWindow`
   (hide) — todos quedan cubiertos por el flag. Verify GUI pendiente (a pedido del usuario).
2. **V1 + popup de C2** ✅ 2026-12-06 — Popup.open (75-81): no bloquear el mouse cuando `background=false`
   (overlay `mouseTransparent(true)`) o garantizar siempre una salida (fila OK visible u
   handler Escape). Verify: el flow de login Microsoft (hoy bloqueado por MSA, commit 852fc15)
   muestra el código Y se puede cancelar sin queda colgado.
   → `overlay.setMouseTransparent(!(background || options))`: click-through solo en popups
   transparentes SIN botones (los de progreso "Iniciando sesión"); si se pidiera fondo
   modal sin options se fuerza la fila OK (dead-end imposible). Matriz de call sites
   verificada: todos los `background=true` vienen con `options=true` (sin regressions).
3. **C2** ✅ 2026-12-06 — guards en startLauncher (AppShell 1006, 1015, 1096: null/JsonNull/missing → popup con
   error y salida, nunca dead-end) + `LauncherContext.exec` (121-123) con try/catch centralizado
   (log visible). Este catch además amortigua M2/M5/X6 de golpe.
   → Guards: ID (intOrNull→log+skip), meta.type (instanceof+strSafe→log+skip), `meta.online`
   (boolOrNull, calculado una vez), cast a Success (instanceof→log+skip, sin borrar la cuenta
   = paridad offline), preselección :1096 (intOrNull→log+skip). Accounts corruptas → popup
   resumen con OK DESPUÉS de llegar al panel final (`popupSkipped`). `exec` ahora envuelve en
   try/catch(Throwable) → stack trace al log + popup de error (si el shell ya existe).
4. **X1** ✅ 2026-12-06 — DiscordIpc: nombre real `\\?\pipe\discord-ipc-N`, ids 0-10; probar primero AF_UNIX con
   el nombre correcto (barato); si no, JNA `CreateFileW`; logs en cada fallo (nada de catch
   vacío); `send()` sincronizado; `stop()` interrumpe el sleep. Verify: con Discord abierto, la
   presencia aparece — o el log dice exactamente por qué no.
   → AF_UNIX probado en vivo y DESCARTADO (JDK 21 Windows no alcanza named pipes: connect
   refused contra el pipe real existente); transporte JNA `CreateFile`/`ReadFile`/`WriteFile`
   contra `\\.\pipe\discord-ipc-0..10` (forma canónica verificada con probe; el plan cita
   `\\?\pipe\`, mismo pipe). Typo `discords-ipc-` corregido. `connected` solo tras handshake;
   logs con throttle 60 s del mensaje repetido ("¿Discord está abierto?"); errores Win32
   mapeados a texto; `send()` sincronizado; `stop()` interrumpe el sleep (ReadFile bloqueado
   no es interrumpible desde Java — daemon + cierre de pipe al exit, documentado).
   Verify EN VIVO: harness con Discord abierto → conectado + presencia enviada sin errores.
5. **X5** ✅ 2026-12-06 — `send()` de DiscordIpc NO puede bloquear el hilo FX (bug de la propia
   implementación X1, hallado al probar el launcher en vivo). `WriteFile` síncrono contra una
   pipe que Discord dejó de consumir se bloquea indefinidamente; con `send()` escribiendo inline
   bajo `sendLock`, el hilo FX que llamaba `setActivity()` quedaba BLOCKED → ventana principal
   "no responde" con solo el fondo (thread dump PID 14524: FX BLOCKED en `DiscordIpc.send:193`
   detrás de `launcher-worker` #50 LOCKED en `WriteFile` nativo; un segundo worker también).
   → Fix: `send()` solo encola el frame en `writeQueue` (LinkedBlockingQueue cap. 32, overflow →
   log+drop, nunca bloquea); hilo único `discord-ipc-writer` consume la cola y escribe; watchdog
   `discord-ipc-watchdog` (cada 2 s) aplica `CancelIoEx(handle, null)` si una escritura (writer o
   handshake) lleva >10 s colgada → aborta WriteFile Y el ReadFile pendiente → reconexión limpia
   (reintenta cada 10 s mientras siga colgada). `CancelIoEx` sin binding en jna-platform 5.14 →
   interface `Kernel32Ext` propia (public: el proxy JNA vive en jdk.proxyN). Cola se vacía en
   cada reconexión (onReady reenvía la presencia). El handshake sigue escribiendo inline desde el
   loop thread (serializado por construcción: `connected=false` hasta terminar).
   Verify: `:app:compileJava` OK + PresenceHarness EN VIVO contra el Discord real (conectar →
   handshake → push por cola → stop, sin errores) + launcher relanzado para prueba del usuario.
   2026-12-07 (REGRESIÓN del watchdog, reportada por el usuario tras este fix: la presencia
   aparecía unos segundos y desaparecía, ciclos de ~25 s en el log): el `CancelIoEx` se
   ELIMINÓ. Probe en vivo (DiscordProbe, pipe real de Discord, modos 1/2): el `WriteFile`
   síncrono de esta pipe solo completa cuando el server consume el frame — se midieron
   writes de 282/310 B colgados ~11.4 s que después retornaban OK CON todos los bytes (una
   cancelación real habría retornado err=995); o sea el watchdog cancelaba una escritura que
   iba a completarse sola y, de paso, abortaba el `ReadFile` pendiente de readLoop (err 995 →
   "Discord cerró el pipe" autoinfligido) → desconexión → Discord LIMPIA la actividad al
   desconectarse → la presencia desaparecía → reconexión 15 s → ciclo. El stall es transitorio
   y del lado del server (conexión fresca: WriteFile OK en 0 ms); pre-X5 el mismo stall
   congelaba al hilo FX (el bug REAL de X5) pero nunca mataba la conexión — de ahí que
   "funcionaba normal" hasta el plan de reparación.
   → Fix: el writer asíncrono se QUEDA (es el fix FX de X5); escritura lenta >10 s se loguea
   PASIVAMENTE ("la conexión sigue viva", `SLOW_WRITE_LOG_MS`), sin cancelación; una pipe
   muerta de verdad se detecta sola (ReadFile/WriteFile fallan err 109/232 → reconexión).
   Paridad discord-rpc agregada: PING (op 3) → PONG (op 4, eco del payload) inline en readLoop
   (`transports/ipc.js:122-123`; inline porque es keep-alive y no debe encolar detrás de un
   activity write colgado) + overload `buildFrame(int, byte[])`. `setActivity` convierte el
   input camelCase al formato WIRE del protocolo (`client.js:470-531`): startTimestamp/
   endTimestamp → `timestamps.start/end` (segundos, pass-through), large/smallImageKey/Text →
   `assets.large_image/large_text/small_image/small_text`, `instance:false` siempre; campos
   ausentes se omiten — sin esta conversión Discord ignoraba la imagen y el elapsed timer
   (camelCase son campos de ENTRADA del library). `clearActivity` OMITE el campo `activity`
   (`client.js:539-543` no lo manda; antes iba `JsonNull`). Presence.java SIN cambios de
   payload (ya era paridad exacta rpc.js/presence.js); solo javadoc (la conversión wire vive
   en DiscordIpc).
   Verify: `:core:test --rerun` 142/142 (0 fallos) + `:app:compileJava` + `:app:e2eClasses`
   verdes; DiscordProbe mode 3 (arquitectura fix: sin watchdog, PONG, payload wire, fase 2
   encola por la cola en la MISMA conexión) 100 s contra el Discord real → conexión viva
   todo el runtime, cero ciclos de teardown (el síntoma ya no puede ocurrir). El server puede
   no consumir el activity write por períodos largos (consumo event-driven del lado de
   Discord, igual que de cuando corría el original): el writer pende sin efecto en FX ni en
   la conexión y los frames fluyen en orden cuando el server consume. Pendiente: verify EN
   VIVO con el launcher del usuario (presencia visible y persistente).
6. **L14** ✅ 2026-12-06 — Lanzar Forge 1.20.1-47.4.10 (Modpack 1.4.0) falla con popup que solo
   dice "JsonNull" (hallado probando el launcher en vivo; segunda copia de la trampa `path: null`,
   la primera ya estaba corregida en `ForgeFamily.extractUniversalJar` con el helper `strOrNull`).
   El install_profile.json del installer (formato viejo: `extractProfile` devuelve el profile
   entero como `install`) trae `"path": null` de top-level; el original usa truthiness
   (`patcher.js:95` `profile.path || (universalLib?.name ?? '')`), pero en Java `has("path")` es
   true aunque sea JsonNull y `getAsString()` lanza `UnsupportedOperationException("JsonNull")` en
   la rama BINPATCH de `ForgePatcher.setArgument` (arg `--apply {BINPATCH}` del processor
   `binarypatcher`) → crashea ANTES de spawnear el patcher. Evidencia: processors 3-8 sí dejaron
   salida en disco (16:30-16:31), falta el PATCHED → el crash es el processor 9; popup "plano"
   (los archivos de juego estaban cacheados, no hubo eventos download-start → `lastDownloadEntry`
   null → el popup no muestra Archivo/URL).
   → `setArgument` reusa `ForgeFamily.strOrNull` (pasó a package-private) y cae al fallback de la
   coord universal → `...-universal-clientdata.lzma` (verificado contra los artifacts en disco).
   Test de regresión `setArgumentBinpatchPathNullUsaUniversal`. No hace falta limpiar datos: el
   próximo JUGAR → `check()`=false → el patcher re-ejecuta (processors 3-8 idempotentes) → el 9
   con el arg correcto → genera el PATCHED y el launch sigue.
   Verify: `:core:test` verde (ForgeTest 11/11 + suite completa) + launcher relanzado (PID 16688)
   para que el usuario reintente JUGAR.

### Batch 1 — majors (pérdida de datos / comportamiento incorrecto) — ✅ EJECUTADO 2026-12-06

Verificación del batch: `:core:test --rerun` verde (117 tests, 23 clases) + `:app:compileJava` OK
(2026-12-06). X2 queda su verify EN VIVO (progreso visible en la taskbar durante descarga real) —
a pedido del usuario; el módulo app no tiene infraestructura de tests.

5. **A1** ⚠ ✅ 2026-12-06 — VdbDatabase: sincronizar createData/updateData/deleteData (lock por instancia) +
   escritura atómica (temp + ATOMIC_MOVE) en saveTable (73-77). Verify: test de concurrencia
   (2 threads escribiendo) + el launcher Electron sigue leyendo el .vdb.
   → 9be846e. LauncherContext comparte UNA instancia con el pool de workers: load-modify-save
   perdía writes y duplicaba ids. CRUD sincronizado con lock por instancia; saveTable atómica
   (temp + ATOMIC_MOVE — ningún lector concurrente ve el archivo truncado). Test: 2 threads × 40
   create+update (ids únicos, 0 writes perdidos) + sin temporales huérfanos. Esquema .vdb sin
   cambios: el launcher Electron sigue leyendo el archivo igual.
6. **C3/X3** ✅ 2026-12-06 — SplashWindow (107-118): en catch de downloadAndInstall → CONTINUAR el arranque
   (log o popup no bloqueante); `System.exit(0)` solo si la instalación arrancó bien.
   → ed2bdf4. catch → log + CONTINUAR el arranque; `System.exit(0)` solo con flag `installed`.
   Red inestable, GitHub 403 o msiexec roto ya no cierran el launcher (antes salía por el catch).
7. **C4** ✅ 2026-12-06 — StatusSession: asignar las muestras locales a los campos de sesión (o pasarlas a
   refreshUI como parámetro) → restaurar mediana de ping local, players locales y fallback de
   ícono (AppShell 776-781). Verify: con mcstatus.io bloqueado, el SLP directo mantiene online.
   → 015da0f. Los campos de sesión vuelven a ser las listas del ciclo actual (semántica del
   original utils.js:340-341) con CopyOnWriteArrayList (fetch externo y loop SLP corren en
   paralelo). Con mcstatus.io caído el SLP directo sostiene el estado online; mediana de ping y
   players locales recuperan su fuente.
8. **L1 + L2** ✅ 2026-12-06 — unificar el modelo de errores del launch engine (raíz causal de L1/L2/L7):
   `listener.error` deja de ser no-op (LoaderListener 22-23) o los loaders abortan el install;
   mensaje de error NUNCA null (LoaderInstaller 60-62/139-141, ForgePatcher 157-160,
   FabricFamily 107-109, Launch 61/168 → fallback "Error desconocido"). Verify: loader roto a
   propósito → install falla con mensaje y el juego NO lanza vanilla en su lugar.
   → 9cc0f35. En el original `emit('error')` sin listener LANZA → el install aborta (el port lo
   tragaba en silencio y seguía hasta lanzar vanilla). ForgeTest assertion la semántica errónea
   (corregida a la del original); todo error de loader pasa por Utils.errMsg con fallback
   'Error desconocido'; InstallRes (null,null) → abort. Verify test: loaderRotoNoLanzaVanillaEmiteMensaje.
9. **L9** ✅ 2026-12-06 — Arguments 384-391: volver a la semántica del original (comparar rutas COMPLETAS,
   `Minecraft-Arguments.js:345-352` → el dedupe es no-op) o eliminarlo. Verify: dos libs con
   mismo basename de distintos grupos sobreviven en el classpath.
   → 7df5463. El dedupe comparaba basename contra rutas completas (nunca matcheaba → no-op como
   el original, pero el port además descartaba libs legítimas). Corregido a comparación de rutas
   COMPLETAS: solo colapsan paths idénticos; mismo basename de distintos grupos sobreviven.
10. **L3** ✅ 2026-12-06 — Launch 98-103 y ForgePatcher 151-160: `join()` de los threads stdout/stderr antes
    de emitir `close`.
    → 3fa00f0. join() de stdout/stderr antes de emitir `close` en Launch (semántica Node 'exit'
    vs 'close') y del hilo del patcher antes de retornar lastError en ForgePatcher: las últimas
    líneas de log ya no se pierden cuando el proceso termina.
11. **L4** ✅ 2026-12-06 — Downloader 86: usar `options.timeout` (5 min) en vez del hardcode 15 s.
    → 492e2e8. downloadFile recibe el timeout del caller; LoaderContext gana componente timeout
    (options.timeout, 5 min desde HomePanel) para los installers de Forge/NeoForge; el JavaResolver
    pasa options.timeout directo. El hardcode 15 s reventaba el JRE Zulu (~200 MB) y los installers
    en mirrors lentos.
12. **L5** ✅ 2026-12-06 — Launch 175: relay de progress del JavaResolver al listener real (patrón
    `Minecraft-Java.js:198-200` → `Launch.js:137-142` del original).
    → 1122498. El Downloader del JavaResolver recibe un listener que relayea progress al listener
    real del launch engine (patrón del original); antes la descarga del JRE Zulu (~200 MB) corría
    sin ningún feedback en la UI. Test con zip real: fallbackZuluDescargaRuntimeRelayendoProgress.
13. **L6** ✅ 2026-12-06 — Downloader 140-152: emitir speed/estimated dentro del mismo lock que progress;
    ordering de `shutdownNow()` (207-208).
    → 1d275ce. El tick del timer (speed/estimated) se emite enteramente bajo el lock de los emit*
    (en JS single-thread el orden estaba serializado); shutdown ordenado — shutdown() +
    awaitTermination(2s) en vez de shutdownNow(): ningún speed/estimated tardío llega después del
    progress final. Test determinista latch-based (verificado rojo antes del fix).
14. **A2** ✅ 2026-12-06 — Microsoft 219/236/249-250/261-262/299-300: aceptar error en forma OBJETO
    ({code,message}), conservar errorType/refresh_token; test con ambas formas.
    → 85b28a2. Helper `errorText` (string → tal cual; objeto → message, fallback code, si no
    toString) aplicado en los 10 sitios get("error") de Microsoft.java — el plan cita 5 pero el
    mismo crash (getAsString sobre objeto → catch global → 'network' con mensaje null) estaba en
    todos. Tests: forma string, objeto {code,message}, objeto sin message (cae al code) y XSTS
    objeto; errorType y refresh_token conservados en las cuatro.
15. **A3** ⚠(contrato remoto) ✅ 2026-12-06 — LauncherConfig 11: `@SerializedName("client_id")`.
    → 74f519e. Review de byte-compat hecho ANTES del cambio: dirección de solo lectura
    (LauncherConfig nunca se serializa — el config remoto solo se deserializa con fromJson); el
    esquema en el wire no cambia (el original Electron lee this.config.client_id); con `client_id`
    ausente (config en vivo de hoy) → null = mismo comportamiento (Microsoft cae a
    DEFAULT_CLIENT_ID). LauncherConfigTest (2 tests) documenta ambas direcciones.
16. **X2** ✅ 2026-12-06 — TaskbarProgress: GUIDs reales, slots 9/10, flags TBPF (0x1 indeterminado / 0x4
    error), corregir comentario de CoInitializeEx. Verify: progreso visible en la taskbar durante
    una descarga real.
    → 4b8d895. GUIDs reales del SDK (CLSID 56FDF344-FD6D-…, IID_ITaskbarList3 EA1AFB91-…): los
    inventados hacían fallar CoCreateInstance → obj null → ready=false → la feature entera era
    no-op silencioso. Vtable slots 9=SetProgressValue / 10=SetProgressState (11/12 son
    RegisterTab/UnregisterTab — se llamaba a esos). TBPF_NOPROGRESS=0 / TBPF_INDETERMINATE=0x1 /
    TBPF_ERROR=0x4 (el viejo TPF_INDETERMINATE=4 era en realidad TBPF_ERROR). Comentario
    CoInitializeEx corregido: 2 = COINIT_APARTMENTTHREADED (STA, correcto para ITaskbarList3; el
    comentario decía MTA). Verify EN VIVO pendiente — a pedido del usuario.

### Batch 2 — minors — ✅ EJECUTADO 2026-12-07

Verificación del batch: `:core:test --rerun` verde (127 tests, 0 fallos) + `:app:compileJava` OK
(2026-12-07). Pendientes de decisión/verify del usuario: naming de los release assets en X4
(filtro `win32` vs defaults de jpackage y del original Electron) — resuelto 2026-12-07, ver ítem
19 — y verify EN VIVO de X2/M3. El módulo app sigue sin infraestructura de tests (hallazgo #3;
queda para T7.2 TestFX).

17. **V2/V3/V4/V5** ✅ 2026-12-07 — SettingsPanel: I/O de DB fuera del hilo FX (attach 313-321); quitar el
    runLater muerto de HomePanel 264-275; slider de RAM commitea una vez por drag (`onChange`,
    como el original); inputs de texto commitean en blur/Enter (no por tecla).
    → d2b50d4. I/O de DB de SettingsPanel movido fuera del hilo FX (attach), runLater muerto de
    HomePanel eliminado, slider de RAM commitea una vez por drag (onChange, paridad del original)
    y los inputs de texto commitean en blur/Enter en vez de por tecla.
18. **V7** ✅ 2026-12-07 — LoginPanel 318-321: rama A2F en startA2f (como startAzauth 289-294).
    → 7958ad0. Rama A2F en startA2f (paridad con startAzauth): el server re-challengeando 2FA
    durante el envío del código ya no lanza ClassCastException en el worker — se cierra el popup y
    se queda en la tab A2F para reintentar. Literal `Erreur` verificado contra el original
    (login.js:195).
19. **X4** ✅ 2026-12-07 — UpdateChecker 122-124: ProcessBuilder directo a msiexec (sin `cmd /c`), timeout en
    waitFor, cleanup de temp en finally; filtro `win32` (88-89).
    → 31011ea. msiexec vía ProcessBuilder directo (sin `cmd /c`: el wrapper OEM corrompía el `ü`
    de %TEMP%), waitFor con timeout y cleanup del temp en finally; el filtro de release assets
    exige `win32` en el nombre. ⚠ DECISIÓN del usuario pendiente: el MSI default de jpackage
    (`VoxeliteLauncher-1.0.msi`) y el asset del original Electron (`VoxeliteLauncher-win-x64.exe`)
    no matchean el filtro — hay que decidir el naming de los assets de release.
    RESUELTO 2026-12-07 (decisión usuario): el canal de auto-update sigue en .msi per-user
    silent — el switch a .exe se descartó (el bundle eleva por UAC en cada update: verificación
    Phase 0, 75edc22; además `downloadAndInstall` no chequea exit code → un UAC declinado saldría
    como "actualizado"); el .exe queda como instalador manual/primera vez. Naming de release
    `VoxeliteLauncher-win-x64.msi/.exe` (convención electron-builder del original
    `${productName}-${os}-${arch}`; rename post-build en runJpackage — jpackage no emite nombres
    custom; CI sube por glob, intacto). Filtro → `contains("win")` y javadoc corregido: el
    'win32' anterior no tenía paridad — el original nunca filtró assets en Windows
    (electron-updater; getLatestReleaseForOS es solo mac/linux). Bloqueo aparte RESUELTO
    2026-12-07: el repo se hizo público (verificado anónimo: api.github.com repo 200
    `private:false`, visibility public). Sin releases todavía (workflow de release = T6.8) →
    404 = "sin actualización" no-fatal hasta el primer release con `VoxeliteLauncher-win-x64.msi`.
    → 5fcb359. Verificado: :core:test --rerun 142/142 (0 fallos) + :app:compileJava +
    :app:e2eClasses verdes; jpackageMsi+jpackageExe emiten VoxeliteLauncher-win-x64.msi (55MB) /
    .exe (56MB); re-run con el artefacto borrado → regenera renombrado (idempotente).
20. **X5** ✅ 2026-12-07 — Logger: un solo canal de salida + swap atómico de sinks (38-48).
    → f01c352. Un solo canal de salida (la consola ANSI es el sink por defecto; sin println
    incondicional ni sink plain estático en paralelo) + swap atómico de sinks con listas
    inmutables.
21. **X6 + M5** ✅ 2026-12-07 — SkinHead: null-check post-`ImageIO.read` + manejar base64 inválido; headTexture
    (AppShell 606-612) catchea Exception (defensa en profundidad; el ítem 3 ya la amortigua).
    → 017299a. Base64 inválido y bytes no-imagen salen como IOException declarada (antes se
    filtraba IllegalArgumentException de Base64.getDecoder / IOException sin mensaje de
    ImageIO.read); headTexture catchea Exception como defensa en profundidad.
22. **X7** ✅ 2026-12-07 — StatusServer: cap de length del varint, favicon null-safe, unificar readVarint.
    → 1ddc871. Cap de longitud de packet/JSON (MAX_PAYLOAD 2^21-1, límite VarInt del protocolo
    MC: antes un length negativo por overflow se interpretaba como EOF/loop), favicon null-safe y
    lectura de VarInt unificada en un solo helper.
23. **X8** ✅ 2026-12-07 — Presence: lowercase en describePage; startTimestamp inicializado al cargar la clase y
    siempre presente; null limpia nombre/instancia; change-checks en setters.
    → cd7d675. Paridad semántica con presence.js: describePage compara en minúsculas
    (Locale.ROOT; el label muestra la página original), startTimestamp se inicializa al cargar la
    clase y siempre está presente, null limpia nombre/instancia y los setters tienen
    change-checks (no se emite actividad idéntica).
24. **M1** ✅ 2026-12-07 — AppShell: `statusToken`/`statusGuard` → volatile + incremento atómico (AtomicInteger).
    → f95d24d. statusToken pasa a AtomicInteger (incrementAndGet en vez de `++statusToken`, que no
    era atómico y se llamaba desde FX y desde workers) y statusGuard a volatile — un status
    tardío ya no puede pisar a uno nuevo.
25. **M2** ✅ 2026-12-07 — createPanels (350-367): try/catch → error visible en vez de ventana en blanco.
    → bf23a7d. createPanels con try/catch(Throwable): un build() de panel que lanzaba moría en el
    hilo FX (solo stderr) dejando la ventana en blanco; ahora se muestra el error en la UI.
26. **M3** ✅ 2026-12-07 — llamadas a presence (392, 550) vía runLater o DiscordIpc sincronizado (ítem 4).
    → 328f0ee. Presence sincronizado internamente: setters, push y onReady (handleReady) van
    synchronized bajo el mismo lock; las llamadas de la UI van vía runLater — ya no hay carrera
    FX↔worker sobre el estado de la presencia.
27. **M4** ✅ 2026-12-07 — overlay Canvas: escuchar `heightProperty` también (281).
    → cac3f8a. El overlay de fondo del Canvas escucha heightProperty además de widthProperty; un
    resize que cambiaba solo la altura dejaba el canvas estirado.
28. **C5** ✅ 2026-12-07 — DebugWindow: remover el sink al ocultar/cerrar (o ring-buffer + flag de visibilidad).
    → 7b062a8. Ring buffer acotado (1000 líneas) + flag de visibilidad: el sink de Logger se
    registra una vez (constructor) y nunca se remueve (Logger es estático, no tiene removeSink),
    pero con la ventana oculta los logs solo entran al Deque (sin runLater ni Labels — antes cada
    emit generaba un Label sin límite); al mostrar se vuelca el buffer como fuente de verdad; el
    timestamp se formatea en el emit, no en el procesado FX.
29. **C6** ✅ 2026-12-07 — ConsoleUi: `meta` → ConcurrentHashMap (o sincronizado); hooks → volatile.
    → fbcda7f. meta pasa a ConcurrentHashMap (LinkedHashMap mutado desde workers vía state() y
    leído desde FX sin sincronización; los consumers usan claves fijas, el orden no importa) y los
    hooks a volatile con snapshot local — el check-then-act contra clearHooks() podía leer null en
    la segunda lectura (NPE).
30. **X9** ✅ 2026-12-07 — e2e.sh:100: taskkill por PID, no por imagen.
    → 20d3080. El cleanup final descubre los PIDs de las JVM del run filtrando Win32_Process por
    command line (main class LauncherApp — la app es fork-eada por el daemon de Gradle, el `$!`
    de gradlew no es su ancestro) y mata solo esos; antes `taskkill //F //IM java.exe` mataba TODO
    java.exe de la máquina (daemon de Gradle, IDE, otros proyectos).
31. **V6** ⚠ ✅ 2026-12-07 — DECISIÓN del usuario: defaults screen_size 1920x1080 (original
    `settings.js:267-270`) vs 1280/720 del port (SettingsPanel 534-538). Es dato de seed, no
    esquema; el seed actual siembra 1280/720.
    → d1d09c4. Decisión del usuario: "1920x1080 (paridad)". El fallback de screen_size cuando
    falta en el config remoto pasa a 1920/1080 (settings.js:267-270); el seed (LauncherContext)
    y el reset de SettingsPanel siguen en 1280/720.
32. **V8** ✅ 2026-12-07 — firstNonWhitelist (LoginPanel 363-370): exigir `whitelistActive == false` (paridad
    `home.js:330,347`).
    → 9b55cd5. Se exige `whitelistActive == false` explícito (Boolean.FALSE.equals) en vez de
    `!Boolean.TRUE.equals` que también aceptaba null — el original usa `== false` (null/undefined
    no matchean). El método es compartido por LoginPanel, HomePanel (2 sitios) y SettingsPanel:
    los cuatro flujos de fallback quedan alineados.
33. **L7/L8/L10/L11/L12/L13** ✅ 2026-12-07 — menores del launch engine según el detalle de arriba. ⚠ L11
    (CFILE re-serializar compacto) toca bytes que lee el launcher Electron → mismo JSON
    semántico, pero verificar que Electron siga parseando igual.
    → ab4e3df. L7: writeVersionJson ya no traga errores (throws IOException — el original SÍ
    propaga mkdirSync/cpSync en forge.js/index.js; antes la versión modded quedaba sin
    <id>.jar/json y el launch crasheaba sin causa visible). L8: checkBundle espera la terminación
    real del pool (`while !awaitTermination`, paridad Promise.all; antes el boolean se ignoraba →
    pool leak + ConcurrentModification) con shutdownNow + re-interrupt en InterruptedException.
    L10: sustitución de placeholders solo con valor no-vacío (paridad del loop truthy
    `if (placeholderMap[arg])` de Minecraft-Arguments.js:88-99). L11: CFILE re-serializado
    compacto sin escape HTML (Utils.COMPACT = disableHtmlEscaping sobre JsonParser.parseString del
    raw/dataText — paridad con JSON.stringify(data)/JSON.stringify(this.json), preserva campos
    desconocidos y orden de claves; Libraries conserva el fallback al modelo tipado si raw==null).
    ⚠ Verificado: mismo JSON semántico (AssetsTest/LibrariesTest actualizados a equivalencia
    parseada + compactitud; cualquier parser JSON — incluido el de Electron — lee lo mismo).
    L12/L13: documentadas como divergencias benignas intencionales (comment-only, el plan las
    etiqueta "divergencia benigna/más robusto"): el port no aborta el launch por index de assets
    ausente ni por loaderJson sin mainClass — alinearse con el original empeoraría el port.
34. **Repo hygiene** ✅ 2026-12-07 — `.gitignore`: `bin/`, logs e2e/run-manual (hallazgo propio #1); índice de
    PLAN.md (#2) cuando se retomen las fases.
    → 378f59f. `bin/` y `*.log` ya estaban cubiertos desde 25f6c07 (verificado con git
    check-ignore); se agregó `e2e-shots/` (screenshots generados por tools/e2e.sh vía shotwin.ps1,
    nunca se commitean). El índice de PLAN.md (hallazgo #2) queda diferido según el propio plan:
    "cuando se retome el trabajo de fases (no bloquea esta reparación)".

### Batch 3 — deuda estructural (no bloquea; orden sugerido) — ✅ EJECUTADO 2026-12-07

Verificación del batch: `:core:test --rerun` verde (142 tests, 0 fallos) + `:app:compileJava` +
`:app:e2eClasses` OK (2026-12-07). Pendientes de decisión/verify del usuario (carry-over de Batch 2):
naming de los release assets en X4 (filtro `win32` vs defaults de jpackage y del original Electron)
— resuelto 2026-12-07, ver ítem 19 — y verify EN VIVO de X2/M3. El módulo app sigue sin
infraestructura de tests (hallazgo #3; queda para T7.2 TestFX — DiscordIpc/UpdateChecker/
TaskbarProgress de #4 dependen de eso); el índice de PLAN.md (hallazgo #2) queda diferido según el
propio plan.

35. **M6** ✅ 2026-12-07 — mover E2eSeed/E2eDump/harness E2E fuera del sourceset main (o excluir del jar).
    → 12460b7. Nuevo sourceset `e2e` (app/src/e2e/java): E2eSeed/E2eDump git-mv + E2eHarness
    extraído de AppShell (runE2e/e2eRun1/e2eRun2/robot/clickFX/shotWin/panelVisible/storedLauncher/
    storedAcc, bodies verbatim, acceso package-private al shell); AppShell conserva solo e2eMarker/
    ui() y carga el harness por reflexión cuando -Dapp.e2e está seteada (en producción la property
    nunca se setea; sin clases e2e loguea y continúa). build.gradle: sourceSets.e2e (classpath
    main.output) + check dependsOn e2eClasses (CI atrapa errores de compilación del harness) +
    e2eSeed/e2eDump classpath += e2e.output + run -PappE2e += e2e.output. Verificado:
    :app:e2eClasses/:app:compileJava/:core:test verdes; app.jar SIN entradas E2e*/tools (77 files).
36. ✅ 2026-12-07 — build.gradle: `iconPath` absoluto (`rootDir`) — el trap ya ocurrió una vez (e339373); CI: job
    opcional con WiX para `jpackageMsi`/`jpackageExe` (el artefacto de release real no se prueba
    en CI).
    → 787e7d6. iconPath ABSOLUTO vía rootDir en app/build.gradle (jpackage resolvía --icon contra
    el CWD del daemon Gradle); jlinkRuntime con module-path SOLO de jars JavaFX (jlink 21.0.11+
    rechaza automatic modules: core/app/gson/jna no son modulares y viajan en el --input de
    jpackage); runJpackage idempotente (forceDelete del artefacto previo del mismo tipo —
    jpackage no sobreescribe destino y el .exe del app-image es READ-ONLY); CI: job opcional
    build-windows-msi-exe (workflow_dispatch) con WiX 3.14 desde binarios pinneados del release
    oficial — el artefacto de release real ya se prueba en CI. Verificado LOCAL: jpackageAppImage
    x2 (idempotente, imagen completa exe+app+runtime 95M), jpackageMsi (55MB) y jpackageExe (56MB)
    con WiX 3.14 local en PATH.
37. ✅ 2026-12-07 — LauncherContext: `newCachedThreadPool` (59) → pool acotado nombrado; consolidar los 3
    HttpClient estáticos (Http/JdkHttpTransport/UpdateChecker); `new Gson()` por llamada en
    VdbDatabase → GSON estático.
    → 7cb5eb2. Pool acotado: newFixedThreadPool(16) + namedDaemonFactory con contador (threads
    "launcher-worker-N" / "launcher-scheduler-N", daemon — antes cada ráfaga disparaba threads
    ilimitados y TODOS se llamaban igual, indistinguibles en un dump); exec() sigue fire-and-forget
    (nada espera resultado de un worker → sin deadlock por anidamiento con pool acotado); el
    scheduler ya estaba acotado (2), solo se le mejora el nombre. HttpClient consolidado: los 3
    estáticos idénticos (connectTimeout 10s + followRedirects NORMAL) son ahora UNA instancia vía
    Http.client() (thread-safe, se comparte por diseño); Downloader queda fuera (client de
    instancia con config propia). VdbDatabase: new Gson() por llamada (path caliente del .vdb,
    serializaciones bajo lock) → GSON estático. Verificado: :core:test 127/127 + :app:compileJava
    + :app:e2eClasses verdes.
38. ✅ 2026-12-07 — Extraer de AppShell (1452 líneas): StatusSession+polling a clase propia; helpers
    obj/str/intOrNull/doubleOrNull duplicados en los 3 paneles → utilidad común; `startGame()`
    ~250 líneas (HomePanel 583-835) → descomponer; `initResolution` dead code.
    → bfa2bf2. StatusPoller (clase nueva, package ui) con setStatus/setStatusTarget/pollCycle/
    refreshUI/choose*/apply* + Snapshot/StatusSession + los 5 refs UI, bodies verbatim (misma
    semántica M1/C4); AppShell queda con 3 delegates finos (firma pública intacta — los llama
    HomePanel cross-package) y el estado write-only currentSession desaparece; JsonUtil (panels)
    dedup de obj/ensureObj/str/intOrNull/longOrNull/doubleOrNull×2 con bodies verbatim (call sites
    intactos vía import estático; las 2 variantes de doubleOrNull conviven — resolución por aridad);
    startGame() ~250→~50 líneas: resetDownloadProgress/buildLaunchOptions(6 params)/
    showStartingUi/newLaunchListener(closeLauncher) bodies verbatim dedenteados; initResolution
    dead code fuera de SettingsPanel. AppShell 1272→912 líneas. Verificado: :core:test 127/127 +
    :app:compileJava + :app:e2eClasses verdes; greps de leftovers en 0.
39. ✅ 2026-12-07 — Tests: módulo app con 0 tests (hallazgo #3; T7.2 TestFX lo cubre a posteriori); coverage
    gaps de core (StatusServer/ExternalStatus/Logger/DiscordIpc/UpdateChecker/TaskbarProgress —
    #4); tests que exigen los arreglos: concurrencia VdbDatabase (5), forma-objeto error XBL
    (14), client_id mapeado (15), dedupe classpath (9).
    → 6832be2. Auditoría del hallazgo #4: los fixes 5/9/14/15 ya tienen tests (VdbDatabaseTest +50
    @9be846e, ArgumentsTest +23 @7df5463, MicrosoftAuthTest +41 @85b28a2, LauncherConfigTest +38
    @74f519e); StatusServerTest (X7: varint round-trip + servidor hostil) y LoggerTest (X5: canal
    único + swap atómico de sinks) existen con sustancia; DiscordIpc/UpdateChecker/TaskbarProgress
    son del módulo app, que no tiene infra de tests — quedan para T7.2 TestFX según el plan
    (línea 606). Nuevo: ExternalStatusTest (15 tests) con seam behavior-preserving en
    ExternalStatus — parse(body)/address(ip,port) extraídos package-private (fetch conserva el
    mismo contrato: parseo mcstatus + fallback de icon mcsrvstat + normalización no-negativa;
    bodies verbatim). Cobertura: address ip:port solo si port!=25565, icon raw→data-URI /
    ya-URI no se toca / no-primitivo se ignora, latency forma número y objeto con precedencia
    median>average>mean>min>max + negativos→null, players online>connected>sample.size +
    negativos→null, online solo booleano, payload vacío = offline, jsonInválido lanza (fetch lo
    captura → sigue al fallback). Verificado: :core:test --rerun 142/142 (127+15) +
    :app:compileJava verdes.