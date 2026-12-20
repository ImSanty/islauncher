<div align="center">

# VoxeliteLauncher

**Launcher de Minecraft para Windows — nativo, ligero y con actualizaciones automáticas.**

![Java](https://img.shields.io/badge/Java-21-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)
![JavaFX](https://img.shields.io/badge/JavaFX-21-5382A1?style=for-the-badge)
![Windows](https://img.shields.io/badge/Windows-10%20%2F%2011-0078D6?style=for-the-badge&logo=windows&logoColor=white)
![Sin Java](https://img.shields.io/badge/no%20requiere%20Java%20instalado-0dd166?style=for-the-badge)

</div>

---

## ✨ ¿Qué es?

VoxeliteLauncher es un launcher de escritorio para Minecraft escrito íntegramente en **Java**. Gestiona tus cuentas, instancias y modloaders, lanza el juego con la configuración correcta de Java, y se mantiene actualizado solo. Todo en una sola aplicación nativa de Windows, con interfaz moderna en español.

## 🚀 Funcionalidades

- 🔒 **Autenticación Microsoft** — login seguro con tu cuenta de Xbox/Microsoft, sin compartir tu contraseña con el launcher.
- 👥 **Multi-cuenta** — agregá, seleccioná y eliminá varias cuentas; el head de cada perfil se ve con su skin.
- ⛏️ **Todas las versiones de Minecraft** — desde la 1.0 hasta la más reciente, incluyendo versiones moddeadas.
- 📦 **Modloaders completos** — Forge, NeoForge, Fabric, LegacyFabric y Quilt, con instalación automática.
- ☕ **Java automático** — si tu Java es incompatible (o no tenés ninguno), el launcher instala la versión correcta solo. No necesitás Java para usarlo.
- ⚙️ **Panel de parámetros** — memoria RAM, ruta de Java, resolución, cantidad de descargas paralelas y más, todo persistente.
- 🟢 **Estado del servidor** — online/offline y cantidad de jugadores conectados, en tiempo real.
- 📰 **Novedades integradas** — feed de noticias dentro del launcher, sin abrir el navegador.
- 🎮 **Consola del launcher** — registro en vivo del arranque y del juego, con filtros por nivel y copia con un clic.
- 🔄 **Actualizaciones automáticas** — detecta releases nuevas en GitHub, descarga e instala solo, y relanza la versión nueva.
- 🔴 **Modo mantenimiento** — puede anunciar mantenimiento remoto con cuenta regresiva.
- 🎨 **Tema del sistema** — barras de título y UI acompañan el modo oscuro/claro de Windows.

## 🛠️ Tecnologías

| Capa | Tecnología |
|------|------------|
| Lenguaje | **Java 21** (todo el código, sin JavaScript) |
| Interfaz | **JavaFX 21** — ventanas nativas de Windows |
| Empaquetado | **jpackage + jlink** — runtime autocontenido, un solo instalador |
| Instalación | MSI per-user (sin admin) o EXE bundle |

No necesita Java, Visual C++ ni nada del sistema: el launcher trae su propio runtime.

## 📥 Instalación

1. Descargá el `.msi` o el `.exe` de la [última release](../../releases).
2. Ejecutá el instalador (per-user: no pide admin en el MSI).
3. Abrí el launcher e iniciá sesión con tu cuenta Microsoft.

## 🔁 Actualizaciones

El launcher comprueba GitHub al arrancar: si hay una versión nueva, la descarga con barra de progreso, instala en segundo plano y relanza solo. Sin paso manual.

---

<div align="center">

[Changelog](CHANGELOG.md)

Desarrollado por **SantiAgüero**

</div>