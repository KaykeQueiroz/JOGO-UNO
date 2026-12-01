#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")"
sh build.sh
find backend/src/test/java -name '*.java' > backend/build/tests.txt
javac --release 21 -encoding UTF-8 -cp backend/build/classes -d backend/build/classes @backend/build/tests.txt
java -cp backend/build/classes uno.TesteJogo
java -cp backend/build/classes uno.TesteRede
node --test frontend/tests/interface.test.cjs
