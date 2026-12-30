#!/usr/bin/env bash
# Resolve the release a CI build publishes as, and which channels it feeds, from the ref being built.
#
# Every build is a release of its own, under a tag that is never used again:
#
#   v<version>                 a stable release
#   snapshot-<version>         a build of the development line (main, releases/**)
#   test-<branch>-<version>    a build of any other branch, for whoever downloads it; no install updates itself to it
#
# The app picks what to update to from the list of releases (ReleaseChoice), so no tag has to stand for "the newest".
#
# Emits KEY=VALUE lines for the caller to append to $GITHUB_OUTPUT, so the rule lives in ONE place instead of being
# re-implemented in the AppImage, Flatpak and publish jobs:
#
#   isRelease          true for a vX.Y.Z tag, false otherwise
#   isNewest           true when this release is the highest released version (false for development builds)
#   tag                the tag this build is published under
#   tagPrefix          the tag without the version, for finding the line's older builds; empty for a release
#   zsyncTag           what the AppImage bakes as its update source, for other tools than PCPanel itself: `latest`
#                      (GitHub's newest non-prerelease) for the newest release, else its own tag
#   mirrorToSnapshot   true when the Flatpak repo's snapshot ref takes this build as well as its stable ref
#   feedsSharedChannel true when real users get this build: the newest release and the development line
#
# isNewest gates the "Latest" badge and the Flatpak refs, so a patch of an older line (2.0.86 once 2.1 is out) claims neither.
#
# Usage:  bash packaging/ci-channel.sh [ref] [newest-tag] [run-number]
#         defaults to $GITHUB_REF, the highest v* tag known to git and $GITHUB_RUN_NUMBER
set -euo pipefail

REF="${1:-${GITHUB_REF:-}}"
NEWEST_TAG="${2:-}"
RUN="${3:-${GITHUB_RUN_NUMBER:-0}}"

# <prefix> <feeds the shared channel>
development_build() {
    local version
    version=$(bash "$(dirname "${BASH_SOURCE[0]}")/ci-version.sh" "$REF" "$RUN" | sed -n 's/^version=//p')
    echo "isRelease=false"
    echo "isNewest=false"
    echo "tag=$1${version}"
    echo "tagPrefix=$1"
    echo "zsyncTag=$1${version}"
    echo "mirrorToSnapshot=false"
    echo "feedsSharedChannel=$2"
}

case "$REF" in
    refs/tags/v*)
        tag="${REF#refs/tags/}"
        # Same rule as ci-version.sh: git allows nearly anything in a tag.
        case "$tag" in
            v[0-9]*) ;;
            *) echo "error: '$REF' is not a release tag (v<version>)" >&2; exit 1 ;;
        esac
        case "$tag" in
            *[!A-Za-z0-9._-]*) echo "error: '$REF' holds characters a version cannot have" >&2; exit 1 ;;
        esac
        newest="${NEWEST_TAG:-$(git tag -l 'v[0-9]*' | sort -V | tail -1)}"
        echo "isRelease=true"
        echo "tag=${tag}"
        echo "tagPrefix="
        if [ "$tag" = "$newest" ]; then
            echo "isNewest=true"
            echo "zsyncTag=latest"
            echo "mirrorToSnapshot=true"
            echo "feedsSharedChannel=true"
        else
            echo "isNewest=false"
            echo "zsyncTag=${tag}"
            echo "mirrorToSnapshot=false"
            echo "feedsSharedChannel=false"
        fi
        ;;
    refs/heads/main|refs/heads/releases/*)
        development_build snapshot- true
        ;;
    *)
        branch="${REF#refs/heads/}"
        development_build "test-$(printf '%s' "$branch" | LC_ALL=C tr -c 'A-Za-z0-9._-' '-')-" false
        ;;
esac
