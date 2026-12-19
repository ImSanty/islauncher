# VoxeliteLauncher (Java port)

Port del launcher VoxeliteLauncher (Electron) a **Java 21 + JavaFX 21**, empaquetado con **jpackage** (MSI y EXE).

### Funcionalidades (paridad con el launcher original)

- ✅ Actualizaciones automáticas vía GitHub (MSI).
- 🔴 Modo mantenimiento (config remoto).
- 🔒 Autenticación Microsoft (login embebido + fallback a navegador externo).
- ⛏️ Todas las versiones de Minecraft (1.0 → la más reciente).
- 📦 Forge, NeoForge, LegacyFabric, Fabric y Quilt.
- 📰 Feed de noticias integrado (esquema remoto del original).
- ⚙️ Gestión de parámetros con panel de Java (auto-instalación de Java).
- 🟢 Estado completo del servidor (online/offline + jugadores conectados).
- ☕ Instalación automática de Java — no necesitas Java para usar el launcher.
- 🎮 Consola del launcher, multi-cuenta y Discord Rich Presence (del port).

Guía de usuario: [`docs/wiki.md`](docs/wiki.md).

- Plan completo por fases: `PLAN.md` (source de verdad del progreso; marcar checkboxes al cerrar tareas).
- Repo original de referencia (solo lectura): `C:\Cosas\Dev\VoxeliteLauncher`.
- Prioridad: funcional primero (Fases 0–4), port visual 1:1 después (Fase 5), packaging (Fase 6).

## Requisitos

- JDK 21+ (Gradle auto-descarga el toolchain 21 vía foojay si no está instalado).
- Gradle 9.
- **WiX Toolset 3.14** para generar `.msi` y `.exe` (`winget install --id WiXToolset.WiXToolset`). App-image no requiere WiX.

## Estructura

| Módulo | Rol |
|--------|-----|
| `core` | Lógica del launcher sin JavaFX (config, DB .vdb, news, status, auth, motor de lanzamiento) — testeable sin GUI |
| `app` | UI JavaFX: ventanas splash/main/console, paneles, recursos visuales |

## Comandos

```bash
./gradlew build              # compilar + tests
./gradlew run                # ejecutar el launcher (dev)
./gradlew jpackageAppImage   # carpeta auto-contenida (VoxeliteLauncher.exe, sin Java)
./gradlew jpackageMsi        # instalador MSI (requiere WiX 3.14)
./gradlew jpackageExe        # instalador EXE (requiere WiX 3.14)
```

Artefactos: `app/build/jpackage/out/` (`VoxeliteLauncher-win-x64.msi` / `.exe` — convención electron-builder del original). Runtime jlink en `app/build/runtime/`.

## Versionado y releases

- Fuente de verdad: `version` en `gradle.properties` (el port versiona de forma independiente del original; 1.0.0 = primera release del port).
- Release: bump de versión + entry en `CHANGELOG.md` + tag `v{version}` → el job `release` del CI compila y publica MSI+EXE (tags `beta`/`alpha` = prerelease, como el original).
- Auto-update: el launcher compara la versión del release contra `app.version` (lo inyecta jpackage vía `--java-options -Dapp.version`) y aplica el MSI más nuevo (`msiexec /passive`, decisión D-5).

## Notas de compatibilidad (ver PLAN.md "Contrato de compatibilidad")

- Base de datos `.vdb` AES-256-CBC, ruta `%APPDATA%\voxelite-launcher` — compartida con el launcher Electron.
- Esquemas remotos (`config.json`, `news.json`, `instances.json` — incluidos typos como `loadder`).
- Strings UI en español.
- Licencia: sin licencia por ahora (ver `PLAN.md` D-6); créditos del proyecto: **SantiAgüero**.
