#!/bin/sh

# This shell script runs the Jaunch configurator on musl-based Linux
# distributions such as Alpine Linux. The configurator is a glibc program,
# because Kotlin Native cannot target musl. So we launch it using a private
# copy of glibc, which affects only the configurator itself, not the runtimes
# (Java, Python) that are ultimately launched. See doc/LINUX.md for details.

dir=$(dirname "$0")
arch=${0##*-}
glibc="$dir/glibc-$arch"

case "$arch" in
  arm64) loader="$glibc/ld-linux-aarch64.so.1" ;;
  x64) loader="$glibc/ld-linux-x86-64.so.2" ;;
  *) echo "Unsupported CPU architecture: $arch" >&2; exit 1 ;;
esac

# Any preloaded libraries would be musl-based, and hence would not work here.
unset LD_PRELOAD

# Tell the configurator to look for musl-based runtimes, not glibc-based ones.
export JAUNCH_TARGET_LIBC=musl

exec "$loader" --library-path "$glibc" "$dir/jaunch-linux-$arch" "$@"
