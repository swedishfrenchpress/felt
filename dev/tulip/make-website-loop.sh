#!/bin/sh
# Cuts the film loop of the website's Tulip theme, with its still, into
# website/media/ as tulip-field.mp4 and tulip-field.jpg.
#
# The source is the pink tulips clip that fetch-footage.sh downloads (a 1939
# home movie in the Prelinger collection at the Internet Archive, item
# Medicusc1939_5, public domain); pass another path to use a different copy.
# The clip is slowed to half speed with the frames between filled in, then its
# last two seconds are dissolved into its first two, so one looping <video>
# has no seam. Needs ffmpeg.
set -eu
cd "$(dirname "$0")"
src=${1:-footage/tulips-pink.mp4}
out=../../website/media
[ -f "$src" ] || { echo "No clip at $src. Run fetch-footage.sh first." >&2; exit 1; }
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
ffmpeg -v error -y -i "$src" -an \
  -vf "crop=312:232:4:4,setpts=2*PTS,minterpolate=fps=30:mi_mode=mci:mc_mode=aobmc:me_mode=bidir:vsbmc=1,scale=640:476:flags=spline" \
  -c:v libx264 -crf 14 -preset fast -pix_fmt yuv420p "$work/slow.mp4"
length=$(ffprobe -v error -show_entries format=duration -of csv=p=0 "$work/slow.mp4")
offset=$(awk "BEGIN { printf \"%.3f\", $length - 4 }")
ffmpeg -v error -y -i "$work/slow.mp4" \
  -filter_complex "[0:v]split[a][b];[a]trim=start=2,setpts=PTS-STARTPTS[main];[b]trim=end=2,setpts=PTS-STARTPTS[head];[main][head]xfade=transition=fade:duration=2:offset=$offset,format=yuv420p[out]" \
  -map "[out]" -an -c:v libx264 -crf 25 -preset slow -movflags +faststart -g 60 "$out/tulip-field.mp4"
ffmpeg -v error -y -i "$out/tulip-field.mp4" -frames:v 1 -q:v 4 "$out/tulip-field.jpg"
