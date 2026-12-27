#!/usr/bin/env bash
# Essaie creer-cle.sh avec une clé jetable, dans un dossier temporaire.
set -euo pipefail
ici="$(cd "$(dirname "$0")" && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
d="$tmp/cle"

rate() { echo "ÉCHEC : $1" >&2; exit 1; }

sortie="$("$ici/../creer-cle.sh" "$d" 2>&1)" || rate "création : $sortie"
[ "$(stat -c %a "$d")" = 700 ] || rate "dossier lisible par d'autres"
for f in zapea.p12 mot-de-passe.txt; do
  [ "$(stat -c %a "$d/$f")" = 600 ] || rate "$f lisible par d'autres"
done
[ "$(find "$d" -type f | wc -l)" = 2 ] || rate "fichier en trop dans le dossier"

mdp="$(cat "$d/mot-de-passe.txt")"
[ "${#mdp}" -ge 32 ] || rate "mot de passe trop court"
case "$sortie" in *"$mdp"*) rate "mot de passe affiché" ;; esac
case "$sortie" in *PRIVATE*) rate "clé affichée" ;; esac

attendue="$(openssl pkcs12 -in "$d/zapea.p12" -passin "file:$d/mot-de-passe.txt" -nokeys 2>/dev/null \
  | openssl x509 -noout -fingerprint -sha256 | sed 's/.*=//; s/://g' | tr 'A-F' 'a-f')"
[ "${#attendue}" = 64 ] || rate "clé illisible"
case "$sortie" in *"$attendue"*) ;; *) rate "empreinte publique absente de la sortie" ;; esac

avant="$(sha256sum "$d/zapea.p12")"
if "$ici/../creer-cle.sh" "$d" >/dev/null 2>&1; then rate "clé existante écrasée"; fi
[ "$avant" = "$(sha256sum "$d/zapea.p12")" ] || rate "clé existante modifiée"

depot="$tmp/depot"
git init -q "$depot"
if "$ici/../creer-cle.sh" "$depot/cle" >/dev/null 2>&1; then rate "clé créée dans un dépôt git"; fi
echo "creer-cle : tout est vert"
