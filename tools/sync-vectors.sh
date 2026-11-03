#!/usr/bin/env bash
# Copy the MCU replay vectors (owned by mcu-builder) into the debug assets, so the simulated
# board replays them. Run after mcu-v5 regenerates v5-vectors/mcu/, then rebuild the debug APK.
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
src="${V5_VECTORS:-$HOME/Documents/capstone/v5-vectors}/mcu"
dst="$here/app/src/debug/assets/v5-vectors/mcu"
mkdir -p "$dst"
shopt -s nullglob
files=("$src"/*.txt)
if [ ${#files[@]} -eq 0 ]; then
  echo "no vectors in $src (the simulator falls back to generated packets)"; exit 0
fi
rm -f "$dst"/*.txt
cp "${files[@]}" "$dst"/
echo "copied ${#files[@]} files from $src to $dst"
