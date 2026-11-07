#!/usr/bin/env bash
set -euo pipefail

project_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
java_command=${VEILED_DIAGNOSTIC_JAVA:-java}
classes_dir=$(mktemp -d "${TMPDIR:-$project_dir/scripts}/veiled-diagnostic-queue.XXXXXXXX")
trap 'rm -rf -- "$classes_dir"' EXIT

"$java_command" -m jdk.compiler/com.sun.tools.javac.Main --release 17 -Xlint:all -Werror \
    -d "$classes_dir" \
    "$project_dir/src/java/net/methanium/veiled/debug/client/DiagnosticWorkQueue.java" \
    "$project_dir/scripts/DiagnosticWorkQueueCheck.java"
"$java_command" -cp "$classes_dir" net.methanium.veiled.debug.client.DiagnosticWorkQueueCheck
