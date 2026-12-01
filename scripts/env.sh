#!/usr/bin/env bash
# Shared local toolchain settings for the offline bootstrap harness (see ADR-0013).
JAVA_HOME="D:/Develop-envs/microsoft-jdk-25.0.5.1-windows-x64/jdk-25.0.5.1+2"
KOTLIN_HOME="D:/Develop-envs/kotlin-compiler-2.4/package"
KOTLINC="$KOTLIN_HOME/bin/kotlinc"
JAVA="$JAVA_HOME/bin/java"
LIB="$KOTLIN_HOME/lib"
STDLIB="$LIB/kotlin-stdlib.jar"
TESTLIB="$LIB/kotlin-test.jar"
COMPILER="$LIB/kotlin-compiler.jar"
EXTRA_RUNTIME="$LIB/kotlin-reflect.jar;$LIB/kotlin-script-runtime.jar;$LIB/annotations-13.0.jar;$LIB/kotlin-daemon-client.jar;$LIB/kotlin-preloader.jar"

export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"

list_kotlin_sources() {
  find "$1" -name '*.kt' -type f -print0 2>/dev/null || true
}
