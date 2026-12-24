#!/bin/sh
set -eu
make_step() {
  ffmpeg -loglevel error -y -f lavfi -i "testsrc2=size=$1:rate=30,drawbox=x=0:y=0:w=iw/4:h=ih/4:color=lime:t=fill" \
    -f lavfi -i "sine=frequency=440:sample_rate=48000" -t "$2" -pix_fmt yuv420p -g 30 -threads 3 \
    -c:v libx264 -bf 0 -c:a aac -movflags frag_keyframe+empty_moov+default_base_moof "media/$3.mp4"
}
make_step 256x144 4 step0
make_step 1280x720 8 step1
