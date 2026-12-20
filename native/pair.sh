#!/bin/sh
set -eu
umask 077
mkdir -p .local-lab/pair/res/raw .local-lab/pair/assets
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -sha256 -nodes -days 2 \
  -keyout .local-lab/pair/host.key -out .local-lab/pair/res/raw/host.pem \
  -subj '/CN=Element Lab' -addext 'subjectAltName=IP:10.0.2.2,IP:127.0.0.1'
openssl rand -hex 32 >.local-lab/pair/assets/approval
