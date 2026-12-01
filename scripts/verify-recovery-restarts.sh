#!/usr/bin/env bash
set -euo pipefail

# Run inside `nix develop`. Each checkpoint uses an isolated server directory under build/.
root=$(git rev-parse --show-toplevel)
checkpoints=("$@")
if (( ${#checkpoints[@]} == 0 )); then
    checkpoints=(TRANSACTION_PREPARED TEMPLATE_PUBLISHED ACOUSTICS_PUBLISHED NAVIGATION_PUBLISHED MAP_METADATA_COMMITTED TRANSACTION_REMOVED
        NATIVE_CHECKPOINT_PREPARED NATIVE_METADATA_COMMITTED)
fi
for checkpoint in "${checkpoints[@]}"; do
    if bash "$root/gradlew" -p "$root" runGameTest --console=plain \
        "-PrecoveryCheckpoint=$checkpoint" -PrecoveryPhase=crash; then
        printf 'Expected the test server to terminate at %s\n' "$checkpoint" >&2
        exit 1
    fi
    test -f "$root/build/recovery-restarts/$checkpoint/crashed-at.txt"
    bash "$root/gradlew" -p "$root" runGameTest --console=plain \
        "-PrecoveryCheckpoint=$checkpoint" -PrecoveryPhase=recover
    test -f "$root/build/recovery-restarts/$checkpoint/recovery-verified.txt"
done
