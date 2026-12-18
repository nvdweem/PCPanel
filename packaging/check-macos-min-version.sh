#!/usr/bin/env bash
# Fails when a Mach-O file needs a newer macOS than a .app bundle's LSMinimumSystemVersion: every Mach-O
# in the bundle, and every object in the library folders given after it (GraalVM's C libraries, which are
# linked into the binary, so the binary's own header cannot show what they need).
# macOS refuses to start a binary whose recorded minimum (LC_BUILD_VERSION minos) is newer than itself,
# whatever Info.plist says, and code built for a newer macOS may call what an older one lacks.
#
#   packaging/check-macos-min-version.sh target/PCPanel.app "$JAVA_HOME/lib/svm/clibraries"
set -euo pipefail

app=${1:?usage: $0 <path/to/App.app> [library folder...]}
shift
want=$(/usr/libexec/PlistBuddy -c 'Print :LSMinimumSystemVersion' "$app/Contents/Info.plist")

# 1 when version $1 is newer than version $2 (dotted numbers, missing parts count as 0).
newer() {
  awk -v a="$1" -v b="$2" 'BEGIN {
    n = split(a, x, "."); m = split(b, y, "."); k = n > m ? n : m
    for (i = 1; i <= k; i++) { if (x[i] + 0 > y[i] + 0) { print 1; exit } if (x[i] + 0 < y[i] + 0) { print 0; exit } }
    print 0 }'
}

# The minimum macOS of every Mach-O in a file, one line each: one per architecture, or per archive member.
# LC_BUILD_VERSION carries "minos X", the older LC_VERSION_MIN_MACOSX "version X".
minimums() {
  otool -l "$1" 2>/dev/null | awk '/cmd LC_BUILD_VERSION/ {m = 1} /cmd LC_VERSION_MIN_MACOSX/ {v = 1}
      m && $1 == "minos" {print $2; m = 0} v && $1 == "version" {print $2; v = 0}'
}

# Prints the highest minimum of a file, or nothing for a file that is no Mach-O.
highest() {
  local top="" min
  for min in $(minimums "$1"); do
    if [ -z "$top" ] || [ "$(newer "$min" "$top")" = 1 ]; then top=$min; fi
  done
  echo "$top"
}

checked=0
bad=0
check() { # <file> <label>
  local min
  min=$(highest "$1")
  [ -n "$min" ] || return 0
  checked=$((checked + 1))
  if [ "$(newer "$min" "$want")" = 1 ]; then
    echo "::error::$2 needs macOS $min, but the app declares $want (LSMinimumSystemVersion)"
    bad=1
  else
    echo "$2: needs macOS $min (app declares $want)"
  fi
}

while IFS= read -r -d '' f; do
  if file -b "$f" | grep -q 'Mach-O'; then check "$f" "${f#"$app/"}"; fi
done < <(find "$app/Contents" -type f -print0)
if [ "$checked" = 0 ]; then
  echo "::error::no Mach-O minimum version found in $app"
  exit 1
fi

for dir in "$@"; do
  if [ ! -d "$dir" ]; then
    echo "$dir: not present"
    continue
  fi
  while IFS= read -r -d '' f; do
    check "$f" "$f"
  done < <(find "$dir" -type f \( -name '*.a' -o -name '*.o' -o -name '*.dylib' \) -print0)
done

exit "$bad"
