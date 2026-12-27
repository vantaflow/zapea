#!/usr/bin/env bash
# Fabrique les vidéos d'essai : mire et bips, aucun contenu tiers. Lancé en ligne, une seule fois.
# Usage : fabriquer_essais.sh <dossier de sortie>
set -euo pipefail
d="${1:?Usage : fabriquer_essais.sh <dossier>}"
mkdir -p "$d"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
duree=8
f() { ffmpeg -hide_banner -loglevel error -y "$@"; }
mire() { printf 'testsrc2=size=%s:rate=%s' "$1" "$2"; }
entrelacer='tinterlace=interleave_top,setfield=tff'
petit=(-c:v libx264 -preset slow -pix_fmt yuv420p -b:v 250k -g 25)

f -f lavfi -i "$(mire 1920x1080 25)" -t $duree -c:v libx264 -preset slow -pix_fmt yuv420p -b:v 700k -g 25 "$d/h264.ts"
f -f lavfi -i "$(mire 1920x1080 25)" -t $duree -c:v libx265 -preset medium -pix_fmt yuv420p -b:v 600k -g 25 -x265-params log-level=error "$d/hevc.ts"
f -f lavfi -i "$(mire 720x576 25)" -t $duree -c:v mpeg2video -pix_fmt yuv420p -b:v 1200k -g 12 "$d/mpeg2.ts"
f -f lavfi -i "$(mire 1920x1080 50)" -t $duree -vf "$entrelacer" -c:v libx264 -preset slow -flags +ilme+ildct \
  -x264-params tff=1 -pix_fmt yuv420p -b:v 900k -g 25 "$d/h264-entrelace.ts"
f -f lavfi -i "$(mire 720x576 50)" -t $duree -vf "$entrelacer" -c:v mpeg2video -flags +ilme+ildct \
  -pix_fmt yuv420p -b:v 1200k -g 12 "$d/mpeg2-entrelace.ts"
for son in aac:aac mp2:mp2 ac3:ac3 eac3:eac3; do
  f -f lavfi -i "$(mire 640x360 25)" -f lavfi -i 'sine=frequency=440:beep_factor=2:sample_rate=48000' -t $duree \
    "${petit[@]}" -c:a "${son#*:}" -ac 2 -b:a 128k "$d/${son%%:*}.ts"
done
printf '1\n00:00:00,000 --> 00:00:08,000\nZapéa : texte lisible / readable text\n' > "$tmp/t.srt"
f -f lavfi -i "$(mire 640x360 25)" -i "$tmp/t.srt" -t $duree "${petit[@]}" -c:s srt -disposition:s:0 default "$d/sous-titres.mkv"

# controler <fichier> <type de piste> <codec> [largeurxhauteur] [entrelace|progressif]
controler() {
  local lu
  lu="$(ffprobe -v error -select_streams "$2:0" -show_entries stream=codec_name,width,height,field_order -of default=nw=1 "$d/$1")"
  grep -qx "codec_name=$3" <<<"$lu" || { echo "ÉCHEC $1 : $lu" >&2; exit 1; }
  if [[ -n "${4:-}" && ( "$lu" != *"width=${4%x*}"* || "$lu" != *"height=${4#*x}"* ) ]]; then
    echo "ÉCHEC taille $1 : $lu" >&2
    exit 1
  fi
  case "${5:-}" in
    entrelace) grep -qE 'field_order=(tt|bb|tb|bt)' <<<"$lu" || { echo "ÉCHEC : $1 non entrelacé : $lu" >&2; exit 1; } ;;
    progressif) if grep -qE 'field_order=(tt|bb|tb|bt)' <<<"$lu"; then echo "ÉCHEC : $1 entrelacé" >&2; exit 1; fi ;;
  esac
}
controler h264.ts v h264 1920x1080 progressif
controler hevc.ts v hevc 1920x1080 progressif
controler mpeg2.ts v mpeg2video 720x576 progressif
controler h264-entrelace.ts v h264 1920x1080 entrelace
controler mpeg2-entrelace.ts v mpeg2video 720x576 entrelace
for s in aac mp2 ac3 eac3; do controler $s.ts a $s; done
controler sous-titres.mkv s subrip
(cd "$d" && sha256sum -- *)
