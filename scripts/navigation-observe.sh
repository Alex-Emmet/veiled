#!/usr/bin/env bash
set -euo pipefail

veiled_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd -- "$veiled_root"

usage() {
    cat <<'USAGE'
Usage: bash scripts/navigation-observe.sh [-l] [-n] [-v] [scenario|glob|all]...

Runs navigation observe scenarios in the client GameTest harness and writes
reports to build/navigation-observe/<scenario>/.

Options:
  -l  List scenario names and exit.
  -n  Skip screenshots and frames.
  -v  Encode a video from each scenario's frames after the run.

Without a scenario argument, all scenarios run.
USAGE
}

capture="${VEILED_NAVIGATION_OBSERVE_CAPTURE:-1}"
video=0
list=0
while getopts ":lnvh" opt; do
    case "$opt" in
        l) list=1 ;;
        n) capture=0 ;;
        v) video=1 ;;
        h) usage; exit 0 ;;
        *) usage >&2; exit 2 ;;
    esac
done
shift $((OPTIND - 1))

source_file=src/gametest/java/net/methanium/veiled/spatial/observe/NavigationObserveScenarios.java
if [ "$list" = 1 ]; then
    rg -o 'builder\("[a-z0-9-]+\." \+ suffix|lineScene\(policy, NavigationScene.builder\("[a-z0-9-]+|String name = [^;]+' "$source_file" \
        | rg -o '"[a-z0-9-]+' | tr -d '"' | sort -u \
        | while IFS= read -r name; do printf '%s.legacy\n%s.strict\n' "$name" "$name"; done \
        | grep -vx 'line-ledge\.strict'
    exit 0
fi

selection="$(IFS=,; echo "${*:-all}")"
report_root="${VEILED_NAVIGATION_OBSERVE_DIR:-$veiled_root/build/navigation-observe}"
[[ "$report_root" = /* ]] || report_root="$veiled_root/$report_root"
export VEILED_NAVIGATION_OBSERVE_DIR="$report_root"

command=(nix develop -c ./gradlew runClientGameTest
    -PclientGameTestClasses=net.methanium.veiled.spatial.observe.NavigationObserveClientGameTest --console=plain)
weston_pid=
runtime_dir=
video_marker=
cleanup() {
    if [ -n "$weston_pid" ]; then
        kill "$weston_pid" 2> /dev/null || true
        wait "$weston_pid" 2> /dev/null || true
    fi
    if [ -n "$runtime_dir" ]; then rm -rf -- "$runtime_dir"; fi
    if [ -n "$video_marker" ]; then rm -f -- "$video_marker"; fi
}
trap cleanup EXIT

if [ -z "${DISPLAY:-}" ] && [ -z "${WAYLAND_DISPLAY:-}" ]; then
    # Minecraft requires an sRGB-capable framebuffer, which Xvfb's GLX visuals lack; headless Weston offers one via EGL.
    mkdir -p "$veiled_root/build"
    if [ -z "${XDG_RUNTIME_DIR:-}" ]; then
        runtime_dir="$(mktemp -d)"
        export XDG_RUNTIME_DIR="$runtime_dir"
    fi
    socket="veiled-observe-$$"
    weston=(weston)
    command -v weston > /dev/null || weston=(nix shell nixpkgs#weston -c weston)
    "${weston[@]}" --backend=headless --socket="$socket" --width=1280 --height=720 \
        > "$veiled_root/build/navigation-observe-weston.log" 2>&1 &
    weston_pid=$!
    until [ -S "$XDG_RUNTIME_DIR/$socket" ]; do
        kill -0 "$weston_pid" 2> /dev/null || { echo "Weston failed; see build/navigation-observe-weston.log" >&2; exit 1; }
        sleep 1
    done
    export WAYLAND_DISPLAY="$socket" SDL_VIDEODRIVER=wayland
fi

if [ "$video" = 1 ] && [ "$capture" != 0 ]; then
    video_marker="$(mktemp)"
fi
status=0
VEILED_NAVIGATION_OBSERVE="$selection" VEILED_NAVIGATION_OBSERVE_CAPTURE="$capture" "${command[@]}" || status=$?

if [ -n "$video_marker" ]; then
    for frame in "$report_root"/*/frames/frame-00000.png; do
        [ "$frame" -nt "$video_marker" ] || continue
        scenario="$(basename -- "$(dirname -- "$(dirname -- "$frame")")")"
        bash scripts/navigation-observe-video.sh "$scenario" || { if [ "$status" = 0 ]; then status=1; fi; }
    done
fi
echo "Reports: $report_root"
exit "$status"
