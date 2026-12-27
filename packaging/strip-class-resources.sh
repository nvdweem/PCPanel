#!/usr/bin/env bash
# Takes the class files out of the native-image metadata: the tracing agent records about 800 of them as resources (the
# mocking library reads the class bytes of what it mocks), and every one would be embedded in the image. Nothing reads a
# class file as a resource at run time. CI runs this after the agent has merged what it saw, before the native build.
#   strip-class-resources.sh [reachability-metadata.json]
set -euo pipefail
file="${1:-src/main/resources/META-INF/native-image/reachability-metadata.json}"
count() { jq '[.resources[]? | select((.glob // "") | endswith(".class"))] | length' "$file"; }
before=$(count)
tmp="$file.tmp"
jq --indent 2 'if .resources then .resources |= map(select((.glob // "") | endswith(".class") | not)) else . end' "$file" > "$tmp"
mv "$tmp" "$file"
echo "stripped=${before//$'\r'/}"
