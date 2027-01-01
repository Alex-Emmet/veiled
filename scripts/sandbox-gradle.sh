#!/usr/bin/env bash
set -euo pipefail

# Runs Gradle within a 4 GB agent sandbox. Local builds keep the settings in gradle.properties.
veiled_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd -- "$veiled_root"

if (( $# == 0 )); then
    echo "Usage: bash scripts/sandbox-gradle.sh <gradle arguments>" >&2
    exit 2
fi

jvm_args="-Xmx1G -XX:+UseSerialGC -XX:TrimNativeHeapInterval=5000 -XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=30"

run_gradle() {
    bash ./gradlew "-Dorg.gradle.jvmargs=$jvm_args" --max-workers=1 "$@"
}

for argument in "$@"; do
    case "$argument" in
        build|check|runGameTest|:build|:check|:runGameTest)
            # A cold compile leaves the daemon too large to run beside the GameTest JVM.
            run_gradle testClasses gametestClasses
            bash ./gradlew --stop
            break
            ;;
    esac
done

run_gradle "$@"
