#!/usr/bin/env bash
# Fabrique les films des essais : deux minutes de mire et de bips, aucun contenu tiers. Une image clé par seconde,
# pour reprendre à la seconde près. Lancé en ligne, une seule fois. Usage : fabriquer_films.sh <dossier de sortie>
set -euo pipefail
d="${1:?Usage : fabriquer_films.sh <dossier>}"
mkdir -p "$d"
duree=120
film() {
  local sortie="$1"
  shift
  ffmpeg -hide_banner -loglevel error -y \
    -f lavfi -i 'testsrc2=size=160x90:rate=25' -f lavfi -i 'sine=frequency=440:beep_factor=2:sample_rate=48000' -t $duree \
    -c:v libx264 -preset slow -pix_fmt yuv420p -b:v 24k -g 25 -keyint_min 25 -sc_threshold 0 -bf 0 -ac 1 -b:a 32k "$@" "$d/$sortie"
}
film film.mkv -c:a aac
# L'index au début, comme chez un fournisseur : la lecture commence sans aller chercher la fin.
film film.mp4 -c:a aac -movflags +faststart
film film.avi -c:a libmp3lame

# controler <fichier> <codec du son>
controler() {
  local lus longueur
  lus="$(ffprobe -v error -show_entries stream=codec_name -of csv=p=0 "$d/$1" | tr '\n' ' ')"
  [[ "$lus" == "h264 $2 " ]] || { echo "ÉCHEC $1 : $lus" >&2; exit 1; }
  longueur="$(ffprobe -v error -show_entries format=duration -of csv=p=0 "$d/$1")"
  [[ "${longueur%.*}" -ge $((duree - 1)) && "${longueur%.*}" -le $((duree + 1)) ]] || { echo "ÉCHEC durée $1 : $longueur" >&2; exit 1; }
}
controler film.mkv aac
controler film.mp4 aac
controler film.avi mp3
(cd "$d" && sha256sum -- film.*)
