#!/usr/bin/env bash
set -euo pipefail

# A JDK with the compiler module is sufficient; Minecraft and Gradle are unused.
project_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
java_command=${VEILED_DIAGNOSTIC_JAVA:-java}
classes_dir=$(mktemp -d "${TMPDIR:-$project_dir/scripts}/veiled-flight-recorder.XXXXXXXX")
trap 'rm -rf -- "$classes_dir"' EXIT

"$java_command" -m jdk.compiler/com.sun.tools.javac.Main --release 17 -Xlint:all -Werror \
    -d "$classes_dir" \
    "$project_dir/src/java/net/methanium/veiled/debug/client/DiagnosticStage.java" \
    "$project_dir/src/java/net/methanium/veiled/debug/client/DiagnosticWorkload.java" \
    "$project_dir/src/java/net/methanium/veiled/debug/client/ClientFlightRecorder.java" \
    "$project_dir/scripts/ClientFlightRecorderCheck.java"
"$java_command" -cp "$classes_dir" net.methanium.veiled.debug.client.ClientFlightRecorderCheck
