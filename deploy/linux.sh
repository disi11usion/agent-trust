#!/bin/sh
# Build statically linked Linux ELF binaries on a developer machine or CI runner.
set -eu
cd "$(dirname "$0")/../mock-agents"
case "${1:-$(uname -m)}" in
    arm64|aarch64) target=aarch64-unknown-linux-musl ;;
    amd64|x86_64) target=x86_64-unknown-linux-musl ;;
    *) echo "Expected arm64 or amd64" >&2; exit 2 ;;
esac
if ! rustup target list --installed | grep -qx "$target"; then
    rustup target add "$target"
fi
export CARGO_TARGET_AARCH64_UNKNOWN_LINUX_MUSL_LINKER=rust-lld
export CARGO_TARGET_X86_64_UNKNOWN_LINUX_MUSL_LINKER=rust-lld
cargo build --locked --release --workspace --target "$target" >&2
printf '%s\n' "$target"
