set -euo pipefail
arch=$(uname -m); work=$RUNNER_TEMP/up; mkdir -p "$work/dist"
app() { # <folder> <version>
  mkdir -p "$1/PCPanel.app/Contents/MacOS"; cp target/*-runner "$1/PCPanel.app/Contents/MacOS/PCPanel"
  cat > "$1/PCPanel.app/Contents/Info.plist" <<P
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleName</key><string>PCPanel</string><key>CFBundleIdentifier</key><string>com.getpcpanel.PCPanel</string>
<key>CFBundleVersion</key><string>$2</string><key>CFBundleShortVersionString</key><string>$2</string>
<key>CFBundleExecutable</key><string>PCPanel</string><key>CFBundlePackageType</key><string>APPL</string>
<key>LSMinimumSystemVersion</key><string>12.0</string><key>LSUIElement</key><true/>
</dict></plist>
P
  codesign --force --sign - "$1/PCPanel.app"
}
api() { curl -sS -m 300 "$@"; }
pid() { pgrep -f '/Applications/PCPanel.app/Contents/MacOS/PCPanel' | head -1 || true; }
version() { plutil -extract CFBundleVersion raw /Applications/PCPanel.app/Contents/Info.plist; }
up() { for i in $(seq 1 120); do [ "$(api -o /dev/null -w '%{http_code}' http://127.0.0.1:7654/api/platform 2>/dev/null || true)" = 200 ] && return 0; sleep 1; done; echo "PCPanel is not up"; return 1; }
stop() { api -X POST http://127.0.0.1:7654/api/system/quit || true; for i in $(seq 1 60); do [ -z "$(pid)" ] && return 0; sleep 1; done; echo "did not quit"; return 1; }
restarted() { # <old pid> <version>
  for i in $(seq 1 90); do p=$(pid); [ -n "$p" ] && [ "$p" != "$1" ] && break; sleep 1; done
  [ -n "$p" ] && [ "$p" != "$1" ] || { echo "FAIL: not restarted"; exit 1; }
  up; [ "$(version)" = "$2" ] || { echo "FAIL: version $(version)"; exit 1; }
  ! ls -A /Applications | grep pcpanel-update || { echo "FAIL: left behind"; exit 1; }
  ! hdiutil info | grep pcpanel-update || { echo "FAIL: still mounted"; exit 1; }
  codesign --verify --deep --strict /Applications/PCPanel.app
  echo "OK: pid $1 -> $p, version $2"
}
old() { rm -rf /Applications/PCPanel.app; app /Applications old; }

app "$work/new" 3.1
dmg=$work/dist/PCPanel-3.1-$arch.dmg
for i in 1 2 3 4 5; do hdiutil create -volname PCPanel -srcfolder "$work/new" -ov -format UDZO "$dmg" && break; sleep $((i*5)); done
for f in setup.exe x86_64.AppImage arm64.dmg x86_64.dmg; do [ -f "$work/dist/PCPanel-3.1-$f" ] || echo x > "$work/dist/PCPanel-3.1-$f"; done
UPDATE_SIGNING_KEY="$(cat "$RUNNER_TEMP/update.pem")" bash packaging/sign-update-manifest.sh "$work/dist" 3.1 v3.1
python3 - "$work/dist" "$arch" <<'P'
import base64, json, sys
d, arch = sys.argv[1:]
m = base64.b64encode(open(d + '/update-manifest.json', 'rb').read()).decode(); s = open(d + '/update-manifest.json.sig').read().strip()
name = f'PCPanel-3.1-{arch}.dmg'
json.dump([dict(id=1, tag_name='v3.1', name='v3.1', html_url='', prerelease=False, body=f'x\n<!-- pcpanel-update-manifest {m} {s} -->',
  assets=[dict(name=name, browser_download_url='http://127.0.0.1:8099/' + name)])], open(d + '/releases', 'w'))
P
(cd "$work/dist" && exec python3 -m http.server 8099 --bind 127.0.0.1) > "$RUNNER_TEMP/server.log" 2>&1 &
sleep 2
launchctl setenv PCPANEL_HTTP_REQUIRE_SESSION false

echo "== 1: opened from Applications"
old; open /Applications/PCPanel.app; up
api http://127.0.0.1:7654/api/platform; echo
api http://127.0.0.1:7654/api/platform | grep -q '"autoUpdate":true' || { echo "FAIL: not supported"; exit 1; }
p=$(pid); api -X POST http://127.0.0.1:7654/api/system/update; echo; restarted "$p" 3.1

echo "== 2: started by a LaunchAgent"
stop; old; agent=~/Library/LaunchAgents/com.getpcpanel.PCPanel.plist; mkdir -p ~/Library/LaunchAgents
cat > "$agent" <<P
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict><key>Label</key><string>com.getpcpanel.PCPanel</string>
<key>ProgramArguments</key><array><string>/Applications/PCPanel.app/Contents/MacOS/PCPanel</string><string>quiet</string></array>
<key>RunAtLoad</key><true/><key>KeepAlive</key><dict><key>SuccessfulExit</key><false/></dict></dict></plist>
P
launchctl bootstrap gui/$(id -u) "$agent"; up
p=$(pid); api -X POST http://127.0.0.1:7654/api/system/update; echo; restarted "$p" 3.1
launchctl bootout gui/$(id -u)/com.getpcpanel.PCPanel || true

echo "== 3: a changed download"
stop; old; printf x >> "$dmg"; open /Applications/PCPanel.app; up; p=$(pid)
answer=$(api -X POST http://127.0.0.1:7654/api/system/update); echo "$answer"
echo "$answer" | grep -q "damaged or was changed"
sleep 5; [ "$(pid)" = "$p" ] && [ "$(version)" = old ] && ! ls -A /Applications | grep pcpanel-update
echo "OK: refused, and the old one still runs"; stop
