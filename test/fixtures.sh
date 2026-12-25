#!/bin/sh
set -eu
cd "$(dirname "$0")"
mkdir -p media
encode() {
  ffmpeg -loglevel error -y -f lavfi -i "$1" -f lavfi -i "$2" -t "$3" -pix_fmt yuv420p -g 30 -bf 0 -threads 3 -c:v libx264 -preset veryfast -c:a aac "media/$4.mp4"
}
encode 'testsrc2=size=1920x1080:rate=30,drawbox=x=0:y=0:w=iw/4:h=ih/4:color=lime:t=fill' 'sine=frequency=440:sample_rate=48000' 40 main &
encode 'color=magenta:size=160x90:rate=15' 'sine=frequency=1200:sample_rate=48000' 40 other &
encode "color=black:size=640x360:rate=30,drawbox=x=0:y=0:w=iw:h=ih:color=white:t=fill:enable='lt(mod(t,1),0.1)'" \
  "aevalsrc='0.8*sin(2*PI*1000*t)*lt(mod(t,1),0.1)':s=48000" 40 sync &
wait
