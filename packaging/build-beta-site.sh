#!/usr/bin/env bash
# Builds beta.pcpanel.app: the pages in packaging/pages as they are in this checkout, for the version being worked on. Its
# download buttons give the newest development build, a line on top says so, and search engines leave it to pcpanel.app.
# Cloudflare Pages runs this on every push to main and serves the folder.
#
# Usage:  bash packaging/build-beta-site.sh <output folder>
set -euo pipefail

out=${1:?usage: build-beta-site.sh <output folder>}
cd "$(dirname "$0")/.."
[ ! -e "$out" ] || { echo "error: $out exists already" >&2; exit 1; }

mkdir -p "$out/img"
cp -r packaging/pages/. "$out/"
cp packaging/icons/app-icon.png "$out/"
cp docs/images/*.png "$out/img/"
printf '/*\n  X-Robots-Tag: noindex\n' > "$out/_headers"

sed -i 's/var BETA = false;/var BETA = true;/' "$out/download/channel.js"
grep -q 'var BETA = true;' "$out/download/channel.js" || { echo "error: channel.js has no BETA switch" >&2; exit 1; }

note='<div class="beta-note">This is the preview of the next version. <a href="https://pcpanel.app/">Go to the regular site</a></div>'
find "$out" -name '*.html' | while read -r page; do
  sed -i "s|^<body>\$|<body>\n$note|" "$page"
  grep -q 'class="beta-note"' "$page" || { echo "error: no <body> line in $page" >&2; exit 1; }
done
echo "Built $(find "$out" -type f | wc -l) files in $out."
