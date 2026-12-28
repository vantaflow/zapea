#!/usr/bin/env bash
# Lancé dans l'émulateur en ligne : tests connectés, puis essai des APK signés s'ils sont là.
set -euo pipefail
exec > >(tee journal-emulateur.txt) 2>&1

# En cas d'échec : la ligne exacte du test, et la fenêtre qui avait la main.
diagnostic() {
  echo "=== diagnostic"
  find app/build/outputs/androidTest-results -name '*.xml' -exec grep -hE 'AssertionError|Exception|Constat|at app\.zapea' {} + | head -40 || true
  # L'arrêt brutal de l'application n'apparaît que là.
  adb logcat -d -b crash -t 60 | cut -c1-200 || true
  adb shell dumpsys window | grep -E 'mCurrentFocus|mFocusedApp|mInTouchMode' || true
}
trap diagnostic ERR

# Un essai bloqué échoue seul en cinq minutes, avec l'endroit où il attendait.
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.timeout_msec=300000
if [ -d signes ]; then
  python3 outils/essai_apk.py signes/zapea-version-1.apk signes/zapea-version-2.apk
fi
