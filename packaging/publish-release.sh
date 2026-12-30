#!/usr/bin/env bash
# Publishes one GitHub release: as a draft first, which nobody sees, and for everyone only once its files are on it and
# installs can update to it (update-notes.py check). So a release that went wrong is never offered, and one that is published
# is complete, which is what GitHub's immutable releases ask for.
#
# Usage:  publish-release.sh <kind> <signed> <tag> <title> <notes file> <file>...
#         <kind>    latest      a stable release that takes the Latest badge
#                   stable      a stable release of an older line, which leaves the badge where it is
#                   prerelease  a development build
#         <signed>  true when the notes hold an update manifest, which is then checked
# Needs GITHUB_TOKEN, GITHUB_REPOSITORY and GITHUB_SHA, the commit a new tag is made at.
set -euo pipefail

usage="usage: publish-release.sh <kind> <signed> <tag> <title> <notes file> <file>..."
[ $# -ge 6 ] || { echo "$usage" >&2; exit 2; }
kind=$1 signed=$2 tag=$3 title=$4 notes=$5
shift 5
case "$kind" in
  latest) prerelease=false make_latest=true ;;
  stable) prerelease=false make_latest=false ;;
  prerelease) prerelease=true make_latest=false ;;
  *) echo "$usage" >&2; exit 2 ;;
esac

here=$(cd "$(dirname "$0")" && pwd)
releases=repos/$GITHUB_REPOSITORY/releases

# <draft>  The ids of the releases with this tag.
ids() {
  gh api "$releases?per_page=100" --jq ".[] | select(.tag_name == \"$tag\" and .draft == $1) | .id"
}

published=$(ids false)
if [ -n "$published" ]; then
  echo "::error::$tag is published already, and a published release is not replaced. Start a new run instead of running this one again." >&2
  exit 1
fi
# What a run that was cut short left behind.
for id in $(ids true); do gh api -X DELETE "$releases/$id" --silent; done

id=$(gh api -X POST "$releases" -f "tag_name=$tag" -f "target_commitish=$GITHUB_SHA" -f "name=$title" -F "body=@$notes" \
  -F draft=true -F "prerelease=$prerelease" --jq .id)
gh release upload "$tag" "$@" --repo "$GITHUB_REPOSITORY"

if [ "$signed" = true ]; then
  release=$(mktemp)
  # GitHub works out the hash of a file that was just uploaded in its own time.
  for attempt in 1 2 3 4 5 6; do
    gh api "$releases/$id" > "$release"
    if python3 "$here/update-notes.py" check "$release"; then break; fi
    if [ "$attempt" = 6 ]; then echo "::error::$tag stays an unpublished draft." >&2; exit 1; fi
    sleep "${CHECK_PAUSE:-10}"
  done
fi

gh api -X PATCH "$releases/$id" -F draft=false -f "make_latest=$make_latest" --silent
echo "Published $tag."
