---
name: Bug report
about: Create a report to help us improve
title: ''
labels: 'bug'
assignees: ''
---

<!--
The application can write this report for you, with the logs and settings already
collected: press the bug button next to the settings gear in the header, or pick
"Report a problem" from the tray menu. It asks what happened, opens a new issue with
the answers and the version already written in, and opens the folder holding a
diagnostics bundle — you attach that zip by dragging it into the comment box.
The bundle is redacted — passwords and tokens are blanked before it is written.
-->

**Describe the bug:**

A clear and concise description of what the bug is.

**Steps to reproduce:**

Steps to reproduce the issue.

**Expected behavior:**

A clear and concise description of what you expected to happen.

**Version:**

The version from the bottom of the application window, e.g. `2.0.90` or `2.0.91.105`.

**Additional context:**

Windows, macOS or Linux, which controller you use (brand and model, and for a MIDI controller its template),
and anything else that seems relevant.

**Diagnostics bundle:**

Attach the zip from the bug button described above. Without it, expect to be asked for
`logs/logging.log` from the data folder — `%USERPROFILE%\.pcpanel` on Windows,
`~/.config/pcpanel` (or `~/.pcpanel`, on upgrades from older versions) on Linux.
