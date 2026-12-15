#!/usr/bin/env bash
set -e
cd "$(dirname "$0")/.."
echo
echo -e "\033[1;33m[test-musl]\033[0m"

# Runs the integration tests on Alpine Linux, which is based on musl, via Docker.

test -d demo || { echo '[ERROR] No demo folder; please `make demo` first.' 1>&2; exit 1; }

if ! command -v docker >/dev/null 2>&1
then
  echo '[ERROR] Please install docker.' 1>&2
  exit 2
fi

case "$(uname -m)" in
  aarch64|arm64) platform=linux/arm64 ;;
  *) platform=linux/amd64 ;;
esac

# Note: The tests write to the demo folder, so we work with a copy of it.
#
# We use Alpine 3.22 because it has Python 3.12. As of Python 3.14.11 or so,
# sys.exit(n) makes Py_BytesMain return rather than exiting the process, which
# the launcher reports as an error, contrary to what crash.t expects.
docker run --rm --platform "$platform" -v "$PWD:/jaunch:ro" alpine:3.22 sh -c '
  set -e
  apk add -q --no-progress bash openjdk21-jdk py3-pip
  pip install -q --root-user-action ignore --break-system-packages prysk
  mkdir -p /work/jaunch
  cp -r /jaunch/configs /jaunch/demo /jaunch/test /work/jaunch/
  cd /work/jaunch
  if [ "$#" -eq 0 ]; then set -- test; fi
  prysk -v "$@"
' test-musl "$@"
