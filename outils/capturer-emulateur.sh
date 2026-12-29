#!/usr/bin/env bash
# Dans l'émulateur en ligne : lance le parcours photographié, puis rapporte les images.
set -uo pipefail
mkdir -p sortie
exec > >(tee sortie/journal.txt) 2>&1
paquet=app.zapea.tv.debug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class app.zapea.tv.CapturesTest "$paquet.test/androidx.test.runner.AndroidJUnitRunner"
for f in $(adb shell run-as "$paquet" ls files/captures | tr -d '\r'); do
  adb exec-out run-as "$paquet" cat "files/captures/$f" > "sortie/$f"
done
adb logcat -d -b crash -t 60 || true
ls -l sortie
compgen -G 'sortie/*.png' > /dev/null || { echo "aucune image"; exit 1; }
