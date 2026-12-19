# Guía del usuario — VoxeliteLauncher (port Java)

Adaptada de la guía del launcher original (Electron). El port comparte datos
con el original (`%APPDATA%\voxelite-launcher`, `.vdb`, esquemas remotos),
así que una instalación existente funciona igual.

## 1. Instalación

### 1.1 Requisitos

- Windows 10/11 x64.
- **No necesitas Java ni ningún runtime adicional**: el instalador trae un
  runtime jlink auto-contenido (JDK 21 + JavaFX).

### 1.2 Instalar

Descarga el asset de la release (`VoxeliteLauncher-win-x64.msi` o
`.exe`) e instalo:

- **MSI** (recomendado): instalación per-user, sin admin; queda en
  `%LOCALAPPDATA%\VoxeliteLauncher` con shortcut de escritorio y menú inicio.
- **EXE**: bundle que requiere elevación UAC; registra el MSI en HKLM.

### 1.3 Desinstalar y datos

- MSI per-user: se desinstala desde Configuración → Aplicaciones.
- Los datos (`%APPDATA%\voxelite-launcher`, incl. `.vdb` con cuentas y
  config) **no se borran al desinstalar** y son compartidos con el launcher
  Electron original.

## 2. Primer arranque

El splash (400x500) ejecuta: check de actualizaciones (GitHub) → config
remota → gate de mantenimiento → `Inciando el launcher`.

- **Login Microsoft**: Settings → Cuenta → agregar cuenta → ventana embebida
  (login + redirect) con fallback a navegador externo si el WebEngine falla.
  Chain OAuth2 → Xbox Live → XSTS → Minecraft Services con el `client_id` del
  config remoto.
- **Multi-cuenta**: en Settings → Cuenta seleccionas la activa (borde verde),
  eliminas con el icono de delete.

## 3. Uso

### 3.1 Home

- **Selector de instancia** (icon-arrow): elige la instancia del config
  remoto (`instances.json`, typos originales conservados).
- **Server status**: online/offline + jugadores conectados (SLP + fallbacks
  mcstatus.io / mcsrvstat).
- **News**: feed del servidor (esquema remoto del original).
- **JUGAR**: descarga la instancia (downloader paralelo, verificación,
  extracción) y lanza el juego con la consola del launcher en vivo; progress
  bar + taskbar progress.

### 3.2 Settings

- **Launcher**: modo consola, descargas multi, RAM, resolución.
- **Java**: ruta de Java + auto-instalación (Java incompatible → se instala
  el correcto vía CDN Azul).
- **Créditos**: redes de SantiAgüero.
- **Save** guarda en `.vdb` (compartido con el original).

### 3.3 Consola

Botón de consola en Settings abre la ventana "Voxelite Console": log por
nivel (stdout/status/error/warn), filtros, copy/clear, chips de partida y
status.

### 3.4 Actualizaciones automáticas

El splash chequea `ImSanty/islauncher` (releases/latest, anónimo — el repo
debe ser público). Si hay versión mayor con asset `.msi`: descarga con barra
de progreso → `msiexec /i /passive /norestart` → el launcher sale (el
original hacía `quitAndInstall`). El check es no-fatal: cualquier fallo
(404, rate limit, red) deja arrancar el launcher normal.

## 4. FAQ (adaptada de la original)

- **¿Qué versiones de Minecraft soporta?** Todas, de la 1.0 a la más
  reciente.
- **¿Soporta MCP?** No.
- **¿Autoconnect?** No soportado (postura del proyecto original).
- **¿Por qué no funcionan las news?** Las news las provee el servidor
  (esquema `news.json`/RSS del original, sin cambios).
- **¿Forge/Fabric/Quilt?** El motor los soporta (Forge, NeoForge, LegacyFabric,
  Fabric, Quilt); las instancias las define el servidor remoto.

## 5. Desarrollo

Build y release: ver `README.md` (Gradle 9 + JDK 21, WiX 3.14 para MSI/EXE,
jpackage). Plan de fases: `PLAN.md`. Changelog: `CHANGELOG.md`.

## Créditos

Proyecto de **SantiAgüero**. Esta versión no tiene licencia por ahora
(decisión D-6 del port); es un fork con libertad de uso.