#!/usr/bin/env bash
# Certificats du serveur d'essai de l'application, valables pour « localhost » seulement.
# Un bon, et trois mauvais : autorité inconnue, autre nom, expiré. Aucune clé d'autorité n'est gardée.
# Usage : fabriquer_certificats.sh <dossier qui contient res/ et assets/>
set -euo pipefail
umask 077
sortie="${1:?Usage : fabriquer_certificats.sh <dossier>}"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
certs="$sortie/assets/certificats"
mkdir -p "$sortie/res/raw" "$certs"

autorite() {
  openssl req -x509 -newkey rsa:2048 -nodes -sha256 -days 3650 -subj "/CN=Zapea essai $1" \
    -keyout "$tmp/$1.key" -out "$tmp/$1.pem" 2>/dev/null
}

# certificat <nom> <autorité> <domaine> <début> <fin>
certificat() {
  openssl req -new -newkey rsa:2048 -nodes -subj "/CN=$3" -keyout "$tmp/c.key" -out "$tmp/c.csr" 2>/dev/null
  mkdir "$tmp/$1"
  : > "$tmp/$1/index"
  printf '[ca]\ndefault_ca=d\n[d]\nnew_certs_dir=%s\ndatabase=%s\nrand_serial=yes\ndefault_md=sha256\npolicy=p\nx509_extensions=e\n[p]\ncommonName=supplied\n[e]\nsubjectAltName=DNS:%s\nbasicConstraints=CA:FALSE\n' \
    "$tmp/$1" "$tmp/$1/index" "$3" > "$tmp/$1/conf"
  openssl ca -batch -notext -config "$tmp/$1/conf" -cert "$tmp/$2.pem" -keyfile "$tmp/$2.key" \
    -startdate "$4" -enddate "$5" -in "$tmp/c.csr" -out "$tmp/c.pem" 2>/dev/null
  openssl x509 -in "$tmp/c.pem" -outform DER -out "$certs/$1.crt"
  openssl pkcs8 -topk8 -nocrypt -in "$tmp/c.key" -outform DER -out "$certs/$1.key"
}

autorite connue
autorite inconnue
hier="$(date -u -d yesterday +%Y%m%d000000Z)"
loin="$(date -u -d '+9 years' +%Y%m%d000000Z)"
certificat bon connue localhost "$hier" "$loin"
certificat inconnu inconnue localhost "$hier" "$loin"
certificat nom connue ailleurs.invalid "$hier" "$loin"
certificat expire connue localhost 20200101000000Z 20210101000000Z
cp "$tmp/connue.pem" "$sortie/res/raw/essai_ac.pem"
echo "certificats d'essai fabriqués dans $sortie"
