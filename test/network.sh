#!/bin/sh
set -eu

setup='
  ip link set lo up
  ip link add bubo0 type dummy
  ip addr add "$1/24" dev bubo0
  ip link set bubo0 multicast on up
  ip route add 224.0.0.0/4 dev bubo0
  shift
  exec "$@"
'

exec unshare -Urn sh -ec "$setup" bubo "$@"
