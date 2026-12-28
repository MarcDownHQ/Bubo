#!/usr/bin/env bash
set -euo pipefail

address=$1
shift
namespace=(unshare -Urn)
if [[ ${RUNNER_ENVIRONMENT:-} == github-hosted ]]; then
    namespace=(sudo -n /usr/bin/unshare --net)
    set -- /usr/bin/setpriv --reuid="$(id -u)" --regid="$(id -g)" --clear-groups \
        --no-new-privs --reset-env "$@"
fi

exec "${namespace[@]}" /bin/sh -ec '
    ip link set lo up
    ip link add bubo0 type dummy
    ip addr add "$1/24" dev bubo0
    ip link set bubo0 multicast on up
    ip route add 224.0.0.0/4 dev bubo0
    shift
    exec "$@"
' bubo "$address" "$@"
