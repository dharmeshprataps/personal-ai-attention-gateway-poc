#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ ! -f .env ]]; then echo "Run scripts/setup-poc.sh first" >&2; exit 1; fi
set -a
source .env
set +a
BASE_URL="${1:-http://127.0.0.1:${PORT:-8787}}"
TEXT="${2:-POC IMPORTANT: test event from the gateway}"
curl -sS -X POST "${BASE_URL}/v1/events/ingest" \
  -H "Authorization: Bearer ${API_TOKEN}" \
  -H 'Content-Type: application/json' \
  -d "$(python3 - <<PY
import json
print(json.dumps({
  'channel':'poc',
  'kind':'notification',
  'device_id':'manual-test',
  'preview':'''${TEXT}''',
  'allowed_actions':['INTERRUPT','DEFER','DROP'],
  'ttl_ms':300000
}))
PY
)"
echo
