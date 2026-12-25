#!/bin/sh
set -eu
mkdir -p media
make_fixture() {
  ffmpeg -loglevel error -y -f lavfi -i "$1" -f lavfi -i "sine=frequency=$2:sample_rate=48000" -t 18 -pix_fmt yuv420p -g 30 -threads 3 -c:v "$3" -c:a "$4" "${5}"
}
pattern='testsrc2=size=480x270:rate=30,drawbox=x=0:y=0:w=120:h=120:color=lime:t=fill'
make_fixture "$pattern" 440 libx264 aac media/main.mp4
make_fixture 'color=magenta:size=160x90:rate=15' 1200 libx264 aac media/other.mp4
make_fixture "$pattern" 440 libvpx libopus media/main.webm
ffmpeg -loglevel error -y -i media/main.mp4 -c copy -movflags frag_keyframe+empty_moov+default_base_moof media/fragmented.mp4
make_fixture 'color=magenta:size=160x90:rate=15' 1200 libvpx libopus media/other.webm
make_fixture 'testsrc2=size=1920x1080:rate=30,drawbox=x=0:y=0:w=240:h=240:color=lime:t=fill' 440 libx264 aac media/hd.mp4
ffmpeg -loglevel error -y -i media/main.mp4 -c copy -f dash -seg_duration 2 -hls_playlist 1 media/demo.mpd
