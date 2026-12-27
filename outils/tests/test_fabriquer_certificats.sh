#!/usr/bin/env bash
# Le bon certificat est accepté par l'autorité d'essai, les trois autres sont refusés.
set -euo pipefail
ici="$(cd "$(dirname "$0")" && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
rate() { echo "ÉCHEC : $1" >&2; exit 1; }

"$ici/../fabriquer_certificats.sh" "$tmp" >/dev/null 2>&1 || rate "fabrication"
ac="$tmp/res/raw/essai_ac.pem"
verifier() {
  openssl x509 -inform DER -in "$tmp/assets/certificats/$1.crt" -out "$tmp/$1.pem"
  openssl verify -CAfile "$ac" -verify_hostname localhost "$tmp/$1.pem" >/dev/null 2>&1
}
verifier bon || rate "bon certificat refusé"
for c in inconnu nom expire; do if verifier "$c"; then rate "$c accepté"; fi; done
openssl x509 -in "$tmp/bon.pem" -noout -checkend $((5 * 365 * 86400)) >/dev/null || rate "bon certificat trop court"
[ "$(find "$tmp/res" "$tmp/assets" -type f | wc -l)" = 9 ] || rate "fichier en trop : clé d'une autorité ?"
echo "fabriquer_certificats : tout est vert"
