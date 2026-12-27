#!/usr/bin/env bash
# Checks PCPanel's GNOME Shell extension in real GNOME sessions, in containers of their own (docker needed; nothing on
# this computer changes). Usage: src/test/gnome/run.sh [fedora release...], such as 45 or rawhide; without one, every
# release whose GNOME the extension supports. Compile first: ./mvnw test-compile -Dquarkus.native.enabled=false
set -eu
cd "$(dirname "$0")/../../.."
jdk=${JAVA_HOME:?set JAVA_HOME to the JDK PCPanel is built with}
m2=${MAVEN_REPOSITORY:-$HOME/.m2/repository}
[ $# -gt 0 ] || set -- 39 40 41 42 43 44 45
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
./mvnw -q dependency:build-classpath -Dmdep.outputFile="$work/cp" -Dmdep.includeScope=test
cp="/repo/target/classes:/repo/target/test-classes:$(sed "s#$m2#/m2#g" "$work/cp")"

check() {
    timeout 180 docker run --rm --network none -e CP="$cp" -v "$jdk:/jdk:ro" -v "$m2:/m2:ro" -v "$PWD/target:/repo/target:ro" \
        -v "$PWD/src/test/gnome:/gnome:ro" "pcpanel-gnome:$1" bash /gnome/session.sh
}
status=0
pids=()
for release in "$@"; do docker build -q --build-arg FEDORA="$release" -t "pcpanel-gnome:$release" src/test/gnome > "$work/build" 2>&1 || { cat "$work/build"; exit 1; }; done
for release in "$@"; do (check "$release" > "$work/$release.log" 2>&1) & pids+=($!); done
for release in "$@"; do
    wait "${pids[0]}" || { status=1; echo "Fedora $release failed"; }
    pids=("${pids[@]:1}")
    echo "== Fedora $release"
    grep -E '^(ok|FAILED|GNOME)|rror' "$work/$release.log" | grep -v 'dbus-daemon' || true
done
exit $status
