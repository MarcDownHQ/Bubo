#!/bin/sh
set -eu
umask 077
file=$(mktemp "${TMPDIR:-/tmp}/receiver.XXXXXX")
echo "Receiver system call log $file" >&2
exec strace -f -qq -e trace=connect,sendto,sendmsg,sendmmsg -s 0 -o "$file" "${RECEIVER_BIN:?Set RECEIVER_BIN to the compiled test}" "$@"
