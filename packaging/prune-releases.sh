#!/usr/bin/env bash
# Deletes a line's older development builds, with their tags and whatever drafts were left behind.
#
# Usage:  prune-releases.sh <tag prefix> <how many to keep>
#         The line is every release whose tag is the prefix and a version (snapshot-3.0.193), so stable releases, the
#         `latest-snapshot` release and other branches' builds are never touched.
# Needs GITHUB_TOKEN and GITHUB_REPOSITORY.
set -euo pipefail

prefix=${1:?usage: prune-releases.sh <tag prefix> <how many to keep>}
keep=${2:?usage: prune-releases.sh <tag prefix> <how many to keep>}
case "$prefix" in
  snapshot- | test-?*-) ;;
  *) echo "error: '$prefix' is no line of development builds" >&2; exit 2 ;;
esac
[ "$keep" -ge 1 ] || { echo "error: at least one build stays" >&2; exit 2; }

repo=repos/$GITHUB_REPOSITORY
# "<build number> <id> <draft> <tag>", newest build first. The last part of the version is the number of the run.
builds=$(gh api --paginate "$repo/releases?per_page=100" --jq '.[] | "\(.id) \(.draft) \(.tag_name)"' \
  | while read -r id draft tag; do
      version=${tag#"$prefix"}
      if [ "$version" = "$tag" ] || ! [[ $version =~ ^[0-9]+(\.[0-9]+)+$ ]]; then continue; fi
      echo "${version##*.} $id $draft $tag"
    done | sort -k1,1nr)

kept=0
while read -r _ id draft tag; do
  [ -n "$id" ] || continue
  if [ "$draft" = false ] && [ "$kept" -lt "$keep" ]; then kept=$((kept + 1)); continue; fi
  gh api -X DELETE "$repo/releases/$id" --silent
  if [ "$draft" = false ]; then gh api -X DELETE "$repo/git/refs/tags/$tag" --silent || echo "::warning::Tag $tag could not be deleted."; fi
  echo "Deleted $tag."
done <<< "$builds"
