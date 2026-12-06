#!/bin/sh
# Downloads the four archive shots the Tulip prototype plays, with their
# posters, into footage/ (gitignored), strips each clip's audio track, and
# copies the two tulip clips into the iOS app's gitignored TulipFootage folder.
# The source pages are credited in index.html. Needs curl and ffmpeg.
set -eu
cd "$(dirname "$0")"
mkdir -p footage
while read -r name video poster; do
  curl -fsSL -o "footage/$name.jpg" "$poster"
  curl -fsSL -o "footage/$name.raw.mp4" "$video"
  ffmpeg -v error -y -i "footage/$name.raw.mp4" -an -c:v copy "footage/$name.mp4"
  rm "footage/$name.raw.mp4"
done <<LIST
tulips-pink https://pub-075ff01374c04555b51c9bc50f258b42.r2.dev/sources/6474d159-7591-5f15-b3a3-0e8ad78114b6/v3-ffmpeg-openclip-1/clips/92c8a2e2-c269-5f76-9c65-f8680b539036.mp4 https://pub-075ff01374c04555b51c9bc50f258b42.r2.dev/sources/6474d159-7591-5f15-b3a3-0e8ad78114b6/v3-ffmpeg-openclip-1/thumbnails/92c8a2e2-c269-5f76-9c65-f8680b539036.jpg
tulips-white https://pub-075ff01374c04555b51c9bc50f258b42.r2.dev/sources/going-steady/clips/0000046513-0000049583.mp4 https://pub-075ff01374c04555b51c9bc50f258b42.r2.dev/sources/going-steady/thumbnails/0000046513-0000049583.jpg
clover-red https://pub-075ff01374c04555b51c9bc50f258b42.r2.dev/sources/0ae50765-a8e0-5b34-8d93-5cb12ae3b0a7/v4-conditional-luna-1/clips/274d9546-a24c-5e5a-8265-ac138176c8b1.mp4 https://pub-075ff01374c04555b51c9bc50f258b42.r2.dev/sources/0ae50765-a8e0-5b34-8d93-5cb12ae3b0a7/v4-conditional-luna-1/thumbnails/274d9546-a24c-5e5a-8265-ac138176c8b1.jpg
poppy https://pub-075ff01374c04555b51c9bc50f258b42.r2.dev/sources/c7d650f0-f267-51db-b3b6-01aad1813382/v4-conditional-luna-1/clips/c78ec131-a8d7-5ea5-9ec5-5244854b0453.mp4 https://pub-075ff01374c04555b51c9bc50f258b42.r2.dev/sources/c7d650f0-f267-51db-b3b6-01aad1813382/v4-conditional-luna-1/thumbnails/c78ec131-a8d7-5ea5-9ec5-5244854b0453.jpg
LIST
# The app plays the two tulip clips behind its settled bloom (RisoPrint.swift).
mkdir -p ../../ios/felt/Resources/TulipFootage
cp footage/tulips-pink.mp4 footage/tulips-white.mp4 ../../ios/felt/Resources/TulipFootage/
