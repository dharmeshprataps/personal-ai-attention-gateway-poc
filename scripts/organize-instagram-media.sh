#!/usr/bin/env bash
# Move raw Instagram downloads into a tidy per-Reel layout.
# Usage: ./scripts/organize-instagram-media.sh [SOURCE_ROOT] [DESTINATION_ROOT]

set -euo pipefail

source_root="${1:-downloads}"
destination_root="${2:-$source_root}"
video_source="$source_root/instagram"
frame_source="$source_root/instagram-frames"
image_source="$source_root/instagram-images"
organized_root="$destination_root/organized"

mkdir -p "$organized_root/reels" "$organized_root/images"

if [[ -d "$video_source" ]]; then
  while IFS= read -r -d '' video; do
      filename="$(basename "$video" .mp4)"
      if [[ "$filename" =~ _([A-Za-z0-9_-]{11})_ ]]; then
        item_id="${BASH_REMATCH[1]}"
      else
        item_id="${filename// /-}"
      fi
      item_dir="$organized_root/reels/$item_id"
      mkdir -p "$item_dir/frames"
      mv -n "$video" "$item_dir/video.mp4"

      if [[ -d "$frame_source" ]]; then
        while IFS= read -r -d '' frame_dir; do
          for frame in "$frame_dir"/frame_*.jpg; do
            [[ -e "$frame" ]] && mv -n "$frame" "$item_dir/frames/"
          done
        done < <(find "$frame_source" -type d -name "$filename" -print0)
      fi
      echo "Organized Reel $item_id"
  done < <(find "$video_source" -type f -name '*.mp4' -print0)
fi

if [[ -d "$image_source" ]]; then
  while IFS= read -r -d '' image; do
    mv -n "$image" "$organized_root/images/$(basename "$image")"
  done < <(find "$image_source" -type f \( -name '*.jpg' -o -name '*.jpeg' -o -name '*.png' -o -name '*.webp' \) -print0)
fi
