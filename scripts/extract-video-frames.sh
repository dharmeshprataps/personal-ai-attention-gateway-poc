#!/usr/bin/env bash
# Extract evenly sampled JPEG frames from every MP4 under a directory.
#
# Usage:
#   ./scripts/extract-video-frames.sh
#   ./scripts/extract-video-frames.sh --fps 2 --quality 3 INPUT_DIR OUTPUT_DIR
#
# Defaults: INPUT_DIR=downloads/instagram, OUTPUT_DIR=downloads/instagram-frames,
#           one frame per second, JPEG quality 2 (high).

set -euo pipefail

fps=1
quality=2
input_dir="downloads/instagram"
output_dir="downloads/instagram-frames"

usage() {
  sed -n '1,9p' "$0" | sed 's/^# \?//'
}

while (($#)); do
  case "$1" in
    -h|--help)
      usage
      exit 0
      ;;
    --fps)
      fps="${2:?Missing rate after --fps}"
      shift 2
      ;;
    --quality)
      quality="${2:?Missing JPEG quality after --quality}"
      shift 2
      ;;
    *)
      if [[ "$input_dir" == "downloads/instagram" ]]; then
        input_dir="$1"
      elif [[ "$output_dir" == "downloads/instagram-frames" ]]; then
        output_dir="$1"
      else
        echo "Unexpected argument: $1" >&2
        exit 2
      fi
      shift
      ;;
  esac
done

if ! command -v ffmpeg >/dev/null 2>&1; then
  echo "ffmpeg is required. Install it with: brew install ffmpeg" >&2
  exit 127
fi

if [[ ! -d "$input_dir" ]]; then
  echo "Input directory does not exist: $input_dir" >&2
  exit 2
fi

input_dir="${input_dir%/}"
output_dir="${output_dir%/}"

find "$input_dir" -type f -name '*.mp4' -print0 |
  while IFS= read -r -d '' video; do
    relative_path="${video#"$input_dir"/}"
    frame_dir="$output_dir/${relative_path%.mp4}"

    if [[ -d "$frame_dir" ]] && find "$frame_dir" -type f -name 'frame_*.jpg' -print -quit | grep -q .; then
      echo "Skipping existing frames: $frame_dir"
      continue
    fi

    mkdir -p "$frame_dir"
    echo "Extracting $video -> $frame_dir"
    ffmpeg -nostdin -hide_banner -loglevel error -i "$video" \
      -vf "fps=$fps" -q:v "$quality" "$frame_dir/frame_%06d.jpg"
  done
