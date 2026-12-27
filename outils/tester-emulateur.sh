#!/usr/bin/env bash
# Lancé dans l'émulateur en ligne : tests connectés, puis essai des APK signés s'ils sont là.
set -euo pipefail
exec > >(tee journal-emulateur.txt) 2>&1
./gradlew --no-daemon :app:connectedDebugAndroidTest
if [ -d signes ]; then
  python3 outils/essai_apk.py signes/zapea-version-1.apk signes/zapea-version-2.apk
fi
