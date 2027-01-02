#!/usr/bin/env bash
# Lets PCPanel and whatever runs the jobs record audio on a GitHub macOS image, where nobody can answer macOS's question.
# Only works with System Integrity Protection off, as it is there. Never run it on a Mac of your own.
set -euo pipefail

test "${GITHUB_ACTIONS:-}" = true || { echo "Only for GitHub's runners" >&2; exit 1; }

for db in "$HOME/Library/Application Support/com.apple.TCC/TCC.db" "/Library/Application Support/com.apple.TCC/TCC.db"; do
  # The image already lets the programs that run the jobs use the microphone; PCPanel.app goes by its bundle id.
  sudo sqlite3 "$db" "
    insert or replace into access (service, client, client_type, auth_value, auth_reason, auth_version, indirect_object_identifier_type, indirect_object_identifier, flags)
      select 'kTCCServiceAudioCapture', client, client_type, 2, 3, 1, 0, 'UNUSED', 0 from access where service = 'kTCCServiceMicrophone' and auth_value = 2;
    insert or replace into access (service, client, client_type, auth_value, auth_reason, auth_version, indirect_object_identifier_type, indirect_object_identifier, flags)
      values ('kTCCServiceAudioCapture', 'com.getpcpanel.PCPanel', 0, 2, 3, 1, 0, 'UNUSED', 0),
             ('kTCCServiceMicrophone', 'com.getpcpanel.PCPanel', 0, 2, 3, 1, 0, 'UNUSED', 0);"
done
sudo killall tccd || true
