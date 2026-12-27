#!/usr/bin/env bash
# Fabrique la vidéo à plusieurs langues des essais : mire, bips et textes, aucun contenu tiers.
# Lancé en ligne, une seule fois. Usage : fabriquer_pistes.sh <fichier.mkv>
set -euo pipefail
sortie="${1:?Usage : fabriquer_pistes.sh <fichier.mkv>}"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
duree=8
printf '1\n00:00:00,000 --> 00:00:08,000\nTexte en français\n' > "$tmp/fra.srt"
printf '1\n00:00:00,000 --> 00:00:08,000\nText in English\n' > "$tmp/eng.srt"
ffmpeg -hide_banner -loglevel error -y \
  -f lavfi -i 'testsrc2=size=640x360:rate=25' \
  -f lavfi -i 'sine=frequency=440:beep_factor=2:sample_rate=48000' \
  -f lavfi -i 'sine=frequency=880:beep_factor=2:sample_rate=48000' \
  -i "$tmp/fra.srt" -i "$tmp/eng.srt" -map 0 -map 1 -map 2 -map 3 -map 4 -t $duree \
  -c:v libx264 -preset slow -pix_fmt yuv420p -b:v 250k -g 25 -c:a aac -ac 2 -b:a 96k -c:s srt \
  -metadata:s:a:0 language=fra -metadata:s:a:1 language=eng \
  -metadata:s:s:0 language=fra -metadata:s:s:1 language=eng -default_mode infer_no_subs "$sortie"
lues="$(ffprobe -v error -show_entries stream=codec_type:stream_tags=language -of csv=p=0 "$sortie" | tr '\n' ' ')"
[[ "$lues" =~ ^video[^a]*\ audio,fra\ audio,eng\ subtitle,fra\ subtitle,eng ]] || { echo "ÉCHEC : $lues" >&2; exit 1; }
sha256sum "$sortie"
