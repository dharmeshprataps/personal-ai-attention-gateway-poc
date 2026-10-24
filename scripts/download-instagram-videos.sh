#!/usr/bin/env bash
# Download public Instagram posts/reels that you own or have permission to save.
#
# Usage:
#   ./scripts/download-instagram-videos.sh examples/instagram-urls.txt
#   ./scripts/download-instagram-videos.sh URL [URL ...]
#   ./scripts/download-instagram-videos.sh --cookies-from-browser chrome URL

set -euo pipefail

output_dir="${INSTAGRAM_DOWNLOAD_DIR:-./downloads/instagram}"
cookie_args=()
urls=()

usage() {
  sed -n '1,10p' "$0" | sed 's/^# \?//'
}

while (($#)); do
  case "$1" in
    -h|--help)
      usage
      exit 0
      ;;
    -o|--output-dir)
      output_dir="${2:?Missing directory after $1}"
      shift 2
      ;;
    --cookies-from-browser)
      cookie_args=(--cookies-from-browser "${2:?Missing browser name after $1}")
      shift 2
      ;;
    *)
      if [[ -f "$1" ]]; then
        while IFS= read -r url || [[ -n "$url" ]]; do
          [[ -z "$url" || "$url" == \#* ]] || urls+=("$url")
        done < "$1"
      else
        urls+=("$1")
      fi
      shift
      ;;
  esac
done

if ((${#urls[@]} == 0)); then
  echo "Pass a URL file or one or more Instagram URLs." >&2
  exit 2
fi

script_dir="$(cd -- "$(dirname -- "$0")" && pwd)"
project_root="$(cd -- "$script_dir/.." && pwd)"
yt_dlp="$project_root/.venv/bin/yt-dlp"

if [[ ! -x "$yt_dlp" ]]; then
  yt_dlp="$(command -v yt-dlp || true)"
fi

if [[ -z "$yt_dlp" ]]; then
  echo "yt-dlp is required. Set up the local environment with:" >&2
  echo "  python3 -m venv .venv && .venv/bin/python -m pip install -U yt-dlp" >&2
  exit 127
fi

mkdir -p "$output_dir"

yt_dlp_args=(
  --continue
  --ignore-errors
  --socket-timeout 20
  --retries 2
  --extractor-retries 2
  --windows-filenames
  --paths "$output_dir"
  --output '%(uploader|unknown)s/%(upload_date>%Y-%m-%d)s_%(id)s_%(title).160B.%(ext)s'
)

yt_dlp_args+=(--no-playlist)

if ((${#cookie_args[@]})); then
  yt_dlp_args+=("${cookie_args[@]}")
fi

"$yt_dlp" "${yt_dlp_args[@]}" "${urls[@]}"
