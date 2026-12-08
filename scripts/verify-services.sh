#!/usr/bin/env bash
set -euo pipefail

game_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
mkdir -p "$game_root/services/gradle"
cp "$game_root/gradle/verification-metadata.xml" \
   "$game_root/services/gradle/verification-metadata.xml"

exec bash "$game_root/gradlew" -p "$game_root/services" \
  --no-daemon --dependency-verification=strict \
  checkHostingBoundary :engine:check :h2:check :telemetry:test :shared-hosting:test :relay-server:test :relay-server:shadowJar "$@"
