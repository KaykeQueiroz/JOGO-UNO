#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")"
mkdir -p backend/build/classes
find backend/src/main/java -name '*.java' > backend/build/sources.txt
javac --release 21 -encoding UTF-8 -d backend/build/classes @backend/build/sources.txt
