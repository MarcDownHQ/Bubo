#!/bin/sh
set -eu
exec ffmpeg -loglevel error -y -re -stream_loop -1 -i media/main.mp4 -c copy -f hls \
  -hls_time 2 -hls_list_size 6 -hls_flags delete_segments+temp_file media/live.m3u8
