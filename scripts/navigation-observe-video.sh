#!/usr/bin/env bash
set -euo pipefail

veiled_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"

if [ "$#" -ne 1 ] || ! [[ "$1" =~ ^[a-z0-9][a-z0-9._-]*$ ]]; then
    echo "Usage: bash scripts/navigation-observe-video.sh <scenario>" >&2
    exit 2
fi

cd -- "$veiled_root"
directory="${VEILED_NAVIGATION_OBSERVE_DIR:-$veiled_root/build/navigation-observe}/$1"
if [ ! -f "$directory/frames/frame-00000.png" ]; then
    echo "No frames in $directory/frames" >&2
    exit 1
fi

# Use 10 fps for frames captured every other observation step.
ffmpeg=(ffmpeg)
command -v ffmpeg > /dev/null || ffmpeg=(nix shell nixpkgs#ffmpeg -c ffmpeg)
"${ffmpeg[@]}" -loglevel error -y -framerate 10 -i "$directory/frames/frame-%05d.png" \
    -c:v libx264 -pix_fmt yuv420p -vf "pad=ceil(iw/2)*2:ceil(ih/2)*2" "$directory/observation.mp4"
echo "$directory/observation.mp4"
