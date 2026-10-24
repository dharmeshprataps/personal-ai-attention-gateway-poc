#!/usr/bin/env bash
# Queue one or more public Instagram links for the background worker.
# Usage: ./scripts/add-instagram-links.sh URL [URL ...]

set -euo pipefail

if (($# == 0)); then
  echo "Usage: $0 URL [URL ...]" >&2
  exit 2
fi

script_dir="$(cd -- "$(dirname -- "$0")" && pwd)"
project_root="$(cd -- "$script_dir/.." && pwd)"
runtime_root="${INSTAGRAM_RUNTIME_DIR:-$project_root}"
queue_dir="$runtime_root/data"
queue_file="$queue_dir/instagram-link-inbox.txt"

mkdir -p "$queue_dir"
for url in "$@"; do
  if [[ "$url" != https://www.instagram.com/* && "$url" != https://instagram.com/* ]]; then
    echo "Skipping non-Instagram URL: $url" >&2
    continue
  fi
  printf '%s\n' "$url" >> "$queue_file"
  echo "Queued: $url"
done
