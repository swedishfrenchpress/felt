#!/bin/sh
# Cuts the film loop this prototype plays, with its poster, into footage/
# (gitignored: no footage is committed until its rights are confirmed, see
# docs/product/DESIGN.md).
#
# The source is the pink tulips clip that dev/tulip/fetch-footage.sh downloads;
# pass another path to use a different copy. The clip is slowed to half speed
# with the frames between filled in, then its last two seconds are dissolved
# into its first two, so one looping <video> has no seam. Needs ffmpeg.
set -eu
cd "$(dirname "$0")"
src=${1:-../../tulip/footage/tulips-pink.mp4}
[ -f "$src" ] || { echo "No clip at $src. Run dev/tulip/fetch-footage.sh first." >&2; exit 1; }
mkdir -p footage
ffmpeg -v error -y -i "$src" -an \
  -vf "crop=312:232:4:4,setpts=2*PTS,minterpolate=fps=30:mi_mode=mci:mc_mode=aobmc:me_mode=bidir:vsbmc=1,scale=640:476:flags=spline" \
  -c:v libx264 -crf 14 -preset fast -pix_fmt yuv420p footage/slow.mp4
length=$(ffprobe -v error -show_entries format=duration -of csv=p=0 footage/slow.mp4)
offset=$(awk "BEGIN { printf \"%.3f\", $length - 4 }")
ffmpeg -v error -y -i footage/slow.mp4 \
  -filter_complex "[0:v]split[a][b];[a]trim=start=2,setpts=PTS-STARTPTS[main];[b]trim=end=2,setpts=PTS-STARTPTS[head];[main][head]xfade=transition=fade:duration=2:offset=$offset,format=yuv420p[out]" \
  -map "[out]" -an -c:v libx264 -crf 25 -preset slow -movflags +faststart -g 60 footage/tulip-field.mp4
ffmpeg -v error -y -i footage/tulip-field.mp4 -frames:v 1 -q:v 4 footage/tulip-field.jpg
rm footage/slow.mp4
