#!/usr/bin/env bash
# Starts the gateway with the protected public Instagram-link submission page enabled.
set -euo pipefail
script_dir="$(cd -- "$(dirname -- "$0")" && pwd)"
project_root="$(cd -- "$script_dir/.." && pwd)"
cd "$project_root"
exec node --env-file=.env --env-file-if-exists=.env.instagram.local src/server.mjs
