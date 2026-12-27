#!/usr/bin/env bash
# Crée la clé qui signe Zapéa, une seule fois, hors du dépôt.
# N'affiche que l'empreinte publique : jamais la clé ni son mot de passe.
# Usage : creer-cle.sh <dossier à créer>
set -euo pipefail
umask 077

dossier="${1:?Usage : creer-cle.sh <dossier à créer>}"
if [ -e "$dossier" ]; then
  echo "Refus : $dossier existe déjà. Une clé ne se remplace jamais." >&2
  exit 1
fi
parent="$(dirname "$dossier")"
mkdir -p "$parent"
if git -C "$parent" rev-parse --git-dir >/dev/null 2>&1; then
  echo "Refus : $dossier est dans un dépôt git." >&2
  exit 1
fi

mkdir "$dossier"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mdp="$dossier/mot-de-passe.txt"
openssl rand -hex 24 > "$mdp"
openssl req -x509 -newkey rsa:4096 -sha256 -days 18250 -subj "/CN=Zapea" \
  -keyout "$tmp/cle.pem" -out "$tmp/certificat.pem" -passout "file:$mdp" 2>/dev/null
# « -passin » et « -passout » liraient deux lignes du même fichier : une copie évite l'ambiguïté.
cp "$mdp" "$tmp/entree.txt"
openssl pkcs12 -export -name zapea -inkey "$tmp/cle.pem" -in "$tmp/certificat.pem" \
  -passin "file:$tmp/entree.txt" -passout "file:$mdp" -out "$dossier/zapea.p12"

empreinte="$(openssl x509 -in "$tmp/certificat.pem" -noout -fingerprint -sha256 | sed 's/.*=//; s/://g' | tr 'A-F' 'a-f')"
echo "Clé créée dans $dossier"
echo "Empreinte publique : $empreinte"
