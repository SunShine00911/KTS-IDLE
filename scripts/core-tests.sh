#!/usr/bin/env bash
# Offline test harness for :core, using the locally installed Kotlin 2.4.21 distribution.
# Temporary bootstrap only; see ADR-0013.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$SCRIPT_DIR/env.sh"
ROOT="$(cygpath -m "$SCRIPT_DIR/..")"

BUILD="$ROOT/build/core"
rm -rf "$BUILD"
mkdir -p "$BUILD/main" "$BUILD/test"

main_sources=()
while IFS= read -r -d '' file; do main_sources+=("$file"); done < <(list_kotlin_sources "$ROOT/core/src/main/kotlin")

if [ "${#main_sources[@]}" -gt 0 ]; then
  "$KOTLINC" "${main_sources[@]}" -jvm-target 21 -classpath "$STDLIB;$COMPILER" -d "$BUILD/main"
fi

test_sources=()
while IFS= read -r -d '' file; do test_sources+=("$file"); done < <(list_kotlin_sources "$ROOT/core/src/test/kotlin")

"$KOTLINC" "${test_sources[@]}" -jvm-target 21 \
  -classpath "$STDLIB;$TESTLIB;$COMPILER;$BUILD/main" -d "$BUILD/test"

"$JAVA" -cp "$BUILD/test;$BUILD/main;$STDLIB;$TESTLIB;$COMPILER;$EXTRA_RUNTIME" ktsidle.core.KtsSessionTestKt
