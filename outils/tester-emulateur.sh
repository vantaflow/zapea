#!/usr/bin/env bash
# Lancé dans l'émulateur en ligne : essai des APK signés s'ils sont là, le plus court, puis tests connectés.
# PART : 0 ou 1. Chaque Android joue ses essais sur deux machines, une moitié chacune.
set -euo pipefail
rm -f machine-figee
exec > >(tee -a journal-emulateur.txt) 2>&1

# En cas d'échec : la ligne exacte du test, et la fenêtre qui avait la main.
diagnostic() {
  echo "=== diagnostic"
  find app/build/outputs/androidTest-results -name '*.xml' -exec grep -hE -A3 'AssertionError|Exception|Throwable|Constat|at app\.zapea' {} + | cut -c1-240 | awk '!vu[$0]++' | head -120 || true
  # L'arrêt brutal de l'application n'apparaît que là.
  adb logcat -d -b crash -t 60 | cut -c1-200 || true
  # Une fenêtre du système passée devant l'application, et l'heure de chaque échec : à comparer.
  adb logcat -d -v time -b events | grep -E '(create|resume)_activity.*launcher' | cut -c1-200 | tail -20 || true
  adb logcat -d -v time -s TestRunner:E | grep 'failed:' | cut -c1-200 | tail -20 || true
  adb shell dumpsys window | grep -E 'mCurrentFocus|mFocusedApp|mInTouchMode' || true
}
trap diagnostic ERR
# Assez de place pour garder tout le passage.
adb logcat -G 8M || true

if [ -d signes ] && [ "$PART" = 0 ]; then
  python3 outils/essai_apk.py signes/zapea-version-1.apk signes/zapea-version-2.apk
  # Signature différente de celle des tests : il faut repartir d'un appareil sans l'application.
  adb uninstall app.zapea.tv
fi

# Chaque essai s'annonce en commençant : si la machine se fige, le dernier nom écrit est celui du coupable.
adb logcat -c || true
(adb logcat -v time -s TestRunner:I | grep --line-buffered 'started:') &
suivi=$!
trap 'kill "$suivi" 2> /dev/null || true' EXIT

# Un essai bloqué échoue seul en cinq minutes, avec l'endroit où il attendait.
arguments=-Pandroid.testInstrumentationRunnerArguments
./gradlew :app:connectedDebugAndroidTest "$arguments.timeout_msec=300000" \
  "$arguments.numShards=2" "$arguments.shardIndex=$PART" &
essais=$!

# Aucun nouvel essai en huit minutes, et l'appareil ne répond plus : c'est la machine qui s'est figée, pas l'application.
# Seul ce cas se rejoue (construction.yml). S'il répond encore, l'échec reste un échec.
vus=0
depuis=$SECONDS
while kill -0 "$essais" 2> /dev/null; do
  sleep 10
  nombre="$(grep -c 'TestRunner.*started:' journal-emulateur.txt || true)"
  if [ "$nombre" != "$vus" ]; then
    vus=$nombre
    depuis=$SECONDS
  fi
  if [ "$vus" -gt 0 ] && [ $((SECONDS - depuis)) -gt 480 ]; then
    trap - ERR
    if timeout 60 adb shell true; then
      echo "=== BLOQUÉ : l'appareil répond encore, dernier essai annoncé ci-dessus"
      timeout 60 adb shell "kill -3 \$(pidof app.zapea.tv.debug)" || true
      timeout 60 adb logcat -d -t 300 | cut -c1-240 || true
    else
      echo "=== MACHINE FIGÉE après $vus essais"
      free -m
      touch machine-figee
      pkill -9 -f qemu-system || true
    fi
    kill "$essais" || true
    exit 1
  fi
done
wait "$essais"
