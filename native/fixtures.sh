#!/bin/sh
set -eu
mkdir -p media
ffmpeg -v error -y -i media/hd.mp4 -i media/other.mp4 \
  -map 0:v:0 -map 0:a:0 -map 1:v:0 -map 1:a:0 -c copy \
  -metadata title=LAB_PRIVATE_SENTINEL -metadata comment=https://provider.invalid/LAB_PRIVATE_SENTINEL \
  -movflags +faststart media/ElementTest.mp4
ffmpeg -v error -y -i media/ElementTest.mp4 -map 0:v:0 -map 0:a:0 \
  -c:v libx264 -preset veryfast -threads 4 -bf 0 -g 30 -c:a copy -movflags +faststart media/ElementSimple.mp4
