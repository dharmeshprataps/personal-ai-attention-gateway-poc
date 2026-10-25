#!/usr/bin/env bash
# End-to-end local Instagram media processing.
#
# Usage:
#   ./scripts/process-instagram-media.sh
#   ./scripts/process-instagram-media.sh URL [URL ...]
#
# With URLs, they are added to the local queue first. The command then processes
# only newly appended entries: full-size carousel images, Reel video, frames, and
# organized output. It does not call any AI service.

set -euo pipefail

script_dir="$(cd -- "$(dirname -- "$0")" && pwd)"
project_root="$(cd -- "$script_dir/.." && pwd)"
runtime_root="${INSTAGRAM_RUNTIME_DIR:-$project_root}"
profile_dir="$runtime_root/instagram-browser-profile"

if (($#)); then
  INSTAGRAM_RUNTIME_DIR="$runtime_root" "$script_dir/add-instagram-links.sh" "$@"
fi

# A visible sign-in Chrome instance owns this profile. Leave queued links
# untouched until it is closed rather than marking them as failed.
if /usr/bin/pgrep -f "[G]oogle Chrome.*$profile_dir" >/dev/null 2>&1; then
  echo "Instagram browser profile is currently open; queue left unchanged. Close the dedicated Instagram Queue Chrome window, then run again."
  exit 0
fi

INSTAGRAM_RUNTIME_DIR="$runtime_root" "$script_dir/run-instagram-worker.sh"
