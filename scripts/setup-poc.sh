#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ -f .env ]]; then
  echo ".env already exists; leaving it unchanged."
  exit 0
fi
API_TOKEN="$(openssl rand -hex 32)"
MCP_PATH_SECRET="$(openssl rand -hex 32)"
cat > .env <<ENV
PORT=8787
API_TOKEN=${API_TOKEN}
MCP_PATH_SECRET=${MCP_PATH_SECRET}
SUBSCRIPTION_FILE=./data/subscriptions.json
SKIP_CALLBACK_VERIFICATION=0
SUBSCRIPTION_TTL_MS=86400000
NOTIFICATION_EVENT_TTL_MS=300000
ENV
chmod 600 .env
cat <<OUT
Created .env

Android API token:
${API_TOKEN}

ChatGPT MCP path secret:
${MCP_PATH_SECRET}

After you start ngrok, use:
  Android Gateway URL: https://<your-ngrok-host>
  ChatGPT MCP URL:     https://<your-ngrok-host>/mcp/${MCP_PATH_SECRET}
OUT
