#!/usr/bin/env bash
# Checks PCPanel's script in KWin in real, screenless KWin sessions, in containers of their own (docker needed; nothing
# on this computer changes). Usage: src/test/kde/run.sh [fedora release...]; without one, Plasma 5 and the newest.
# Compile first: ./mvnw test-compile -Dquarkus.native.enabled=false
set -eu
cd "$(dirname "$0")/../../.."
jdk=${JAVA_HOME:?set JAVA_HOME to the JDK PCPanel is built with}
m2=${MAVEN_REPOSITORY:-$HOME/.m2/repository}
[ $# -gt 0 ] || set -- 39 45
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
./mvnw -q dependency:build-classpath -Dmdep.outputFile="$work/cp" -Dmdep.includeScope=test
cp="/repo/target/classes:/repo/target/test-classes:$(sed "s#$m2#/m2#g" "$work/cp")"

check() {
    timeout 180 docker run --rm --network none -e CP="$cp" -v "$jdk:/jdk:ro" -v "$m2:/m2:ro" -v "$PWD/target:/repo/target:ro" \
        -v "$PWD/src/test/gnome:/gnome:ro" -v "$PWD/src/test/kde:/kde:ro" "pcpanel-kde:$1" bash /kde/session.sh
}
status=0
pids=()
for release in "$@"; do docker build -q --build-arg FEDORA="$release" -t "pcpanel-kde:$release" src/test/kde > "$work/build" 2>&1 || { cat "$work/build"; exit 1; }; done
for release in "$@"; do (check "$release" > "$work/$release.log" 2>&1) & pids+=($!); done
for release in "$@"; do
    echo "== Fedora $release"
    if wait "${pids[0]}"; then
        grep -E '^(ok|GNOME|kwin)' "$work/$release.log"
    else
        status=1
        cat "$work/$release.log"
    fi
    pids=("${pids[@]:1}")
done
exit $status
