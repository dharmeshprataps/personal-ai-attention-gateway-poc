#!/usr/bin/env bash
# Process Instagram links queued by add-instagram-links.sh. Safe to run repeatedly.

set -euo pipefail

script_dir="$(cd -- "$(dirname -- "$0")" && pwd)"
project_root="$(cd -- "$script_dir/.." && pwd)"
runtime_root="${INSTAGRAM_RUNTIME_DIR:-$project_root}"
data_dir="$runtime_root/data"
queue_file="$data_dir/instagram-link-inbox.txt"
processed_file="$data_dir/instagram-link-processed.txt"
offset_file="$data_dir/instagram-queue-offset"
lock_dir="$data_dir/.instagram-worker.lock"
log_dir="$runtime_root/logs"
download_root="$runtime_root/downloads"

mkdir -p "$data_dir" "$log_dir"
touch "$queue_file" "$processed_file"

if ! mkdir "$lock_dir" 2>/dev/null; then
  echo "Instagram worker is already running."
  exit 0
fi
batch_file="$data_dir/.instagram-queue-batch-$$"
trap 'rm -f "$batch_file"; rmdir "$lock_dir"' EXIT

# The inbox is append-only. Establish a baseline the first time this version
# runs, then consume only the bytes appended after that point. This prevents a
# historic queue from being downloaded again after a restart or a failed URL.
queue_size="$(wc -c < "$queue_file" | tr -d ' ')"
if [[ ! -f "$offset_file" ]]; then
  printf '%s\n' "$queue_size" > "$offset_file"
  echo "Initialized queue baseline at $queue_size bytes; existing links will not be reprocessed."
  exit 0
fi

offset="$(tr -dc '0-9' < "$offset_file")"
offset="${offset:-0}"
if (( queue_size < offset )); then
  offset=0
fi
if (( queue_size == offset )); then
  exit 0
fi

tail -c +$((offset + 1)) "$queue_file" > "$batch_file"
printf '%s\n' "$queue_size" > "$offset_file"

while IFS= read -r url || [[ -n "$url" ]]; do
  [[ -z "$url" || "$url" == \#* ]] && continue
  if grep -Fqx -- "$url" "$processed_file"; then
    continue
  fi

  echo "[$(date '+%Y-%m-%d %H:%M:%S')] Processing $url" | tee -a "$log_dir/instagram-worker.log"
  success=true

  # Reels are video-first. Standard post URLs can represent image posts or
  # carousels, so send them straight to the image downloader rather than
  # blocking the queue on an unnecessary video probe.
  if [[ "$url" == *"/reel/"* ]]; then
    if ! INSTAGRAM_DOWNLOAD_DIR="$download_root/instagram" "$script_dir/download-instagram-videos.sh" "$url" >> "$log_dir/instagram-worker.log" 2>&1; then
      success=false
    fi
  fi

  # For an image post, save the publicly displayed image too. Instagram carousel
  # slides are separately addressable when needed. The browser session retrieves
  # the full rendered image instead of Instagram's public square preview.
  if [[ "$url" == *"/p/"* ]]; then
    if ! node "$script_dir/instagram-browser-session.mjs" --url "$url" --output-dir "$download_root/instagram-images/queued-posts" >> "$log_dir/instagram-worker.log" 2>&1; then
      success=false
    fi
  fi

  if ! "$script_dir/extract-video-frames.sh" "$download_root/instagram" "$download_root/instagram-frames" >> "$log_dir/instagram-worker.log" 2>&1; then
    success=false
  fi

  if ! "$script_dir/organize-instagram-media.sh" "$download_root" "$download_root" >> "$log_dir/instagram-worker.log" 2>&1; then
    success=false
  fi

  if "$success"; then
    printf '%s\n' "$url" >> "$processed_file"
    echo "[$(date '+%Y-%m-%d %H:%M:%S')] Completed $url" | tee -a "$log_dir/instagram-worker.log"
  else
    echo "[$(date '+%Y-%m-%d %H:%M:%S')] Failed $url; it will not retry automatically. Add it again if you want another attempt." | tee -a "$log_dir/instagram-worker.log"
  fi
done < "$batch_file"
