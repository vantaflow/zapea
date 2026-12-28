#!/usr/bin/env bash
# Signe les APK avec une clé fabriquée sur place et jetée aussitôt : jamais pour une version remise.
# Usage : signer_essai.sh <dossier des APK non signés> <dossier de sortie>
set -euo pipefail
entree="$1"; sortie="$2"
d="$(mktemp -d)"
trap 'rm -rf "$d"' EXIT
outils_android="$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 | sort -V | tail -1)"
export PASSE_JETABLE=clejetable
keytool -genkeypair -keystore "$d/essai.p12" -storetype PKCS12 -alias essai -keyalg RSA -keysize 2048 \
  -validity 2 -dname CN=essai -storepass:env PASSE_JETABLE
mkdir -p "$sortie"
for plus in 0 1; do
  "$outils_android/zipalign" -P 16 4 "$entree/version-$plus.apk" "$d/aligne.apk"
  "$outils_android/apksigner" sign --ks "$d/essai.p12" --ks-type PKCS12 --ks-key-alias essai \
    --ks-pass env:PASSE_JETABLE --out "$sortie/zapea-version-$((plus + 1)).apk" "$d/aligne.apk"
  rm "$d/aligne.apk"
done
