# PCPanel — Community Edition

Turn the knobs, faders and buttons on your desk into physical controls for everything on your PC:
per-app volume, your microphone, Discord voice, OBS scenes, media playback, keyboard shortcuts and
more. Works with MIDI controllers, USB panels and serial mixers, on Windows, macOS and Linux.

<p align="center">
  <!-- Size the badge by width, not height: GitHub's README sanitizer rewrites height="N" into
       style="height:auto;max-height:Npx", which only caps the image, so a for-the-badge SVG stays at its
       ~28px natural height (small). A hard width scales the SVG proportionally, so it renders large. GitHub
       Pages serves this same HTML raw (no sanitizer), where height would have worked — hence the mismatch. -->
  <a href="https://pcpanel.app/"><img alt="Download and install PCPanel for Windows, macOS or Linux" width="374" src="https://img.shields.io/badge/⬇_Download_%26_Install-2ea043?style=for-the-badge"></a>
</p>

This is free, open-source software **made by volunteers from the community**.
Use the controller you have, or several at once. On one that can answer back, such as the Behringer
X-TOUCH ONE, motor faders move along, buttons light up and displays name what you control. Without a
controller, draw one on your screen and use it with the mouse.

> **PCPanel is the name of this app.** The project is not affiliated with Behringer or with the company that sold devices
> under the same name (formerly getpcpanel.com). Its version numbering is its own: it started at 1.0 from a fork of that
> company's 2.2.1 software.

![The app with a PCPanel Pro, laid out on screen as it sits on the desk, and two MIDI controllers in the list](docs/images/main-window.png)

## What it does

A desk controller has knobs, faders and buttons, often with lights, but on its own it does nothing
to your PC. This app is the brain that decides what each control should do.

You bind each knob, fader and button to an action, and the app translates physical movement into
real changes on your system in real time:

- **Per-application volume** — give Discord, Spotify, your game and your browser each their own
  physical knob. Mute with a button press, or press a button to choose another playing app for a dial.
- **Device & default-output control** — set the volume of any output/input device, toggle mute, or
  flip the Windows default playback device from a button.
- **"Focused app" volume** — one knob that always controls whatever window you're currently using.
- **Media & keyboard** — play/pause/skip, send any keystroke or shortcut combo, launch or close a
  program.
- **Keyboard shortcuts** — run any action with a key combination, whichever app you are in, with or
  without a controller.
- **Virtual devices** — put faders, knobs and buttons of your own on your screen and use them with the
  mouse. A shortcut or a button opens them on top of your other windows.
- **Feedback on the device** — on a MIDI controller, motor faders, LED rings and meters follow the
  real level, button lights show mute, play or recording, and displays show a name, a level or any
  text you write with `{{ … }}` templates.
- **Banks** — give controls several sets of actions and switch them all with one button, so a fader
  and its mute button go from your game to your chat together.
- **Notifications** — let a control light up or blink for a new message, a flashing taskbar button or
  a live microphone, or show it on a display.
- **RGB lighting** — pick colors per control, with effects and a music visualizer, and a global brightness knob whose
  level follows the dial across every profile.
- **Profiles** — keep different mappings for gaming, streaming and work, and switch between them
  from a button, automatically on app focus, or by turning a single dial through its ranges (a
  "stepped switch"). A **base layer** profile supplies fallback actions, lighting and mute colors
  for any control your other profiles leave unset.
- **Setups** — start a profile from a ready-made setup, or share your own as a file or in the
  [discussions](https://github.com/nvdweem/PCPanel/discussions/categories/templates-and-setups).
  Passwords and tokens are left out.
- **AI agents** — let Claude Code, Codex, Gemini CLI, GitHub Copilot or another agent on your computer set up PCPanel
  for you, through its MCP server (*Settings → Agents (MCP)*). It is off until you switch it on, and you allow each
  agent yourself.
- **Integrations** — drive **OBS** (scenes, source mute/volume, and streaming, recording, virtual
  camera and replay-buffer controls), **Voicemeeter**, SteelSeries **Sonar**, Elgato **Wave Link** (incl. routing the
  focused app's volume to its Wave Link channel), Elgato **Stream Deck** (press its plugins' actions, on Windows) and **Home Assistant** (run any action from a
  button, or map a dial to a value such as a light's brightness or color temperature). Send to
  anything with generic **HTTP request**, **MQTT publish** and **OSC send** actions — a dial maps its
  position into the request via `{{ value }}`.
- **Discord voice** — mute/deafen yourself or locally mute another member, set your mic or output
  volume, step through the people in your voice channel and set how loud you hear each one, join or leave a voice channel, share your screen
  and toggle your camera — all from your knobs and buttons, with the mute color following your live
  Discord state. You register your own free Discord app once (the settings page walks you through it).

An optional on-screen **overlay** briefly shows the level as you turn a knob, and a button can have it
show your whole device with what every control does now. It works on Windows, macOS and Linux. The app
lives in the **system tray** so it stays out of your way, and is light or dark, as your computer is.

Click any control to configure it. Each knob has independent **turn**, **single-press**,
**double-press**, **hold** and **on-release** slots (the last makes push-to-talk easy — unmute on
press, mute on release), each holding as many actions as you like, picked from a categorized menu
covering audio, system and every integration. A response curve shapes how far you turn against how
much changes:

![Configuring a knob: its action slots, with the app volume action opened](docs/images/bind-control.png)

Light a panel with RGB however you like: the whole panel solid, rainbow, wave or breathing, or every
control on its own — a fixed color, a gradient that follows the volume, the live audio level, or a
sensor reading such as CPU load. The on-screen device shows the colors as you set them:

![Choosing a slider's light mode, with the device preview on the left](docs/images/lighting.png)

### Supported controllers

**MIDI controllers.** Click **+** next to your devices, choose *MIDI*, your controller and a template:

- **Behringer X-TOUCH ONE** — its templates are included, for its standard Mackie Control mode and for
  its MidiRel mode, with the motor fader, display, meter, jog wheel and buttons laid out as on the device.
- **Your own controller** — the template builder adds each control you move or press. Lay it out like
  the real device, choose what its lights and displays show, and share the template with others in
  [Templates and setups](https://github.com/nvdweem/PCPanel/discussions/categories/templates-and-setups).

<img src="docs/images/x-touch-one.png" height="420" alt="A Behringer X-TOUCH ONE on screen"> <img src="docs/images/template-builder.png" height="420" alt="A controller laid out in the template builder">

**PCPanel devices.** The **PCPanel Mini**, **Pro** and **RGB** work as soon as you plug them in over USB, with no
drivers to install. The **PCPanel Maple** connects over serial: add it with **+** and pick its port.

**Virtual devices.** No controller at hand? Click **+** and choose *Virtual*, draw your own in the
template builder or start from a template, and use it with the mouse. Its faders move along with your
volumes, and its lights and displays work too.

<img src="packaging/pages/releases/3.0/virtual-device.webp" width="560" alt="A virtual device with displays, knobs, four faders with mute buttons, a jog wheel and media buttons">

**Deej** *(untested)*. The open-source Arduino
[serial volume mixer](https://github.com/omriharel/deej): choose its serial port and each slider takes
the same actions as any other dial. Tried it? Tell us how it went in the
[discussions](https://github.com/nvdweem/PCPanel/discussions).

You can use several devices at once. Have another controller you'd like to use?
[Request support](https://github.com/nvdweem/PCPanel/discussions/new?category=ideas) and tell us what
it is and how it connects.

## Download & install

The easiest way is [**pcpanel.app**](https://pcpanel.app/): it offers the right download for your
system and shows what to do after downloading. [pcpanel.app/releases](https://pcpanel.app/releases/)
lists what changed in each version, with its downloads and the latest development build.

Every file also sits on GitHub's [Releases](https://github.com/nvdweem/PCPanel/releases) page, with
in-progress development builds published there as `snapshot` pre-releases.

| Platform    | Asset                                                 | Notes                                                                                      |
|-------------|-------------------------------------------------------|--------------------------------------------------------------------------------------------|
| **Windows** | `PCPanel-<version>-setup.exe`                         | Recommended. See below.                                                                    |
| **Linux**   | `pcpanel_<version>_amd64.deb` (or Flatpak / AppImage) | See the [Linux guide](https://pcpanel.app/linux/).                                         |
| **macOS**   | `PCPanel-<version>-<arch>.dmg`                        | See the [macOS guide](https://pcpanel.app/mac/). Pick `arm64` for Apple Silicon, `x86_64` for Intel. |

> The `Source code` asset attached to releases is not needed to run the app.

Short links that always fetch the newest version (handy to share; until 3.0 is released they give its development build, and
the stable release with `/?stable` behind them):
[pcpanel.app/download](https://pcpanel.app/download/) (Windows installer on Windows, otherwise the download page),
`/download/windows`, `/download/mac` (Apple Silicon), `/download/mac-intel`, `/download/deb`, `/download/appimage`,
`/download/flatpak`, and `/download/snapshot` (the latest development build's release page).

### Windows

Run `PCPanel-<version>-setup.exe`. It asks whether to install for you only (recommended, no
administrator rights needed, into your user profile under `%LOCALAPPDATA%`) or for all users (into
Program Files). The installer can launch the app when it finishes and offers to start PCPanel
automatically when you sign in to Windows.

To control the volume of apps that run elevated, PCPanel has to run as administrator. Choose **Install for
all users** and tick *Run it as administrator* (set up as a scheduled task); in Program Files, other
programs can't change the files that start with those rights. An update keeps the kind of install you have.
To switch from one kind to the other, uninstall PCPanel first (your settings stay) and run the installer
again.

> **"Windows protected your PC"?** The installer is code-signed (see
> [Code signing policy](#code-signing-policy)), but SmartScreen trusts a signature only once enough
> people have run it, so it may still warn you about a new release. Click **More info → Run anyway**.

### Linux

MIDI controllers work as soon as you plug them in. A PCPanel Pro, Mini or RGB needs a udev rule (granting your user
access to the device's `hidraw` node); the `.deb` installs it for you, and with the **AppImage, Flatpak or a manual
install you add it yourself**. The AppImage and (when installed from the hosted
repository's `.flatpakref`) the Flatpak update themselves in place. Full instructions, including
updating, autostart and Wayland tray setup, are in the [Linux guide](https://pcpanel.app/linux/).

### macOS

Device volume, mute and default-device
switching work, along with per-application and focused-app volume on macOS 14.4 or newer. The app is
ad-hoc signed but not notarized, so macOS asks for a one-time approval before opening it. See the
[macOS guide](https://pcpanel.app/mac/) for installation and required permissions.

## Help & feedback

- **Questions, ideas, or a device you'd like supported?** Start a
  [discussion](https://github.com/nvdweem/PCPanel/discussions).
- **Something broken?** Open an issue on the
  [issue tracker](https://github.com/nvdweem/PCPanel/issues). The issue templates list the
  information that helps most — please be as complete as you can.
- **Coming from the official PCPanel software?** The app offers to import your profile on first launch;
  [here is how](https://pcpanel.app/#migrate) to do it by hand.
- **Want to hack on it?** See [CONTRIBUTING.md](CONTRIBUTING.md) for build and development setup.

## Code signing policy

Free code signing provided by [SignPath.io](https://signpath.io), certificate by
[SignPath Foundation](https://signpath.org).

- Windows releases are signed: `PCPanel.exe`, its audio library `SndCtrl.dll`, and the
  `PCPanel-<version>-setup.exe` installer. Only files built from this repository's source are signed.
- Every release is built from this repository's source by GitHub Actions
  ([`build-and-release.yml`](.github/workflows/build-and-release.yml)); nothing is built or uploaded by
  hand. Each release is approved by an approver before it is signed.
- Committers and reviewers: [nvdweem](https://github.com/nvdweem). Contributions from others arrive as
  pull requests and are reviewed before they are merged.
- Approvers: [nvdweem](https://github.com/nvdweem).

## Privacy

PCPanel has no accounts, analytics or telemetry. Your configuration stays on your computer, in the `.pcpanel` folder
of your user folder (on Linux `~/.config/pcpanel`). It only connects to other
computers in these cases:

- **Update checks:** on startup (unless you turn it off in Settings) it asks GitHub
  (`api.github.com`) whether a newer release exists, and downloads it from GitHub when you choose to
  update. On Linux and macOS, the AppImage, Flatpak and app update from GitHub as well. Nothing about you or your setup
  is sent.
- **Things you set up yourself:** OBS, Voicemeeter, Elgato Wave Link, Elgato Stream Deck, SteelSeries Sonar
  and Discord are reached on your own computer; Discord's sign-in goes to `discord.com`; Home Assistant, MQTT, OSC and the
  *HTTP request* action go to the addresses you enter.
- **AI agents:** an agent you allow reads your setup, without passwords and tokens, and may send it to the company
  behind it. If you let it see live values, that goes for what plays, which app you use and who is on Discord too.
- **Report a problem** only opens a GitHub issue page in your browser with the details filled in; nothing
  is sent until you post it yourself.

The app's web interface only listens on `127.0.0.1`, so other computers can't reach it.

## License

Bundled third-party components keep their own licenses (for example, `kdotool`, shipped with the
Linux artifacts, is Apache-2.0).
