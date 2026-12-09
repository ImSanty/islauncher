#!/usr/bin/env bash
# Orquestador E2E de la Verificación Fase 4: seed -> run1 (UI real + robot)
# -> run2 (persistencia). Captura solo ventanas del proceso launcher/MC por
# título (shotwin.ps1), nunca la pantalla completa.
set -u
cd /c/Cosas/Dev/islauncher
export GRADLE_USER_HOME=C:/gradle_home

SHOTS=e2e-shots
mkdir -p "$SHOTS"
# Orden: los logs que genera el orquestador van a logs/ (raíz sin .log sueltos)
LOGDIR=logs
mkdir -p "$LOGDIR"
LOG1="$LOGDIR/e2e-run1.log"
LOG2="$LOGDIR/e2e-run2.log"
SEEDLOG="$LOGDIR/e2e-seed.log"

PWS="powershell -NoProfile -ExecutionPolicy Bypass"

shot() { # $1=titulo, $2=archivo
  $PWS -File tools/shotwin.ps1 -Title "$1" -Out "$SHOTS/$2" 2>&1 | grep -c saved
}

closemc() { $PWS -File tools/clickwin.ps1 -Title Minecraft; }

waitmark() { # $1=marker, $2=timeout seg, $3=log
  local i=0
  while [ "$i" -lt "$2" ]; do
    if grep -q "E2E $1" "$3"; then return 0; fi
    sleep 1
    i=$((i+1))
  done
  return 1
}

show() { # $1=marker, $2=log -> imprime la línea del marcador
  grep "E2E $1" "$2" | head -1
}

echo "=== SEED ==="
./gradlew e2eSeed -q > "$SEEDLOG" 2>&1
tail -2 "$SEEDLOG"
if ! grep -q "SEED OK" "$SEEDLOG"; then echo "SEED FAILED"; exit 1; fi

echo "=== RUN1 ==="
rm -f "$LOG1"
./gradlew run -PappE2e=run1 -q > "$LOG1" 2>&1 &

if waitmark home-visible 150 "$LOG1"; then
  show home-visible "$LOG1"; shot 'VoxeliteLauncher' 01-home.png
else echo "ORCH-FAIL home-visible"; fi

if waitmark news-rendered 60 "$LOG1"; then show news-rendered "$LOG1"; shot 'VoxeliteLauncher' 02-news.png; fi

if waitmark settings-open 20 "$LOG1"; then show settings-open "$LOG1"; shot 'VoxeliteLauncher' 03-settings.png; fi
if waitmark settings-launcher-tab 15 "$LOG1"; then show settings-launcher-tab "$LOG1"; shot 'VoxeliteLauncher' 04-launcher-tab.png; fi

# consola: título 'Voxelite Launcher' (con espacio) = solo la ventana de consola
if waitmark console-open 15 "$LOG1"; then show console-open "$LOG1"; shot 'Voxelite Launcher' 05-console.png; fi
if waitmark maxfiles-stored 15 "$LOG1"; then show maxfiles-stored "$LOG1"; fi
if waitmark accounts-rows 20 "$LOG1"; then show accounts-rows "$LOG1"; shot 'VoxeliteLauncher' 06-accounts.png; fi

if waitmark addrow-login-visible 20 "$LOG1"; then show addrow-login-visible "$LOG1"; shot 'VoxeliteLauncher' 07-login.png; fi
if waitmark addrow-cancelled 20 "$LOG1"; then show addrow-cancelled "$LOG1"; shot 'VoxeliteLauncher' 08-cancelled.png; fi

if waitmark instance-popup 15 "$LOG1"; then show instance-popup "$LOG1"; shot 'VoxeliteLauncher' 09-instance-popup.png; fi
if waitmark instance-chosen 15 "$LOG1"; then show instance-chosen "$LOG1"; shot 'VoxeliteLauncher' 10-instance-chosen.png; fi
if waitmark status-text 20 "$LOG1"; then show status-text "$LOG1"; fi

if waitmark play-clicked 15 "$LOG1"; then show play-clicked "$LOG1"; shot 'VoxeliteLauncher' 11-play.png; fi

# game-running: la descarga es incremental (cache Fase 3); luego se captura MC y se cierra
if waitmark game-running 240 "$LOG1"; then
  show game-running "$LOG1"
  shot 'VoxeliteLauncher' 12-running-launcher.png
  shot 'Minecraft' 12-running-mc.png
  closemc
else echo "ORCH-FAIL game-running"; fi

if waitmark game-closed 240 "$LOG1"; then show game-closed "$LOG1"; shot 'VoxeliteLauncher' 13-closed.png; fi
if waitmark ui-reset 30 "$LOG1"; then show ui-reset "$LOG1"; shot 'VoxeliteLauncher' 14-reset.png; fi
if waitmark config 15 "$LOG1"; then show config "$LOG1"; fi
waitmark done 30 "$LOG1" && show done "$LOG1"

echo "=== RUN1 MARKERS ==="
grep "E2E " "$LOG1"

echo "=== RUN2 ==="
rm -f "$LOG2"
./gradlew run -PappE2e=run2 -q > "$LOG2" 2>&1 &

if waitmark r2-home 150 "$LOG2"; then show r2-home "$LOG2"; shot 'VoxeliteLauncher' 15-r2-home.png; fi
for m in r2-player r2-instance r2-maxfiles r2-console-active r2-accounts r2-config; do
  if waitmark "$m" 60 "$LOG2"; then show "$m" "$LOG2"; fi
done
waitmark done 30 "$LOG2" && show done "$LOG2"

echo "=== RUN2 MARKERS ==="
grep "E2E " "$LOG2"

echo "=== SHOTS ==="
ls -1 "$SHOTS"
# X9: cerrar SOLO las JVM del run, por PID. La app es fork-eada por el
# daemon de Gradle (el $! de gradlew no es su ancestro), así que se
# filtran por command line (main class LauncherApp). Antes
# `taskkill //F //IM java.exe` mataba TODO java.exe de la máquina
# (daemon de Gradle, IDE, otros proyectos).
APPPIDS=$(powershell -NoProfile -Command "Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | Where-Object { \$_.CommandLine -match 'LauncherApp' } | ForEach-Object { \$_.ProcessId }" 2>/dev/null | tr -d '\r')
for p in $APPPIDS; do
  taskkill //F //PID "$p" > /dev/null 2>&1
done
echo "E2E-SCRIPT-FIN"
