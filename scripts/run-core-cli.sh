#!/usr/bin/env bash
# Demo the :core execution seam without starting the UI. Temporary bootstrap; see ADR-0013.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$SCRIPT_DIR/env.sh"
ROOT="$(cygpath -m "$SCRIPT_DIR/..")"

BUILD="$ROOT/build/core"
mkdir -p "$BUILD/main"

main_sources=()
while IFS= read -r -d '' file; do main_sources+=("$file"); done < <(list_kotlin_sources "$ROOT/core/src/main/kotlin")

"$KOTLINC" "${main_sources[@]}" -jvm-target 21 -classpath "$STDLIB;$COMPILER" -d "$BUILD/main"

"$JAVA" -cp "$BUILD/main;$STDLIB;$COMPILER;$EXTRA_RUNTIME" ktsidle.core.cli.MainKt "$@"
