#!/usr/bin/env python3
"""Keeps the signed update manifest (sign-update-manifest.sh) in a release's notes, where the app reads it (UpdateManifest.inNotes).

It is one HTML comment, which GitHub and pcpanel.app don't show. It is base64, so nothing in it depends on line endings.

  add <notes file> <manifest> <title> <tag>...
      Adds <manifest> and <manifest>.sig to the notes, and proves that the release could be installed from the result.
      Does nothing without a manifest: such a build is unsigned, which sign-update-manifest.sh already decided about.
  check <release.json>
      Proves that a published release (GitHub's API) can be installed: signature, tag, title and every signed file.
  restore <release.json> <event.json> <notes file>
      Writes the release's notes with the manifest put back from the notes before the edit (GitHub's `release` event), and
      writes nothing when it is still there.

Needs OpenSSL 3. TRUSTED_KEYS_FILE replaces UpdateSource.java in tests.
"""
import base64
import binascii
import json
import os
import re
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
TRUSTED = os.environ.get("TRUSTED_KEYS_FILE") or os.path.join(HERE, "../src/main/java/com/getpcpanel/util/version/UpdateSource.java")
BLOCK = re.compile(r"<!-- pcpanel-update-manifest ([A-Za-z0-9+/=]+) ([A-Za-z0-9+/=]+) -->")
# Also what is left of a block that was cut into, as long as its end is there.
REMAINS = re.compile(r"\s*<!--\s*pcpanel-update-manifest\b[^>]*-->")
# GitHub refuses longer notes, and an update channel's old release is gone by then.
MAX_NOTES = 125_000


class Problem(Exception):
    pass


def read(path):
    with open(path, encoding="utf-8", newline="") as file:
        return file.read()


def write(path, text):
    with open(path, "w", encoding="utf-8", newline="") as file:
        file.write(text)


def is_signed(manifest, signature):
    with open(TRUSTED, encoding="utf-8") as file:
        keys = re.findall(r'"(MCowBQYDK2VwAyEA[A-Za-z0-9+/=]+)"', file.read())
    with tempfile.TemporaryDirectory() as work:
        paths = [os.path.join(work, name) for name in ("manifest", "signature", "key")]
        for key in keys:
            for path, contents in zip(paths, (manifest, signature, base64.b64decode(key))):
                with open(path, "wb") as file:
                    file.write(contents)
            if subprocess.run(["openssl", "pkeyutl", "-verify", "-rawin", "-pubin", "-keyform", "DER", "-inkey", paths[2],
                               "-in", paths[0], "-sigfile", paths[1]], capture_output=True).returncode == 0:
                return True
    return False


def manifest_in(notes, tag):
    """The manifest the app would find in the notes, which must be signed and for this tag."""
    blocks = BLOCK.findall(notes)
    if len(blocks) != 1:
        raise Problem(f"the notes hold {len(blocks)} update manifests instead of one")
    try:
        manifest, signature = (base64.b64decode(part, validate=True) for part in blocks[0])
    except binascii.Error:
        raise Problem("the update manifest in the notes is damaged") from None
    if not is_signed(manifest, signature):
        raise Problem("the update manifest in the notes is not signed with a key the app trusts")
    manifest = json.loads(manifest)
    if tag not in manifest["tags"]:
        raise Problem(f"the update manifest is for {', '.join(manifest['tags'])}, not for {tag}")
    return manifest


def check_title(manifest, title):
    """The app takes a release's version from its title and refuses a manifest of another one (UpdateManifest.requireFor)."""
    version = manifest["version"]
    found = re.search(r"v?([\d.]+)(-\S*)?", title)
    number, suffix = (found.group(1), found.group(2) or "") if found else ("", "")
    if "v" + version in manifest["tags"]:
        fits = number == version and not suffix
    else:
        build = re.search(r"\((\d+)\)", title)
        fits = suffix == "-SNAPSHOT" and build is not None and f"{number}.{build.group(1)}" == version
    if not fits:
        raise Problem(f"the title '{title}' does not give version {version}, so the app would refuse the update")


def check_release(release):
    tag = release["tag_name"]
    manifest = manifest_in(release.get("body") or "", tag)
    check_title(manifest, release.get("name") or "")
    assets = {asset["name"]: asset for asset in release["assets"]}
    for file in manifest["files"]:
        if file.get("tag", tag) != tag:
            continue
        asset = assets.get(file["name"])
        if asset is None:
            raise Problem(f"{file['name']} is missing from the release")
        if asset["size"] != file["size"] or asset.get("digest") != "sha256:" + file["sha256"]:
            raise Problem(f"{file['name']} is another file than the one that was signed")


def add(notes_file, manifest_file, title, *tags):
    if not os.path.exists(manifest_file):
        print("No update manifest: the release notes stay without one.")
        return
    with open(manifest_file, "rb") as file:
        manifest = base64.b64encode(file.read()).decode()
    block = f"<!-- pcpanel-update-manifest {manifest} {read(manifest_file + '.sig').strip()} -->"
    notes = read(notes_file).rstrip() + "\n\n" + block + "\n"
    if len(notes) > MAX_NOTES:
        raise Problem(f"the release notes are {len(notes)} characters long, and GitHub takes {MAX_NOTES}")
    for tag in tags:
        check_title(manifest_in(notes, tag), title)
    write(notes_file, notes)
    # The log is where to find it again should the release's notes ever lose it.
    print("Added to the release notes:\n" + block)


def restore(release_file, event_file, notes_file):
    release = json.loads(read(release_file))
    tag, notes = release["tag_name"], release.get("body") or ""
    try:
        manifest_in(notes, tag)
        print("The update manifest is still in the release notes.")
        return
    except Problem as problem:
        print(f"::warning::Release {tag}: {problem}.")
    before = json.loads(read(event_file)).get("changes", {}).get("body", {}).get("from") or ""
    # Either can hold it: a block that was pasted twice, or one that this edit removed.
    for source in (notes, before):
        for found in BLOCK.finditer(source):
            try:
                manifest_in(found.group(0), tag)
            except Problem:
                continue
            write(notes_file, REMAINS.sub("", notes).rstrip() + "\n\n" + found.group(0) + "\n")
            print("Put the update manifest back.")
            return
    raise Problem("the update manifest is gone from the notes, also from those before this edit. The log of the build that "
                  "published the release has it, under 'Write the release notes': put that comment back at the end of the notes")


def main(arguments):
    command, *rest = arguments or [""]
    if command == "add" and len(rest) >= 4:
        add(*rest)
    elif command == "check" and len(rest) == 1:
        check_release(json.loads(read(rest[0])))
        print("Installs can update themselves to this release.")
    elif command == "restore" and len(rest) == 3:
        restore(*rest)
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    try:
        main(sys.argv[1:])
    except Problem as e:
        sys.exit(f"::error::{str(e)[:1].upper()}{str(e)[1:]}.")
