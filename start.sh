#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")"
sh build.sh
exec java "$@" -cp backend/build/classes uno.Aplicacao
