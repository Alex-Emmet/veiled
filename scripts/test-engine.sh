#!/usr/bin/env bash
set -euo pipefail

veiled_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
mkdir -p "$veiled_root/services/gradle"
cp "$veiled_root/gradle/verification-metadata.xml" \
   "$veiled_root/services/gradle/verification-metadata.xml"

exec bash "$veiled_root/gradlew" -p "$veiled_root/services" \
  --dependency-verification=strict :engine:test "$@"
