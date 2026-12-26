#!/usr/bin/env bash
# Runs the pure logic tests on the computer (no emulator needed).
set -euo pipefail
cd "$(dirname "$0")/.."
./gradlew -q compileDebugJavaWithJavac
OUT=app/build/selfcheck
CLASSES=$(find app/build/intermediates/javac/debug -type d -name classes | head -1)
SEP=":"; case "$(uname -s)" in MINGW*|MSYS*) SEP=";";; esac
JBIN="${JAVA_HOME:+$JAVA_HOME/bin/}"
mkdir -p "$OUT"
"${JBIN}javac" -encoding UTF-8 -cp "$CLASSES" -d "$OUT" $(find tools/selfcheck/src -name '*.java')
"${JBIN}java" -Dstdout.encoding=UTF-8 -Duser.timezone=Europe/Stockholm -cp "$OUT$SEP$CLASSES" com.npiptv.app.data.SelfCheck
