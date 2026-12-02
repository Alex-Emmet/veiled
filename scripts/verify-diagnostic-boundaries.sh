#!/usr/bin/env bash
set -euo pipefail

# Java 25 and Node suffice; this never contacts a reporting service.
project_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
java_command=${VEILED_DIAGNOSTIC_JAVA:-java}
node_command=${VEILED_DIAGNOSTIC_NODE:-node}
work_dir=$(mktemp -d "${TMPDIR:-$project_dir/scripts}/veiled-diagnostic-boundaries.XXXXXXXX")
trap 'rm -rf -- "$work_dir"' EXIT

"$java_command" -m jdk.compiler/com.sun.tools.javac.Main --release 25 -Xlint:all -Werror \
    -d "$work_dir/classes" \
    "$project_dir/src/java/net/methanium/veiled/debug/client/DiagnosticStage.java" \
    "$project_dir/src/java/net/methanium/veiled/debug/client/DiagnosticWorkload.java" \
    "$project_dir/src/java/net/methanium/veiled/debug/client/DiagnosticSignal.java" \
    "$project_dir/src/java/net/methanium/veiled/debug/client/NavigationReason.java" \
    "$project_dir/src/java/net/methanium/veiled/debug/client/UiMark.java" \
    "$project_dir/src/java/net/methanium/veiled/debug/client/UiHistory.java" \
    "$project_dir/src/java/net/methanium/veiled/debug/client/DiagnosticFailurePoint.java" \
    "$project_dir/src/java/net/methanium/veiled/debug/client/ClientFlightRecorder.java" \
    "$project_dir/src/java/net/methanium/veiled/debug/client/SanitizedFailure.java" \
    "$project_dir/src/java/net/methanium/veiled/debug/client/DiagnosticReport.java" \
    "$project_dir/src/java/net/methanium/veiled/debug/client/DiagnosticJson.java" \
    "$project_dir/src/java/net/methanium/veiled/debug/client/DiagnosticReportStore.java" \
    "$project_dir/telemetry/src/main/java/net/methanium/veiled/telemetry/CaptureOrigin.java" \
    "$project_dir/telemetry/src/main/java/net/methanium/veiled/telemetry/DeliveryPriority.java" \
    "$project_dir/telemetry/src/main/java/net/methanium/veiled/telemetry/IncidentKind.java" \
    "$project_dir/telemetry/src/main/java/net/methanium/veiled/telemetry/OperationOutcome.java" \
    "$project_dir/telemetry/src/main/java/net/methanium/veiled/telemetry/OperationSpan.java" \
    "$project_dir/telemetry/src/main/java/net/methanium/veiled/telemetry/OperationTiming.java" \
    "$project_dir/telemetry/src/main/java/net/methanium/veiled/telemetry/SanitizedFailure.java" \
    "$project_dir/telemetry/src/main/java/net/methanium/veiled/telemetry/TelemetryIncident.java" \
    "$project_dir/telemetry/src/main/java/net/methanium/veiled/telemetry/TelemetryNumbers.java" \
    "$project_dir/telemetry/src/main/java/net/methanium/veiled/telemetry/TelemetryObservation.java" \
    "$project_dir/telemetry/src/main/java/net/methanium/veiled/telemetry/TelemetryOperation.java" \
    "$project_dir/telemetry/src/main/java/net/methanium/veiled/telemetry/TelemetryRecord.java" \
    "$project_dir/telemetry/src/main/java/net/methanium/veiled/telemetry/TelemetrySchema.java" \
    "$project_dir/telemetry/src/main/java/net/methanium/veiled/telemetry/TraceLink.java" \
    "$project_dir/scripts/DiagnosticBoundaryCheck.java"
"$java_command" -cp "$work_dir/classes" net.methanium.veiled.debug.client.DiagnosticBoundaryCheck "$work_dir/fixtures"
"$node_command" "$project_dir/scripts/check-diagnostic-json.mjs" "$work_dir/fixtures"
