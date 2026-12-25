#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
umask 077
dir=.local/evidence-keys
mkdir -p .local
if [ -d "$dir" ]; then
    test -s "$dir/platform.pk8" && test -s "$dir/platform.pub" || {
        echo 'Incomplete key pair. Restore the original files.' >&2
        exit 1
    }
    exit 0
fi
mkdir "$dir"
openssl genpkey -algorithm ED25519 -outform DER -out "$dir/platform.pk8"
openssl pkey -in "$dir/platform.pk8" -inform DER -pubout -outform DER -out "$dir/platform.pub"
