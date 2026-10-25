#!/usr/bin/env bash
# Deploy the local Instagram page and worker outside macOS's protected Downloads folder.

set -euo pipefail

source_root="$(cd -- "$(dirname -- "$0")/.." && pwd)"
runtime_root="/Users/dharmesh/Library/Application Support/InstagramMediaQueue"
launch_dir="/Users/dharmesh/Library/LaunchAgents"
account_uid="$(id -u)"
page_label="com.personal-ai-attention-gateway.instagram-page"
worker_label="com.personal-ai-attention-gateway.instagram-worker"

launchctl bootout "gui/$account_uid/$page_label" 2>/dev/null || true
launchctl bootout "gui/$account_uid/$worker_label" 2>/dev/null || true

mkdir -p "$runtime_root/scripts" "$runtime_root/logs" "$runtime_root/data" "$launch_dir"
rm -rf "$runtime_root/src" "$runtime_root/.venv" "$runtime_root/node_modules"
cp -R "$source_root/src" "$runtime_root/src"
cp -R "$source_root/.venv" "$runtime_root/.venv"
cp -R "$source_root/node_modules" "$runtime_root/node_modules"
cp "$source_root/package.json" "$source_root/.env" "$source_root/.env.instagram.local" "$runtime_root/"
cp "$source_root/scripts/start-public-link-page.sh" "$source_root/scripts/process-instagram-media.sh" "$source_root/scripts/run-instagram-worker.sh" "$source_root/scripts/instagram-browser-session.mjs" "$source_root/scripts/download-instagram-videos.sh" "$source_root/scripts/download-instagram-images.py" "$source_root/scripts/extract-video-frames.sh" "$source_root/scripts/organize-instagram-media.sh" "$runtime_root/scripts/"
chmod 700 "$runtime_root/scripts"/*.sh "$runtime_root/scripts"/*.py

cat > "$launch_dir/$page_label.plist" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>Label</key><string>$page_label</string>
  <key>ProgramArguments</key><array><string>$runtime_root/scripts/start-public-link-page.sh</string></array>
  <key>WorkingDirectory</key><string>$runtime_root</string>
  <key>RunAtLoad</key><true/><key>KeepAlive</key><true/>
  <key>EnvironmentVariables</key><dict><key>PATH</key><string>/opt/homebrew/bin:/usr/bin:/bin</string></dict>
  <key>StandardOutPath</key><string>$runtime_root/logs/instagram-page.log</string>
  <key>StandardErrorPath</key><string>$runtime_root/logs/instagram-page.log</string>
</dict></plist>
EOF

cat > "$launch_dir/$worker_label.plist" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>Label</key><string>$worker_label</string>
  <key>ProgramArguments</key><array><string>$runtime_root/scripts/process-instagram-media.sh</string></array>
  <key>WorkingDirectory</key><string>$runtime_root</string>
  <key>StartInterval</key><integer>300</integer><key>RunAtLoad</key><true/>
  <key>EnvironmentVariables</key><dict><key>PATH</key><string>/opt/homebrew/bin:/usr/bin:/bin</string><key>INSTAGRAM_RUNTIME_DIR</key><string>$runtime_root</string></dict>
  <key>StandardOutPath</key><string>$runtime_root/logs/instagram-launchd.log</string>
  <key>StandardErrorPath</key><string>$runtime_root/logs/instagram-launchd.log</string>
</dict></plist>
EOF

launchctl bootstrap "gui/$account_uid" "$launch_dir/$page_label.plist"
launchctl bootstrap "gui/$account_uid" "$launch_dir/$worker_label.plist"
echo "Instagram runtime installed at $runtime_root"
