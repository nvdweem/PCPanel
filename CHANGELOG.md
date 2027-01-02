# PCPanel 3.0 opens up to the controller you already have

<!-- Releasenotes without version are included in releases -->

Plug in a MIDI controller and its motor faders move, its buttons light up and its displays tell you what they do. Lights react to whatever you choose, one fader can do the work of ten, and the whole app has a fresh look, in light and dark.

### Your MIDI controller comes alive

Change Spotify's volume on your PC and the fader on your desk moves along. Mute your mic and its button lights up. Displays show what you are controlling, and meters and LED rings follow the sound.

- The **Behringer X-TOUCH ONE** works right away, in Mackie Control and in MidiRel mode
- Any other MIDI controller works with a template of your own
- Works in the installed app on Windows, Linux and macOS

<img src="https://pcpanel.app/releases/3.0/x-touch-one.webp" width="560" alt="A Behringer X-TOUCH ONE drawn in PCPanel, with its fader, displays and lit buttons">

### Draw your own controller

No need to know MIDI. Press *Learn from device*, move every knob and press every button, and PCPanel adds them for you. Then drag them to where they sit on the real thing, add printed labels and pictures, and try the lights and faders while you build. Share the result with others when you're done.

<img src="https://pcpanel.app/releases/3.0/template-builder.webp" width="680" alt="The template builder with a controller being laid out">

### No controller? Use one on your screen

Add a *Virtual* device, draw it yourself or start from a template, and give its faders, knobs and buttons the same actions as any other device. Then use them with the mouse. The faders move along with your volumes, and the lights and displays work too.

Click *Add a shortcut* above it, or give a button of another device the action *Show a virtual device*, and it opens next to your mouse, on top of everything else. The app you work in stays in front while you use it.

<img src="https://pcpanel.app/releases/3.0/virtual-device.webp" width="560" alt="A virtual device floating on the screen, with four faders, mute buttons, displays and a jog wheel">

### A fresh look, light or dark

Everything about a device is now in one place: its picture, its lighting and its profiles. Click a control to see all it does on one page, from turning to pressing, double pressing, holding and letting go. PCPanel follows the light or dark mode of your computer, or stays the way you set it.

<img src="https://pcpanel.app/releases/3.0/light-and-dark.webp" width="680" alt="PCPanel's main window in light and in dark">

### Lights that tell you something

Red when you're muted. Green while someone talks on Discord. Blinking when a message comes in. Every light, display and meter now has one simple list of what it shows and when, and the top line that applies wins. It can react to apps, audio, media, notifications, sensors, the time, OBS, Home Assistant and more.

<img src="https://pcpanel.app/releases/3.0/conditions.webp" width="560" alt="A knob's list of conditions, each with its own color">

### Find any action in seconds

*Next track*, *Start recording*, *Light brightness*: actions are now listed by what they do, ready to use. Type a word and you have it, even with a typo or another name for the same thing. Copy actions from one control to another, or drag them from a single press to a double press.

<img src="https://pcpanel.app/releases/3.0/actions.webp" width="680" alt="The list of actions, grouped by what they work on">

### One fader, many jobs

With **banks** a control has several sets of actions, and one button switches between them. Press F1 and the fader is Spotify, F2 makes it Discord and F3 your game, and the *Mute* button follows along. So do the lights and displays.

<img src="https://pcpanel.app/releases/3.0/banks.webp" width="680" alt="A fader with two banks">

### Let an AI agent set it up

*"Put Spotify on the third knob and make a gaming profile with red lights."* Connect Claude Code, Codex, Gemini CLI, GitHub Copilot or another agent on your computer, and just ask. You decide what it may do: PCPanel asks you before an agent sets up anything that runs on your PC, never shows it your passwords, and *Undo* takes its changes back.

<img src="https://pcpanel.app/releases/3.0/agents.webp" width="680" alt="The settings page where agents are connected">

### And there is more to play with

- **Discord:** step a fader through the people in your voice channel, set how loud you hear each of them, and see who is talking
- **Stream Deck:** press the actions of your Stream Deck plugins from any button (Windows)
- **Home Assistant:** lights, displays and motor faders follow what happens in your home
- **Monitor brightness:** on a knob or slider
- **Sensor lights:** green when your CPU is cool, red when it is hot
- **Choose a dial's app:** press a button, turn the dial through the apps that play sound, and press again to put one on it
- **Setups:** share a whole profile with others, or start from one that comes with PCPanel
- **Overlay:** redrawn, and now on macOS, GNOME and other Linux desktops too

> [!IMPORTANT]
> **Good to know before you update**
>
> - (Windows) Starting PCPanel as administrator now needs an installation for all users, because other programs could replace the files in your own user folder and so get administrator rights. This update may switch PCPanel to a normal start, or it shows a button for it under *Settings → General*. To keep the administrator start, run the installer and choose *Install for all users* (if it says PCPanel is already installed for your account only, uninstall that first). Your settings stay.
> - (Linux, Flatpak) If an update fails with *Can't pull from untrusted non-gpg verified remote*, reinstall PCPanel once as described under [Updating](https://pcpanel.app/linux/#updating). Your settings are kept.
> - Your notification lights move to the control they light up, for every profile. *Change color when muted* is now the line *Is muted* in the same place, and keeps your color.

### Everything that changed

<details>
<summary>MIDI and other controllers</summary>

- **Adding a MIDI controller:** click the **+** next to your devices and pick *MIDI*, the device and a template. A controller is only opened once you add it. One you added in an earlier version gets a template of the controls it learned, with the same names and actions.
- The gear next to a MIDI device, or a right-click on it, edits or changes its template, disconnects, reconnects or removes it.
- **Template builder:** controls snap to the dots and to each other, and can be selected, aligned, spaced and sized together. It has its own undo and redo. Buttons can show an icon and have colors of their own, displays have colors for light and for dark, and rings have as many LEDs as the real one. Changing a control's *Kind* removes the actions the new kind has no place for; *Undo* brings them back.
- **Virtual devices:** click the **+** next to your devices and pick *Virtual*. *Set up* below the device opens a control when you click it. With *Use* you drag, scroll and click the controls themselves, and a right-click opens one.
- **Buttons of a virtual device change with what they do.** Under *Outputs* you choose the icon or text on a button, and another one while something is muted, plays or is otherwise so.
- **Desk mixer** is a template for a virtual device that is ready to use: faders for Spotify, Discord, the app you're in and your browser, with mute buttons, media keys, a clock and the volume of the whole PC. Choose *None* under *Actions* to fill it in yourself.
- **Show a virtual device** is an action for a button or a keyboard shortcut. It opens the device at the mouse, in the middle of the screen or where you last put it, in the size you choose, until the next press, while you hold the button or keys, or until you haven't used it for a while. Drag it by its top edge, and make it larger or smaller by the dots in its corner.
- Templates can be exported, imported and shared in GitHub Discussions. Changing one that comes with the app saves a copy.
- **Outputs** on a control's page holds what a motor fader, LED ring, light, display or meter shows. A display has a field per line, and a ring or meter can show a value of its own.
- **Motor faders** stay put while you touch them, and can go to 0 while what they control is muted.
- **Knobs and encoders** can be pressed, with turning and pressing on one page.
- **Jog wheels and encoders** change volumes and other levels in steps, with a *Change per step* for each action. MQTT, OSC, HTTP and Home Assistant actions go between a lowest and highest value, can wrap around and can read the current value first. A *Stepped switch* steps through its positions.
- **Meters** show how loud something plays: what the fader beside it controls, or an app or audio device you pick.
- **Controls with a second function**, such as the X-TOUCH ONE's *Master*, which turns the fader into a master fader with actions of its own.
- **The X-TOUCH ONE in MidiRel mode** makes *Master*, *Select* and the channel arrows buttons like all others. To choose the mode, hold STOP and press the encoder, turn to `MidiRel`, press the encoder three more times, and pick the template with *Change template*. Your actions stay with their buttons.
- **The music visualizer** also plays on a MIDI device's lights, rings and meters: all of them, only the unassigned ones, or those you pick on the drawing. A PCPanel picks its lights that way too.
- (Linux) A MIDI controller that briefly goes away is connected again by itself.
- **PCPanel Maple:** add it with the **+** and its serial port. Its four dials and buttons take the same actions as a PCPanel Mini's.
- **Devices that aren't connected** stay in the list, so you can still look at them and change them, or remove one you no longer have.
- A **Deej** mixer shows as soon as you add it, so one on the wrong serial port can be removed again.

</details>

<details>
<summary>Actions and buttons</summary>

- **Start and close your apps with one button:** *Open app, file or website* can leave an app alone that already runs, a new action brings a running app to the front, and *End program* closes as many apps as you choose.
- (KDE Plasma, GNOME) A website installed as an app from a browser such as Edge or Chrome can be chosen too. On KDE Plasma *End program* closes just its window.
- **Choose a dial's app** lists everything that plays sound, and Wave Link, SteelSeries Sonar, Voicemeeter and OBS while those are connected. It replaces the dial's app or adds to it, and can wait to change the volume until you turn the dial to the app's level.
- **Show what the controls do:** one press shows your device on the screen, with what turning, pressing and holding each control does now, and why a light has its color. Point at a control to see which text belongs to it. It stays for a time you choose, until the next press or while you hold the button, in the size you like.
- **Keyboard shortcuts:** a key combination can run actions whichever program you are in, when you press it and when you let it go. Set them in *Settings → Keyboard shortcuts*; they work without a device too. Ctrl, Shift, Alt and Win can also be a shortcut by themselves, such as Ctrl+Alt: it counts when you let go, or once you hold it for a quarter of a second. On Wayland your desktop (GNOME or KDE Plasma) asks you to allow shortcuts, and each needs another key with them.
- **Put the focused app on a dial:** one press puts the app you are working in on a dial, or adds or removes it.
- **Monitor brightness** goes over the monitor cable (DDC/CI) on Windows, moves Plasma's own brightness on KDE Plasma, and uses `ddcutil` on other Linux desktops.
- **Copy and paste** also works for conditions and notifications, one or all of a control, to any control, profile or device.
- **Banks** can be named, reordered and switched with the banks button above the device. A control without the active bank runs its first one, and a profile remembers its bank.
- **A response curve per action:** volume can stay logarithmic while a lamp on the same dial runs straight.
- **Run dial actions at a level** works on a knob or slider too, for example to keep Discord's own sounds at 100% while the dial sets the voices.
- **Setups** leave out passwords and tokens, and take Discord members along only when you choose. Share them as a file or in GitHub Discussions (profile settings, *Share as a setup…*).
- Actions say what they do: *Run backup.sh*, *Open Firefox* or *Turn on desk lamp* instead of *Run command* or *Keystroke*.
- A **Stepped switch** position's feedback color can be switched off, so the light keeps its own lighting there.
- One list to choose an app from everywhere, with icons, search and the arrow keys.

</details>

<details>
<summary>Volume and audio</summary>

- **Mute at 0:** a volume action can leave the mute alone, unmute when you change the volume, or mute at 0%.
- **Device volume** and **Device mute** can follow the *Default microphone*, and **App volume** and **App mute** the *Default output*.
- (Windows) **Discord's voices apart from its sounds:** an app that plays from several processes is listed once more for each, so one dial can set the people you hear and another the notification sounds. New **Microsoft Teams** and **WhatsApp** go by their own name instead of sharing *Microsoft Edge WebView2*.
- *No volume jumps* also works for Discord, Wave Link and SteelSeries Sonar.
- **Wave Link** follows every small movement of a fader, also with a logarithmic curve, and changing a volume keeps track of its mute.
- An app with more than one control keeps the level it was last given when it starts a new sound.
- (Windows) Volume control is more reliable when audio devices change: unplugging a headset no longer crashes PCPanel in rare cases, a volume set at that moment is kept, focus volume leaves the system sounds alone, and names with special characters show correctly.
- (Linux) **Firefox** no longer jumps to 100% now and then when you skip in a video.
- (Linux) **Force volume** is on in a new installation. The update screen has a switch for it. With two controls for one app, muting it no longer puts back the other control's volume.

</details>

<details>
<summary>Lights, displays and notifications</summary>

- **Conditions** also take a profile, a bank, a button you hold and days of the week. Drag lines to change their order, switch one off, or see it with *Preview 5 s*. *Change color when muted* is now the line *Is muted* in this list.
- **Notifications** are set per control, for *Only this profile* or *Every profile*. Several at once show the *Top one* or take turns, at once or flowing from color to color. A display can show the app, title, text and count, such as *WhatsApp* and *3 new*. *Alternate with* is now called *Second color*.
- **Media and OBS buttons** light up with what happens: playing or paused, recording, streaming, the virtual camera and the replay buffer.
- **Sensor lights** show CPU load and memory use, on Windows also graphics card load and everything HWiNFO shows (with its *Shared Memory Support* on), and on Linux the temperatures and fans your system reports and an AMD graphics card's load.
- **A new editor for texts and conditions** finds a value from a few words, colors it, says what is wrong and shows the result as you type.
- Texts can use the time and date, other controls, sensors, running apps, MQTT topics, and the title and artist of what plays, and can compare and combine: `{{ percent > 70 ? 'loud' : 'ok' }}`.
- `{{ focusApp.volume }}`, `{{ focusApp.muted }}` and `{{ focusApp.onDial.jog }}` tell about the app you are in.
- **Shorter names:** displays and the overlay say *Spotify*, *Headphones* or *Desk lamp* instead of `[Spotify.exe]`, *Specific* or *HA: action: light.turn_on*.

</details>

<details>
<summary>Discord, OBS, Home Assistant and other apps</summary>

- **Switched on from the welcome and update screens:** PCPanel recognizes the apps you have that it works with, and tells what is left to do.
- Integrations connect within seconds of their app coming to the front, and the sidebar shows which are connected.
- **Discord** actions remember who you talk with, so you can pick them while they are away. A knob, light or display can show that someone, you or one member is talking. Connecting is reliable after you approve it, and PCPanel asks again when Discord no longer accepts the approval.
- **OBS** buttons can pause and resume a recording, and start and stop the replay buffer.
- **Home Assistant** lights follow their lamp or switch, displays show any entity, and a knob can read the current value so a motor fader or ring follows it. Each server has a switch, and the first one that is on is the default.
- (Windows) **Stream Deck** needs the Stream Deck app 8.0 or newer. Turn it on in *Settings → Stream Deck*, turn on *Preferences → AI → Enable MCP Deck* in Stream Deck, and put the actions you want on that deck. Lights and displays can follow their state.
- **Agents** are switched on in *Settings → Agents (MCP)*. They can also build a MIDI template with you and change most of PCPanel's own settings. Seeing live values and running actions are only for agents you allow it, and you can remove an agent at any time.

</details>

<details>
<summary>The app and the overlay</summary>

- New installations open PCPanel in its own window. Existing ones keep their choice, which is in *Settings → General*.
- Drag the devices on the main page into the order you want.
- **Settings are saved as you change them**, and undone one at a time. Ctrl+Z and Ctrl+Y work on the start page, a control's page and in Settings.
- The bar at the top is the same on every page, Settings included, so undo and redo no longer cover other buttons there.
- The device list can be resized and folded, profiles are dragged into order from the **PROFILE** list, and *Report a problem* is at the top of Settings.
- **The overlay** is dark and readable on any background. One you never changed gets the new look; your own colors and sizes stay. It comes in light too: *Theme* has it go along with PCPanel or stay light or dark, each with its own colors, and the picture of *Show what the controls do* has a theme of its own. It has a *Background opacity*, stays clear of the taskbar and panels, and leaves out the bar when a button set no level.
- **Choose how long the overlay shows**, from 1 to 10 seconds, also per control and per press, or switch it off there.
- PCPanel takes about 30 MB less disk space and a little less memory.
- The start page keeps the device you picked, lists show clearly what is chosen, and the welcome and update dialogs are shorter.

</details>

<details>
<summary>Linux</summary>

- **Focus volume works on GNOME** (45 to 51), on Wayland too: switch on *Settings → General → Focused app on GNOME* and log out and in again.
- On **KDE Plasma** focus volume, profiles and lights react to another app right away, and *focused-app control unavailable* no longer pops up while it works.
- **Notifications see every window** on GNOME and KDE Plasma. For window titles, switch on *Settings → General → Titles of all windows*.
- **The overlay works on GNOME and other desktops**, over full-screen windows too, and grows with your desktop's scaling. *Use KDE Plasma's volume display* keeps Plasma's own, which now says what a button did.
- **PCPanel can start when you sign in**, as Flatpak, AppImage and `.deb`.
- **Easier first setup:** when Linux blocks your PCPanel, the start page says so and has a button that gives you access.
- Starting PCPanel again always shows its window.
- (Wayland) Play/pause resumes the player it paused when several are open.
- (Flatpak) Media keys and lights work with players installed as a snap, such as Spotify on Ubuntu.
- (Flatpak) Keystrokes, typed text and the *Mute* key work on Wayland, and so do notification lights for apps that run through XWayland. KDE Plasma asks for permission to *Control input devices*; choose *Approve*.
- (Flatpak) An install for all users updates without root.
- The guides are on the website: [pcpanel.app/linux](https://pcpanel.app/linux/) and [pcpanel.app/mac](https://pcpanel.app/mac/).

</details>

<details>
<summary>macOS</summary>

- **The overlay works on the Mac**, over full-screen apps too, while PCPanel's icon is in the menu bar.
- ***Audio level* lights, meters and the music visualizer work on the Mac**, on macOS 14.4 and newer. They follow an app, an output or a microphone, and an output shows what you hear, with the volumes PCPanel gives your apps. macOS asks once whether PCPanel may record system audio, and for the microphone when you choose one; nothing is recorded or saved.
- **PCPanel updates itself on the Mac**: *Update & restart* installs the new version and opens it again, and *Automatically install updates* (Settings → General) does so when PCPanel starts. This version is the last one to download by hand. macOS can ask for PCPanel's permissions again after an update.
- PCPanel opens on macOS 14 (Sonoma) and newer on Apple Silicon, and on macOS 12 (Monterey) and newer on Intel Macs.
- The panel lights up again when you wake the Mac, and stays dark when the Mac wakes briefly in the background at night.

</details>

<details>
<summary>Security</summary>

- A page from another program's web server on your computer can no longer control PCPanel. PCPanel now opens at `127.0.0.1`; bookmarks to `localhost` keep working.
- Updates on Windows, on the Mac and of the AppImage are only installed when PCPanel signed them.
- (Windows) An update only keeps PCPanel starting as administrator when you chose that in the installer. Another program can't switch it on, make Settings show it as on, or have the update install PCPanel in another folder.
- Bug reports and logs leave out passwords and keys from your actions, also a key in the path of a web address such as a webhook's, shorten serial numbers and leave out the arguments of commands.
- The overlay and a display never show the text an action types or copies, nor the arguments of a command it runs.
- (Linux, macOS) PCPanel's settings folder can only be opened by your own account.
- (Linux) Only programs of your own account can connect to PCPanel, and a serial mixer's library is no longer loaded from the temp folder all accounts share.
- What a template puts into a **Run command** reaches the program as text: it cannot add arguments or start other commands. For a batch file, characters such as `&` and `%` are left out of it, as a batch file would act on them.
- What a template puts into a Home Assistant action only fills in its own place: a song's title or a message cannot turn it into another action.
- PCPanel's pages only run and load what PCPanel itself serves.
- Changing the address of OBS, MQTT or Home Assistant asks for its password or token again. PCPanel only connects to your own user's Discord, and the Voicemeeter folder has to be on this computer.
- The app's fonts come with PCPanel, so opening it no longer contacts Google.

</details>

<details>
<summary>Fixes</summary>

- **Push-to-talk** no longer stays on after a short tap on a button with a double press, or when the device is unplugged while you hold it.
- A PCPanel whose USB connection failed for a moment is opened again by itself, and replugging one leaves nothing running in the background.
- Your settings survive a crash, a power cut or a full disk while PCPanel saves them.
- (Windows, macOS) Profiles switch to the app in front when it was picked from the list, and stay when you switch between two windows of one app.
- (Windows) Knobs and buttons no longer wait for an app that hangs when a *Media* action is aimed at it.
- (Windows) Programs PCPanel starts, such as apps installed with **Scoop**, also open right after an install or update. If PCPanel always runs as administrator, this works after its next normal start.
- Number fields no longer change what you type before you are done, for example after clearing them.
- (Windows) Voicemeeter strips work on a PC set to Turkish.
- Deej's noise reduction *High* is kept after a restart on a PC set to Turkish.
- **Send only on change** no longer keeps a knob from reaching 0% or 100%.
- A muted color no longer follows another app whose name contains the chosen one, such as *Steam* and *steamwebhelper*.
- **Cycle default device** no longer skips the first device when the current one is not in the list.
- **OSC** starts sending once a target's address can be found, for example when the network comes up later.
- *End program* on the focused app no longer closes PCPanel itself.
- (Linux) Closing PCPanel no longer leaves a `pactl` process running.
- (Linux) Plugging in or unplugging a USB device behind several hubs no longer fills the log with errors.
- A formula without an outcome, such as `log(x)` at 0, sends nothing instead of `NaN`.
- One bad message from a device or app no longer stops a panel's input.

</details>

## [2.6.0]

- (Windows) The **Advanced default device** action remembers the exact device you picked, so it can switch between two audio devices with the same name, such as two identical USB headsets; devices sharing a name are listed with their Windows ID. Existing actions are tied to their device the first time PCPanel finds exactly one device with that name; a name two connected devices share needs picking again. When the picked device is not connected, the action falls back to its name.
- (Windows) App volume knobs and sliders keep controlling an app on a Bluetooth headset after the headset is switched off and back on, instead of only on your other outputs until PCPanel is restarted.
- (Windows) Knobs and buttons set to a specific audio device keep working after Windows gives that device a new identity, which happens when a Windows update reinstalls its driver or a USB device moves to another port. PCPanel recognizes the device by its hardware and updates the actions that use it (which you can undo), also for actions set up before this version. A device that is only unplugged keeps its actions.
- The device view shows dim light colors the way the panel shows them: a light set to a dark color such as `#03001a` glows visibly on the panel, and now shows as a visible color on screen too, instead of looking switched off.
- (macOS) Turning an app's volume down or muting it with PCPanel no longer stops the Mac from going to sleep on its own. The Mac still stays awake while that app plays sound, as it does without PCPanel.
- (macOS) PCPanel uses less power while an app you turned down or muted is quiet.
- (macOS) App-volume sliders targeting several apps and focused-app volume controls respond faster. PCPanel also avoids capturing its own audio when launched from a terminal.
- (macOS) The media play/pause, next and previous buttons control the player macOS picks, as the keyboard's media keys do (including YouTube in Safari), instead of always Music.app. This needs the Accessibility permission, which macOS asks for the first time you press one; until it is granted they keep controlling Music.app. Buttons set to Spotify are unchanged.
- **Lighting trace** (Settings → Debug): if your panel's lights go out on their own, switch on *Record what is sent to the lights* and press *Mark* when it happens. PCPanel then records every lighting change it sends to the panel, where in the app it came from and whether it switched the lights off, in `logs/lighting-trace.log`; a bug report includes it. It stays on across restarts until you switch it off.
- If your panel's lights go out on their own while its knobs and sliders keep working, they now come back by themselves within five minutes: PCPanel sends the panel its current lighting again whenever five minutes pass without a lighting change. A panel that is already lit shows no flicker when this happens.
- Going back to an older version no longer empties your configuration when it holds an action that version doesn't have: the action is kept as it is and does nothing until you update again. A configuration that can't be read at all is now kept next to it as `profiles.json.unreadable-<date>.bak` before PCPanel starts with an empty one.
- (Windows) The **Voicemeeter** dial and button actions list the parameters of every strip and bus again, grouped per strip and bus with its label (e.g. *Input 1 · Mic*); you can also type any other Voicemeeter parameter. The button action can turn a parameter on or off and set a value again, and Voicemeeter shows *connected* when PCPanel reaches it. Voicemeeter actions set up in PCPanel 1.x (pick an input or output, then a parameter or button) show their settings and can be edited again, and are back in the action list as *Voicemeeter — strip or bus*.
- (Windows) App volume dials, such as one set to *System Sounds*, are applied again when PCPanel starts: the panel could send its knob positions before Windows had listed the apps, and the level was then lost until you turned the knob.
- (Windows) PCPanel notices again when an audio device is unplugged, an app stops playing sound, or a device's volume or mute is changed outside PCPanel, so the app and device lists, mute colors and levels stay up to date.
- (PCPanel Pro and Mini) A knob, slider or logo light set to off in per-control lighting now goes dark. It used to keep its last color, so a light you switched off, or undid back to off, could stay lit until PCPanel restarted.
- (Windows) A knob, slider or label light can change color when a **Voicemeeter strip or bus is muted** in Voicemeeter: pick it, e.g. *Voicemeeter Input 1 · Mic*, under *Muted when this is muted* while Voicemeeter runs. Picking Voicemeeter's audio device there (*VoiceMeeter Input (VB-Audio VoiceMeeter VAIO)*) only follows that device's mute in Windows.
- **Rotating a knob, single press, double press, hold and release each have their own overlay icon and name**, set under *Overlay* in that tab of the knob's page. The overlay icon and name in the control settings are the default for every action without its own, button feedback (e.g. *Spotify · Muted*) included, where `{{ name }}` is what the button did. A button action with an overlay name of its own shows the overlay on every press of it.
- The **brightness slider** at the bottom of the window is grayed out while a knob or slider set to *Brightness* (in any profile) sets the brightness, since moving it would change nothing then. Hovering it shows what sets the brightness, e.g. *Set by the Brightness action on K1*. A brightness set by a button (*Run dial actions at a level*) lasts until you turn that Brightness knob or slider, or, on a panel without one, until you move the brightness slider.
- The overlay of a dial set to **Brightness** shows a brightness icon and the name *Brightness*, instead of the PCPanel logo without a name. Other actions without an app or device are named after the action too.
- New dial action **Action on change**: runs actions every time a knob or slider moves. While you turn it they run at most every 150 ms (adjustable, 0 runs them on every move), and always once more where it stops.
- **Run command** now takes `{{ … }}` templates, with suggestions and a preview as you type. Used on a dial (under *Action on change* or *Action per step*), `{{ percent }}` is the control's position, so a command such as `"Twinkle Tray.exe" --All --Set={{ percent }}` makes a knob a screen-brightness dial. A Run command saved earlier keeps running exactly as before.

## [2.5.0]

**Why 2.5?** The version jumps from 2.1 straight to 2.5 so that no release of this software shares a version number with the original PCPanel software, whose releases went up to 2.3.3.

- (macOS) The panel's lights come back after every sleep, including short ones of a few seconds: PCPanel now follows the Mac's own sleep and wake notifications instead of only noticing longer sleeps.
- (macOS) **PCPanel has a menu bar icon**: click it to open PCPanel, copy a one-time UI link, open the settings folder, report a problem or quit PCPanel. Opening PCPanel.app again while it runs opens the UI too, PCPanel no longer sits in the Dock while it runs in the background, and the *PCPanel is locked* page now points to the menu bar icon.
- A *PCPanel is locked* page opened as `http://127.0.0.1:7654` now unlocks itself once you reopen PCPanel, like one opened as `http://localhost:7654`.
- **Open PCPanel in its own window** (Settings → General, the welcome and update dialogs, and the tray menu): the UI shows in an app window of its own instead of a browser tab. Switching it on or off opens the UI the new way straight away. Windows uses the Edge WebView2 built into Windows; Linux uses WebKitGTK (`libwebkitgtk-6.0` or `libwebkit2gtk-4.1`; the Flatpak includes it). If the window can't be shown, PCPanel opens the browser as before.
- (Linux) Volume, mute and the list of apps and devices respond faster: PCPanel talks to PulseAudio or PipeWire directly instead of starting `pactl` for every change, about ten times quicker per knob step, and picks up a restarted sound server by itself. The music visualizer and *Audio level* lights record the same way, so `pulseaudio-utils` (`pactl`, `parec`) is no longer needed; PCPanel still uses it when it can't reach the sound server directly.
- (Windows) PCPanel uses less memory once its page has been opened, and no longer uses a little more each time an app list is shown: app icons were read again, and partly kept, every time the list of running apps was loaded.
- **Music visualizer** (Lighting → *Music visualizer*): the panel's lights move with the music your PC plays. Knobs and sliders each follow part of the sound, from the bass to the treble, the logo follows the whole mix, and a beat flashes the lights. Choose *While playing* or *Always*, what it listens to, a style (*Rainbow*, *Two colors* from quiet to loud, or *Pulse* in one color) or one of eight presets, and, with per-control lighting, which lights it takes over; the others keep their own look. Turning a knob or moving a slider shows its position for a moment. You pick what it listens to as a list — an output (such as your speakers), a microphone or other input, an app (for example Spotify), or whatever plays loudest — and it listens to the first one in the list that has sound, so the ones below are fallbacks. A new visualizer listens to your default output. It listens only while one of them has sound, and nothing is recorded or saved; the lights still go off while your PC is locked or asleep, unless you keep it running while locked (see below). Settings are per profile.
- **Notification lights** (Settings → **Notification lights**): light up a knob, slider or the logo while an app wants your attention. A light comes on when the app flashes its taskbar button (Discord, Teams, Slack and most chat apps do this for a new message), when it shows a notification, while one of its windows has a text of your choice in its title (such as "ringing" for an incoming call; a `*` stands for any text, so `(*)` matches an unread count like *(3)*, as Outlook and many chat apps show, and an empty *Text* does the same), or while it uses your microphone, for an *on air* light. Taskbar-flash and notification lights go off when you open the app or after the *Stop after* time, and a notification light also when you clear the app's notifications. Leave the app empty to have the microphone or window-title light follow every app, and list apps that always hold the microphone, such as Wave Link, as exceptions. Notifications are matched by the app's name; if an app sends them under another name, pick it under *Source* (it lists the senders PCPanel has seen).
- Each **notification light** stays on, blinks or pulses at the speed you choose (*Period*), and shows over any lighting and over the music visualizer: with a solid color, a color per light, rainbow, wave or breath, PCPanel draws that lighting itself while the light is on and hands it back to the panel afterwards. A blink alternates with dark, or with a second color of your choice (*Alternate with*), and a light can have its own *Brightness*, so it stands out on a dimmed panel. *Preview 5 s* shows a light on the panel straight away, *Showing now* marks the lights that are on, **+ On-air light** adds a red light that is on while any app uses your microphone, and each light can be switched off without deleting it. Windows reads notifications from the notification center. On Linux a taskbar flash is a window asking for attention, and window titles are read from the same windows, on X11 and on Wayland for apps that run through XWayland (Electron apps such as Discord usually do); notifications come from the desktop's notification service through `dbus-monitor` (package `dbus-tools` on Fedora, `dbus-bin` on Debian/Ubuntu).
- **Keep the music visualizer running while locked** and **Keep notification lights on while locked** (Settings → General, under *Lights off when locked or asleep*): when you lock the PC or its screens go off, the panel lights still go off, but the visualizer or your notification lights keep showing on the dark panel; every other light stays off. With both on, notification lights show above the visualizer. Nothing lights up while the PC sleeps. Both are off by default.
- Knob buttons now **ignore contact bounce**: a worn or flaky button that registers a press several times, or a release in the middle of a press, no longer triggers extra actions. The first press counts at once and further changes within the window are ignored. Adjust it per control with *Debounce (ms)* (0–200, default 50; 0 turns it off) on the control's page. A control whose *Debounce* was already saved at 0 keeps it off.
- The **overlay** now shows what a button did: *Spotify · Muted* or *Unmuted*, *Default: Headphones*, *Now on Speakers* for an app sent to another output, the profile you switched to, or the level a *Run dial actions at a level* button set. A button that has its own overlay text keeps showing that. Turn it off under Settings → Overlay → *Show for button actions*.
- **Turn displays off** can now switch single monitors: switch off *All displays* and pick the monitors, and each press turns them off and the next one turns them back on, over the monitor cable (DDC/CI). DDC/CI needs to be on in the monitor's own menu; laptop screens only turn off with *All displays*. A monitor that only offers a hard power-off (some OLED monitors) switches off as with its power button and has to be switched back on with that button; some monitors ignore the commands altogether. Monitors are listed by their model, such as *DELL S3221QS · Display 3 · 3840×2160*. Windows and Linux (with `ddcutil`, and your user in the `i2c` group).
- The **Keystroke** action can now **lock the PC** and **turn the mouse wheel**: pick *Lock PC*, *Scroll up/down/left/right*, *Zoom in* (Ctrl + scroll up) or *Zoom out* from the new list of ready-made keys under the recorder, or switch on modifiers to scroll with them held. The list also has common shortcuts (*Show desktop*, *Task view*, *Task Manager*, *Snip*, copy and paste, browser tabs and more) and every function key, **F1–F24**; F13–F24, which few keyboards have, work on Windows too now.
- The **Run shortcut** button action is now **Open app, file or website**: choose what it opens first. *App*: pick one of your installed apps (Start menu and Microsoft Store) or running apps, or type a program path; turn on *Don't start it twice* and a press brings the app's window to the front when it is already running, and *Minimize when in front* makes the next press hide it again. *Website*: a web address (or another link, such as `steam://…`), opened in your default browser. *File or folder*: opened in its default app. Websites, files and folders also open on Linux and macOS; bringing an app to the front works on Windows, and on Linux on KDE Plasma, Hyprland and X11 sessions (with `xdotool`).
- New installs show each control's assignments on the device view by default (Settings → General → *Show control assignments in UI*).
- New button action **Send app to audio device**: makes the apps you pick play on another output, for example to move a game or a browser from your speakers to your headset with one press. Choose *Default output* to send them back to whatever your default output is. Works with the app groups too, such as *All apps except the focused one*. Windows and Linux.
- New button action **Run dial actions at a level**: a press runs dial actions as if their knob were turned to a value you choose, for example the brightness to 0 % or an app's volume to 30 %. With *Toggle back on the next press*, the next press puts the level back to where it was. Turning the brightness dial again takes over from a brightness a button set.
- **Undo and redo** for your configuration: the arrows at the top of every page take back a change to a control, the lighting or the settings and put it back again (the last 30 changes). All changes to one action count as one step, until you move on to another action or page, and undoing while you are still editing an action takes back everything you changed in it. Switching profiles isn't counted as a change, and undoing keeps you on the profile you're on; the page you're on shows the result straight away, flashes briefly, and a message says what was changed (for example *K3 actions · Gaming*).
- **Test my panel** (Settings → Debug): the lights run through red, green, blue and white and then light up one by one, and a checklist ticks off every knob and slider you turn to both ends and every knob you press. Your controls don't change anything while the test is open.
- Optional **start-up animation** (Settings → General): when the panel connects, a spark runs across the knobs and up the sliders, leaving a rainbow trail, and fades into your own lighting after about two seconds. Off by default; *Preview* plays it now.
- #47 New light mode **Audio level** for knobs and sliders (Lighting → per control): the light follows how loud its app or device is playing, blending from a quiet color (off by default) to the loud color. It meters what the control drives: the apps of an *App volume* action, the device of a *Device volume* action, or the focused app; otherwise your default speakers. You can also choose what it follows: any audio device by name (for example a Wave Link output, so the light reacts to the mix you actually hear; a device's level takes its own Windows volume into account, which Wave Link sets from its faders) or an app. The **logo** has an Audio level mode too. Under **Audio level response** (Lighting, per-control mode) you can pick one of your curves for how the lights brighten with loudness, for example one that shows more of the changes in loud music. A muted color still wins.
- The **muted color** of a knob, slider or label (Lighting → per control) can now follow a device or an app of your choice instead of what the control controls, also on a control that has no action.
- (Linux) Fixed the **muted color** never showing for a muted output, input or app, and the volume of an output not being read back: PCPanel now reads both from PulseAudio/PipeWire and follows changes made elsewhere.
- **No volume jumps** (optional, separately for knobs and sliders): when an app or device volume was changed somewhere else, for example in the Windows volume mixer, turning its knob or slider no longer snaps it to the control's position. The control takes over once it reaches the current volume. Meanwhile the overlay's bar follows the control, a line on it marks where the control takes over, and the overlay's name says *move to 40% to take over*; set the line's width (0 hides it), height, rounding and color and switch the text off under Settings → Overlay → *Soft takeover*. Works for *App volume*, *Device volume* and *Focused-app volume*: when focus moves to an app at another level, the focus dial waits until it reaches that app's level instead of pulling it to where the dial is. A change made by another of your controls counts as a change somewhere else too. Turn it on under Settings → General → Volume, or under Settings → Overlay → *Soft takeover*.
- **App volume** and **App mute** can now target a group of apps, picked at the top of the app list: **All apps without their own control** (every app playing sound that has no App-volume or App-mute control of its own: put it on a dial to control all the other apps at once, or on a mute button to silence everything except the apps you control separately) or **All apps except the focused one** (every app playing sound except the one in the window you are using, for example to turn everything else down while you are in a call or game) or **All apps** (every app playing sound). For a focus mode, put both on one sequential button: the first press mutes *All apps except the focused one*, the second unmutes *All apps*.
- New button action **Turn displays off**: puts your monitors to sleep; move the mouse or press a key to wake them. On Linux this works on KDE Plasma and in X11 sessions.
- New dial and slider action **Action per step**: runs actions once for every step the control moves, with separate actions for turning up and turning down. Put a keystroke on each side to scroll a page, zoom (Ctrl + scroll), change a brush size or step through a timeline, one notch per step. Choose how many steps a full turn has, up to 255 (every position the panel reports).
- Knob buttons have a new **Hold** slot next to *Single press*, *Double press* and *On release*: its actions run when you keep the button down (half a second by default, adjustable under Settings → General → *Hold time*). A quick press still runs the *Single press* actions. Together with *On release* this makes a **shift key**: hold switches to another profile, and that profile's *On release* switches back.
- **New apps start at their control's level** is now a setting, and on Windows too: when an app starts playing sound it gets the level of the App-volume control or focus dial that controls it. On Windows it is off unless you turn it on, as Windows remembers each app's volume itself; on Linux it stays on by default. Add apps to the list underneath to make an exception, for example to have only your browser start at its dial's level on Windows. Settings → General → Volume.
- Your configuration is now **backed up automatically**: before a change is saved, PCPanel keeps a snapshot of the previous configuration, at most one every 10 minutes, and the last 10 are kept. Settings → General → **Backups** lists them; **Restore** brings one back, after backing up the current configuration first.
- Fixed **reloading a page** of the editor (or opening a bookmark to it), such as a control or the lighting page, showing an empty page instead of that page.
- **Force volume** (Settings → General → Volume) now works on Windows too, and on its own: it keeps an app at its control's level whenever the app or the system mixer changes its volume, without also needing *New apps start at their control's level*.
- Fixed the main page **loading forever when no PCPanel is connected**, instead of showing *No PCPanel connected* and its setup help (on Linux, the udev hint for a panel that is detected but can't be opened).
- (Linux) **Settings show what your desktop can't detect**, next to the options that rely on it: the screens turning off on Wayland, locking and sleep without systemd-logind, and notifications without the `dbus-monitor` tool.
- (Linux, Flatpak) On KDE Plasma 6.7 and later, Plasma can show a **second PCPanel tray icon** (a KDE bug, #181). That icon's tooltip now says so and links to the explanation in linux.md, which also shows how to hide it.
- (Linux) Fixed PCPanel **restarting over and over after an update that found nothing**, for example in a Flatpak installed from the `.flatpak` file, which has no repository to update from. It now says the update found nothing, and doesn't try the same update again on the next start. A system-wide Flatpak install that can only be updated as root now says so, with the command to run.
- (Linux) Fixed **Lights off when locked** doing nothing when the screen was locked with the desktop's own lock (the lock shortcut or idle lock on KDE Plasma and GNOME).
- (Flatpak) The **volume overlay** and **Lights off when locked or asleep** now work in the Flatpak, and it no longer takes about 10 seconds to find the panel at startup.
- (Linux) Fixed **Force volume** letting an app keep a volume when it was moved to that same volume a second time: the first time it was put back, the second time not.
- (Windows) Fixed **App volume doing nothing for apps that play on another device than the default one**, such as a browser that Wave Link routes to its *Browsers* device: it now sets the app's volume on every output device by default, as App mute and Linux already did. The action has its **Audio device** choice back, to limit it to one device, and **App mute** has the same choice, for example to mute music only on your speakers (#170).
- The round knob on the **overlay**'s bar now rides on the end of the level all the way from 0% to 100%, keeps the overlay's padding at both ends, and is solid, so the bar no longer shows through it. The bar fills to exactly its share, in the bar's own shape, so a full square bar is filled to its corners. Set its size under Settings → Overlay → Shape → *Knob size*: larger than the bar height makes it stand out, the same as the bar height blends it in, and 0 turns it off.
- (Windows) SteelSeries Sonar: an **Update rate** setting (Settings → SteelSeries Sonar, default 12 per second) controls how often volume changes are sent to Sonar; lower values reduce CPU use in SteelSeries GG.
- (macOS) Fixed **Focused-app volume doing nothing on newer macOS versions**: PCPanel couldn't tell which app was in front, so the focused-app volume, *Focus volume override* and closing the focused app had no effect. (#172)
- (macOS) **App volume, App mute and the focused-app controls now work for Safari and web apps added to the Dock** (such as YouTube Music), which play their sound through separate helper processes. Each web app is controlled on its own, also when two have the same name and you use the focused-app controls.
- (macOS) Fixed **an app whose volume or mute PCPanel controls staying on the old speakers or headphones** when you switch the sound output: its sound now moves to the new output straight away, at the same volume and mute.

## [2.1.0]

- (Windows) #169 Added **SteelSeries Sonar** support: assign a dial to a Sonar channel's volume or a button to its mute, for Game, Chat, Mic, Media, Aux and Master. In Streamer mode you can target the Personal Mix or the Stream Mix independently, or both at once from one control; in Classic mode a control drives that channel's single volume. Turn on **Unmute on volume change** to have a muted channel unmute as soon as you move its dial. A control's **mute color** follows the Sonar channel it targets, including when you mute it in Sonar itself. Its live state is available in text fields too, for example `{{ sonar.target.level }}` or `{{ sonar.channel.game.muted }}`. Enable it under Settings. Thanks to @r3klawz for the contribution.
- Using a control for **OBS**, **Wave Link**, **Discord** or **SteelSeries Sonar** while that app isn't connected now makes PCPanel reconnect to it straight away, instead of on its next scheduled retry, which could be up to 5 minutes away for OBS.
- #159 - Wave Link: the **Wave Link volume** and **Wave Link mute** actions can now target a **Master Mix**, controlling a whole mix (e.g. *Personal Mix* or *Stream Mix*) instead of one channel within it. Thanks to @beanbeanjuice for the contribution.
- The **overlay** settings now show two previews: **Saved**, the overlay as it looks right now, and **Edited**, the overlay with the changes you haven't saved yet. Compare them while you adjust the look, then save.
- #161 - Fixed **per-control lighting turning all lights off on the PCPanel RGB**. Choosing *Per-control / custom* on the Lighting page now shows each knob's color on the device. The RGB can't show a color gradient on a single knob, so a knob set to *Volume gradient* shows its end color and gets brighter as you turn the knob up.
- #158 - The name on the volume **overlay** can now be typed per control, next to the *Overlay icon* picker: fill in *Overlay name* under a dial or slider and the overlay shows that instead of the name taken from its actions. Leave it empty to keep the name as it is.
- The **overlay name** and the text of the **HTTP request**, **MQTT publish**, **OSC send** and **Home Assistant** actions can now show live values: write `{{ percent }}%`, `{{ muted ? 'Muted' : name }}` or `{{ wl.channel.music.level }}` and it fills in when used. Next to the long-standing `{{ value }}` you get the control's level (`percent`, `raw`), what the automatic name would have been (`name`), whether it is muted, the device, profile and focused app, and the live state of Wave Link, your audio devices and apps, OBS, VoiceMeeter and Discord. Type `{{` or click the **{ }** button in the field to pick from what is available with its current value; a preview under the field shows the result. Your existing settings show exactly what they did before.
- (Linux) Volume changes are now applied one at a time and in order, so after a quick turn the volume always ends where the knob stopped. If the audio system stops responding for a moment (for example while PipeWire restarts), PCPanel gives up on that change after 2 seconds and carries on, instead of volume control hanging, and it keeps your list of apps and audio devices instead of emptying it.
- (Linux) If the tool that finds the focused window (`kdotool` or `xdotool`) stops responding, focus volume gives up on it after 3 seconds, instead of every knob stopping until it answers.
- (macOS) The same for focus volume on macOS: if `lsappinfo` stops responding it is given up on after 3 seconds, instead of every knob stopping until it answers.
- Programs and scripts started from a button no longer stall partway when they print a lot of output. On Linux, folders opened from a button now open the file manager in your own language.
- (Windows) The **Start with Windows** switch gives up with an error after 30 seconds if Windows doesn't respond, instead of waiting forever.
- (Linux) Fixed **microphones missing from the recording pickers** of the *Advanced default device* action: your inputs are listed there again, and *Cycle default device* works through a list of microphones.
- (Linux) PCPanel now knows which output and input are your **default devices**. *Cycle default device* moves on from the one that is actually the default, also after you changed it in your system settings, and `{{ audio.defaultOutput }}` and `{{ audio.defaultInput }}` show them. A microphone you plug in shows up without restarting PCPanel.
- (Linux) Fixed the **"focused-app control unavailable" notification appearing on Hyprland**, where focus volume works. Hyprland reports no focused window whenever focus is not on one — an empty workspace, or a launcher, notification or the lock screen — and that was mistaken for focus detection being impossible on your desktop. Since the notification is shown only once, one such moment left you told the feature doesn't work while it does.
- When lighting changes come in faster than the panel can take them — a fast turn of a brightness dial, or quick color changes — the panel now skips straight to the newest lighting instead of working through every step in between, so the lights keep up with the dial.
- **Focus volume now works on Hyprland.** Hyprland can be asked which window has focus (through `hyprctl`, which comes with the compositor), so the focused-app features — focus volume, "add focused app", focus-volume overrides and per-app profile switching — work there as they do on KDE Plasma and X11. Nothing to install or configure. Other Wayland desktops such as GNOME still have no way to provide this.
- (Linux) Fixed **every knob and slider freezing** after switching windows while an app was starting or stopping audio. The two happening at once could leave PCPanel waiting on itself, and nothing on the panel responded again until it was restarted. Most likely to be seen on a desktop where focus volume works, which now includes Hyprland.
- (Linux) Fixed the **volume stuttering while turning a dial** for an app that also has its own App-volume control, with *Force volume* on. PCPanel mistook its own volume changes for someone else's and kept resetting the app to the other control's position mid-turn.
- #165 - Fixed **OBS source volume dials doing nothing**. OBS was connected and listed your sources, but turning a dial set to *OBS — source volume* left the source's volume unchanged, because OBS refused every change PCPanel sent. Dials now move the OBS fader again across its full range, and if OBS ever refuses a request the reason is written to the log. Other OBS actions sent in quick succession, such as the list of sources fetched right after connecting, also go through reliably now.
- **Overlay icons set in version 1** show again. An icon picked as an image file on your computer (for example `C:\Icons\mic.png`) or written as a `file:` link is shown on the overlay, on the main screen and in the control's *Overlay icon* picker.
- Fixed dials and sliders that run an action from the **base layer** ignoring the settings made with it: the *Overlay icon*, *Overlay name*, trim and response curve set for that control now apply, instead of those of the active profile.
- Fixed the **device picture on the main screen running off the screen** in a small or short browser window, where its top was cut off and its sliders disappeared behind the bar at the bottom. The picture now shrinks to fit the window, and only in a very small window can you scroll to the rest of it.
- (Linux) Fixed **focus volume on KDE Plasma not working on older distributions** such as Ubuntu 22.04 and Debian 12. The `kdotool` that comes with the .deb and AppImage needed a newer system library than those distributions have and didn't start at all. It now runs on every distribution PCPanel itself runs on, and the AppImage lists screenshots for app stores and catalogs.

## [2.0.97]

- (Windows) Fixed **updating switching off "Start PCPanel automatically when I sign in"**: after an update installed from within PCPanel, the app no longer started with Windows until the installer was run again by hand. The installer now takes your startup choice from what is actually set up on your PC — the startup entry or the "run as administrator" scheduled task — instead of from the choice it remembered from an earlier install, so an update keeps it exactly as you have it. If an earlier update already switched it off for you, turn it back on with the new **Start with Windows** switch below; from then on it sticks.
- (Windows) In the installer, **"Start PCPanel automatically…" and "Run it as administrator…" can now be ticked independently** — ticking or unticking one no longer flips the other. Until now, ticking the first always ticked the second as well, so the only way to get PCPanel to start with Windows was the administrator option.
- (Windows) New **Start with Windows** switch in Settings → General, and on the dialog shown after an update. It reads and writes the same startup entry the installer manages, so you can turn autostart on or off any time without running the installer — and an update keeps whatever you chose. When the installer set up the "run as administrator" startup task, the switch shows on and that task stays in charge.

- #157 - Fixed **the interface opening in your browser on every PC start** even with "Open in browser when PCPanel starts" switched off. If Windows starts PCPanel twice when you sign in — which happens when both startup options ended up registered, or when Windows restores your previous session's apps alongside the startup entry — the second one was read as you asking to open the interface. A start Windows performs by itself is no longer treated that way; opening PCPanel yourself while it is already running still brings up the interface as before. Installing this version also clears a leftover startup entry when you switch between the normal and the "run as administrator" startup option, so PCPanel is only started once.

- New **Report a problem** option, on the bug button next to the settings icon and in the tray menu. It asks what went wrong, how to reproduce it and what you expected, then saves a zip with the logs and details next to your settings and opens both the already filled-in GitHub issue and the folder holding the zip, so all you do is attach it. Passwords and tokens are removed from anything it collects, and you choose what goes in: the log and system details are included by default, your configuration only if you tick it. Open the zip and check it before attaching, especially if you use OBS, MQTT, Home Assistant or Discord.
- When something goes wrong, the error message itself now offers **Report this**, which starts that report with the error already written down and the failure details attached.
- PCPanel now records more about failed requests in its log, so a problem you report can be diagnosed from the log instead of guessed at. Requests are logged to a separate `access.log` next to the existing log file.

- #145 - Fixed the panel lights staying off after booting the PC, until any lighting setting was toggled. Windows lock detection was *inferred* from an internal desktop check that also fails while the desktop is still being set up right after logon (and during a UAC prompt, or a desktop switch), so a false "workstation locked" switched the panels off with nothing left to switch them back on. Lock and unlock now come from Windows itself.
- As a result the panels also switch off **when you lock the PC**, instead of only once you click through to the password/PIN prompt, and come back on when you sign in.
- (Windows) Restored monitor-off/on and going-to-sleep detection, which had never actually started: the hidden window that receives those notifications failed to be created on every launch, so the panels only dimmed on lock. They now switch off when the monitors go to sleep and when Windows suspends, and light up again on wake.
- #145 - Fixed the panel lights coming on after **booting the PC** but switching off again a few seconds later, staying off until a lighting setting was changed. The previous fix helped when restarting the app, but right after a boot Windows itself isn't fully up yet, and the app could mistake that for the PC being locked — and switch the lights off. Locking and unlocking still turn the lights off and back on as intended.
- New setting **"Lights off when locked or asleep"** (General, on by default): controls whether the panel lights switch off when you lock the PC, the monitors go to sleep or the PC suspends. Turn it off if your lights ever switch off when they shouldn't — the app then leaves the lighting alone entirely (the lights still turn off when the app closes).
- Launching PCPanel while it is already running no longer switches the panel lights off. The second launch used to start up far enough to take over the panel and then, as it exited, turn the lights off on the already-running app — leaving them dark until you next changed a lighting setting. It now recognizes the running app and steps aside immediately, opening the interface instead of touching the panel.
- **The local web interface is now access-controlled**, so only PCPanel itself can open it and other programs on your PC can't reach it. Open the interface from the tray icon (right-click the PCPanel tray icon → *Open PCPanel*). If you ever land on a **lock screen**, it simply means the page was opened or reloaded outside the app — an old tab or bookmark, or a reload after the app restarted. To unlock it, reopen the interface from the tray icon (or use the button on the lock screen itself).
- New **Open web UI** button action: assign it to a PCPanel button to open the interface in your browser whenever you like — another quick way back in if you hit the lock screen.
- New tray menu item **Copy UI link**: copies a one-time link to the interface onto your clipboard, ready to paste into any browser — handy if the interface didn't open on its own.
- New **Set clipboard** button action: copies a piece of text you choose onto the clipboard when the button is pressed.
- Saved integration secrets (OBS, MQTT, Home Assistant and Discord passwords and tokens) are no longer sent back to the browser: each shows as already configured, and you only enter a value when you want to change it.
- **Security fix:** closed a hole in the web interface's access control (2.0.86). Another program on your PC could still reach the interface and change your settings — or shut PCPanel down — by dressing up the web address in a way the access check did not recognize but the app still accepted. Websites you visit were never able to read your settings this way. Updating is enough; nothing to change on your side.
- Fixed crashes in the Windows audio layer. Plugging or unplugging an audio device, or an app releasing its audio session, could crash PCPanel — the handlers that react to those changes could run while the objects they belonged to were being destroyed. A device reporting an unexpected value for its name is no longer read as if it were text. Also fixed a crash while shutting down with the focused-app watcher still running.
- Fixed the **App volume** action doing nothing when it was aimed at the default output device (it logged an error instead), including on a PC with no default playback device.
- (Linux) Fixed **apps coming back at full volume** instead of the level your dial had them at. An **App volume** dial controls any stream whose program name *or* window title matches what you picked, ignoring capitalization and a trailing `.exe` — but when the app started playing again, its volume was only restored when the program name matched exactly. So an app you had picked by its window title (Zen, whose program is `zen-bin`) came back untouched. Restoring now uses the same rule as the dial, so anything a dial controls gets its volume restored, and the level the focus dial last set for an app is restored the same way.
- (Linux) **AppImage and Flatpak installs that follow snapshot builds now update to a stable release when one comes out**, instead of staying on snapshots indefinitely. They stay on the snapshot channel afterwards, so once development moves past that release you carry on receiving snapshots as before. A Flatpak picks this up on its next `flatpak update`.
- (Linux, AppImage only) **If you are running a snapshot AppImage from before this release, download it once by hand** — from this release page — and replace your existing file. Snapshot AppImages now share a single update channel instead of one per branch, and which channel an AppImage follows is fixed when it is built, so an existing file cannot move itself across. Until you replace it, PCPanel keeps telling you a new version is available and "Update & restart" appears to do nothing: it is checking the channel that no longer receives builds. Stable AppImage downloads are unaffected, and once you have replaced the file this is a one-time thing.
- #149 - **Dials and sliders are no longer limited to linear or logarithmic.** A new **Curves** page in the settings lets you shape how far you turn a knob into how much you get. Every curve has an **Amount** slider that slides the response smoothly between straight-through and a steep logarithmic taper — so if linear wastes the top half of your slider and logarithmic wastes the bottom half, you can settle anywhere in between. Negative amounts flip it around, putting the fine control at the top of the throw instead.
- For full control, switch a curve to **Custom** and drag its shape by hand: drag a point, click the graph to add one, right-click to remove one. Curves are named and reusable, so you can set one up once and use it on as many knobs and sliders as you like.
- A dial action's **Input mapping** graph now draws the whole picture: the curve the control is set to, the part of the throw the action ignores dimmed out, and where **Trim min/max** bounds the result. The curve you configured is drawn faintly behind it, so you can see what narrowing Start/End costs.
- **Linear** and **Logarithmic** are still there and unchanged, and controls you have already set up keep behaving exactly as before. You can now edit those two as well — retuning **Logarithmic** changes every control that uses it at once, which is the quickest way to adjust everything in one go, and **Reset** puts it back. Pick a curve per control on its control page.
- Fixed the **Wave Link** integration silently dropping out after a PC restart or resume from sleep and staying dead until you restarted PCPanel. The connection could be left looking alive when it wasn't — so nothing tried to reconnect — and Wave Link actions quietly did nothing. PCPanel now detects a stalled connection and reconnects on its own.
- **Wave Link now shows as connected only when it can actually be controlled.** The indicator used to go green as soon as PCPanel had loaded a channel list, and that list stays around after the connection drops — so Wave Link could sit there looking connected while every action did nothing. It now reports the live connection, and Wave Link actions refuse and say why instead of disappearing silently.
- **Wave Link now recovers on its own when it stops accepting what PCPanel sends.** A connection can keep receiving from Wave Link while nothing PCPanel sends gets through — the integration reads as connected, and every dial and button quietly does nothing until you restart PCPanel. PCPanel now treats commands Wave Link never answers as a dead connection and reconnects.
- Fixed **Wave Link staying uncontrollable for minutes after you start the PC**, until you restarted PCPanel. Wave Link takes a while to come up on a cold boot, and every attempt to reach it before then made PCPanel wait longer before trying again — so by the time Wave Link was finally ready, PCPanel had settled into checking only once every few minutes. It now spots the moment Wave Link starts up and connects right then.
- Fixed Wave Link actions being sent into a connection that had opened but never finished starting up. Wave Link can accept the connection and then not answer PCPanel's opening questions, which left PCPanel holding a connection it could not use — the actions went out and nothing happened. They now wait until the connection is genuinely usable.
- #152 - (Windows) Fixed **every knob and button dying until PCPanel was restarted**, most often after waking the PC from sleep. The lights and the overlay carried on as normal, so it looked like only the volume had stopped — but keystrokes, media keys and profile switches were dead too. An audio device changing state (waking up, or a wireless headset switching itself off) could leave PCPanel stuck inside Windows' own audio notifications, with everything else queued behind it forever.
- Fixed PCPanel reconnecting to Wave Link every twenty seconds indefinitely when Wave Link kept accepting connections without answering. It now spaces the attempts out, and writes down which question went unanswered so the cause is visible in the log rather than being guessed at.
- Wave Link messages are now sent one after another instead of all at once. A rapid burst — a dial being turned quickly, or the batch of questions PCPanel asks the moment it connects — could have part of it dropped on the way out, with no sign that anything had gone missing.
- **Fixed every dial and button on the panel going dead after starting the PC, until PCPanel was restarted.** The panel looked perfectly alive — the dials still moved in the interface and the volume overlay still popped up — but nothing actually happened, for Wave Link, app volume, device volume, focus volume and buttons alike. In the moments after a boot, while Windows is still reporting its audio devices, PCPanel's audio layer and those notifications could each end up waiting on the other, and that froze the single thread that carries out every dial and button action. Nothing was written to the log, which is why this looked like the Wave Link integration dropping out. PCPanel no longer waits on Windows audio while holding that lock, and if any action ever does hang in future it is now named in the log instead of the panel quietly going dead.
- #151 - (Linux) **Anything that depends on the focused app now tells you when your desktop can't do it, instead of failing silently.** "Find focused app" would report only *"Could not read the focused app"*, and focus volume would do nothing at all, with not one line in the log to explain it. Reading the focused window needs help from the desktop, and only KDE Plasma (Wayland and X11) and X11 sessions on any desktop can give it — on a **non-KDE Wayland session such as GNOME there is no way for an application to ask**, so these features cannot work there. PCPanel now says exactly that, in the message the interface shows, in a desktop notification, and in the log — naming your desktop session and quoting what each helper reported.
- #151 - (Linux) **A bug report now carries all of that on its own.** Reports include a **Focused-window detection** section listing your desktop, session type and the live result of each helper, so a focus-volume problem can be diagnosed from the attachment instead of a round of questions. Previously the report gave no hint of which desktop was even in use. That section names the **title of the window that was focused** — it is what identifies Wine/Steam games, whose window class is replaced by a Steam id — so it can name a document, page or conversation. It is on its own labeled line, shortened, only included when you leave **System information** ticked, and the report dialog now says so: check it before attaching.
- #151 - **Fixed the app picker not showing programs you started after opening the PCPanel window** — the reason "close and reopen PCPanel" was the only thing that helped. The list of running programs was fetched once when the page was opened and then kept, so opening "Add app" showed you the programs that were running back then, however long ago that was. Reopening PCPanel only worked because it opens a fresh page. The list is now re-read each time you open the picker.
- (Linux) Note that on Linux this list can only contain programs that are **playing sound right now** — on Windows it is every running program. A program that is open but silent has no audio stream for PCPanel to find, so it will not appear until it plays something.
- #151 - (Linux, Flatpak) **Fixed the media keys (play/pause, next, previous) never finding a player.** Every media action failed with *"No MPRIS media player found"* even with music playing, because the sandbox hid the running players from PCPanel.
- (Linux) A stuck helper can no longer hold up the panel: resolving the focused window now gives up after three seconds instead of waiting forever.
- #150 - Fixed **"Could not save assignment"** appearing on every change to a dial or button — including removing an action — with nothing saved, while the rest of the interface kept working normally. It happened when the active profile's name contains a `#`, `?` or `/`, and also when the profile the device was set to was no longer there. Both now save, and a profile file in the second state puts itself right the next time PCPanel starts, so there is nothing to rename or set up again.
- #153 - Fixed the **Advanced default device** action doing nothing at all. Pressing the button changed no device, whichever devices you picked. The action is built to find a device by its name, but the four fields handed it something else entirely, which matched nothing — so it quietly did nothing. Existing buttons start working again as they are; there is nothing to set up again.
- **The Advanced default device fields now take a piece of a device's name, typed in.** Type `Yeti` and the action picks your Yeti microphone — even after Windows renames it, which it does whenever the number in a name like *Speakers (2- USB Audio)* changes. You can still pick a device from the list instead.
- **Audio device lists can now be searched.** Every place that asks you to choose an audio device has a filter box, so you can type a few letters instead of hunting through the list.
- A bug report now records **what every part of PCPanel was doing at the moment you made it**. When the panel goes dead while the interface carries on as normal, that is the one piece of evidence that names the action which got stuck — the last time this happened it took a release to find without it. It is included when you leave **System information** ticked, and describes only the program's own workings: no file names, no window titles, nothing you typed.
- #154 - **Fixed a keyboard shortcut losing its Ctrl, Shift, Alt or Win.** A shortcut set with the *Keystroke* action was sent as the bare key, so a button set to Ctrl+C typed a plain `c`. Shortcuts from an older version kept working, which is why this only showed up on ones you set recently. Thanks to **@hayhany** for finding it and sending a fix.
- **More keys work in a shortcut**: the arrow keys, Page Up/Down, Home/End, Backspace, Delete, the space bar and punctuation. You could already record them, but the button then did nothing.
- (Windows) **Holding Shift with an arrow key now selects text** instead of only moving the cursor, so Shift+Left and Ctrl+Shift+Left do what you would expect.
- **Shortcuts that can't be recorded can now be put together by hand.** The recorder has Ctrl, Shift, Alt and Win buttons you can switch on yourself, for combinations Windows or your browser keeps for itself — press the plain key, then switch the modifiers on to build something like Win+D or Alt+Left.
- **Type text** now takes more than one line, and pressing Tab puts a tab in the text instead of jumping out of the field.
- #155 - Fixed **"Change color when muted" doing nothing on a control muted by a mute button.** If a knob's press was set to *Device mute*, *App mute* or *Focused-app mute*, pressing it muted the sound but left the light on its normal color. The muted color only ever followed a *volume* action, so a control that mutes without also having *Device volume* or *App volume* on the same knob was never seen as muted. It now follows the mute button's own target as well. Set your muted color to black to have the light switch off while muted.
- A knob set to **Focused-app volume** or **Focused-app mute** now changes to its muted color too, and follows along as you switch between programs.
- The same fix applies to **Voicemeeter**: a knob that mutes a strip or bus from its button now takes the muted color, where before only a Voicemeeter volume knob did.
- #155 - Fixed **"Change color when muted" never doing anything at all on a panel that was set up in PCPanel 1.x.** Each knob records which audio device its muted color follows, and versions before 2.0 wrote the words *"Follow what is controlled by this knob/slider"* into that setting. Since 2.0 those words were read as the *name of an audio device* to look up rather than as "follow this knob" — no device is called that, so the knob was never considered muted and no muted color was ever applied, in any color. Nothing showed that anything was wrong: the setting looked right on screen and the mute itself worked. Affected knobs start working on the first launch after updating, which also tidies the old wording out of your settings, and your previous settings file is kept alongside as a backup.

## [2.0.84]

- The entire user interface has been rebuilt from the ground up with a brand-new design — a custom dark theme replacing the old windows, covering the device view, action assignment, lighting and settings.
- The underlying framework has been replaced to be more efficient. On my local machine, this results in 100mb memory usage instead of 500mb (for both Windows and Linux).
- The app now supports controllers beyond PCPanel through a generalized device layer. PCPanel hardware works exactly as before (and with zero setup), while other devices can be added and bound to the same actions through the same UI.
    - **Deej** — add the open-source Arduino serial volume mixer by its serial port; its sliders map to the same actions as PCPanel dials (no buttons/lights).
    - MIDI controller support is in progress.
- Turn a dial or slider into a multi-position **stepped switch**: split its travel into ranges, give each range its own actions (any number) and its own LED feedback color. The actions fire the moment you move *into* a range (moving within a range does nothing), and gaps between ranges act as dead-zones. Put a *Switch profile* action on each position to flip between many profiles from a single dial.
- New per-device **base layer**: mark one profile as the fallback used for any control the active profile leaves unconfigured or unlit — actions, lighting and mute colors included. Inherited actions appear on the on-screen device as a dashed chip you can click to edit in place. Combined with a stepped switch on the base layer, a single profile-selector dial keeps working in every profile.
- A **Brightness** dial now controls the global LED brightness as a live runtime value: it wins over each profile's saved brightness and stays put across profile switches, so you configure it once (in any profile) and it governs everywhere. When more than one is configured, the best is chosen automatically.
- The per-control "change color when muted" option is now an explicit on/off toggle, so black (`#000000`) is a usable muted color instead of being treated as "off".
- Restored **System Sounds** as a target for the App volume and App mute actions (it had gone missing from the app picker).
- The Device volume and Device mute actions now offer a selectable **Default device** option, so an empty choice is shown and selectable as the default output device.
- The on-screen volume **overlay icon** is now freely choosable per control: pick any running app's icon, or **upload your own image** (set it under a control's *Overlay icon* picker). Picking an app icon also works again — a chosen app icon previously failed to show on the overlay (#121, #122).
- Java 25 is now required to run the software. The installer will include it.
- The Windows installer now closes a running PCPanel by itself before updating, instead of asking you to close it manually — it shuts the running instance down cleanly (saving your settings) and only force-closes it as a fallback.
- **One-click updates on Windows and Linux**: when a new version is available, the notification's "Update & restart" button installs it and restarts the app for you — no manual download or clicking through an installer. On **Windows** it runs the installer silently (keeping your existing install location); a **Linux AppImage** updates itself in place, downloading only the changed parts; and a **Flatpak** updates from its hosted repository. The page you started from reconnects on its own and confirms with a short "up to date" dialog. On macOS the notification still links to the download page.
- New update settings (under "Check for updates on startup"): **Automatically install updates** (Windows and Linux, off by default) applies a newer version on startup without any prompts; and **Check for pre-release versions** opts in to in-development snapshot builds rather than only stable releases.
- **Linux install for automatic updates**: install the Flatpak from the hosted repository via a `.flatpakref` link to get background updates through your software center (GNOME Software / KDE Discover) or `flatpak update`; the AppImage self-updates through its bundled updater. A one-shot `.flatpak` bundle is still attached to each release but does not receive updates. See [linux.md](linux.md#updating).
- The Settings → Debug page has a new **Check for updates now** button that runs the update check on demand — surfacing the new-version popup if one is found, or confirming you're already up to date.
- #87 - Experimental macOS support (community contributed by Choaterboater, ported to the new Quarkus build). Device volume/mute/default-device switching via Core Audio, keystrokes, shortcuts and Music/Spotify media control. See the [macOS instructions](mac.md).
- (macOS) **Per-application volume / mute and focused-app volume**, on macOS 14.4 or newer, implemented natively with Core Audio process taps — no extra software needed. PCPanel taps the target app's audio and re-renders it at the dial's volume; returning the dial to full volume detaches from the app's audio path entirely. Requires the *System Audio Recording* permission (macOS prompts on first use). Tested with automated audio-measurement tests and a native build on GitHub's macOS (Apple Silicon) CI runners, but **not yet on an actual Mac in real use** — treat it as experimental and please report how it behaves.
- Profiles are now saved on application exit, so a change made right before quitting is no longer lost.
- Added support for Elgato Wave Link, enable it in the settings to add the dial/button commands
    - Input devices not yet supported (I don't have one so can't debug)
    - Dials/sliders allow changing volume for Channels, Mixes and Output devices
    - Buttons allow setting mute state, changing the main output, add the focus app to a mix and/or toggle effects
    - **Focus-control Wave Link** (on by default, toggleable on the Wave Link settings page): when an app Wave Link controls has focus, the *Focused-app volume* dial controls that app's Wave Link channel instead of its OS volume — and it switches live the moment you add or remove the app from a channel.
    - Optional **Set volume of controlled apps**: when a Wave-Link-controlled app has focus, pin its OS volume to a configurable percentage (default 100%) so Wave Link does the real mixing — e.g. an app you'd dropped to 50% jumps back up once Wave Link controls it.
- Added support for Home Assistant — control your smart home from your dials and buttons
    - Configure one or more servers (base URL + long-lived access token) on the Home Assistant settings page; actions pick the server automatically when there's only one
    - Actions are pasted as YAML straight from Home Assistant's Developer Tools → Actions page (with a link to open it), so anything Home Assistant can do is available
    - Buttons perform any action; dials map their position into the action — use `{{ value }}` with a min/max range or a translate formula (e.g. a light's brightness or color temperature)
    - Configurable debounce so a moving dial doesn't flood Home Assistant: the first move is sent instantly, then at most one update per the configured interval, and the final value is always sent
- Added support for **Discord** — control your Discord voice state from your dials and buttons. Discord only grants voice control to an application's owner, so each user registers their own free Discord app once and pastes its Client ID + Secret on the Discord settings page (a step-by-step setup checklist is shown in-app); it connects over Discord's local IPC — no bot, no token in the cloud.
    - **Mute & deafen** buttons — mute/unmute or deafen/undeafen yourself, or locally mute another member (only changes what *you* hear). One Mute command with a target picker: yourself or any user.
    - **Volume** dials — your microphone, your output (how loud you hear everyone), or how loud you hear a specific member, each with an optional *unmute/undeafen when changed*.
    - **Join / leave** a voice channel from a button (pick from your servers' voice channels).
    - **Screen share** and **toggle camera** buttons — share via Discord's own picker ("Choose in Discord"), the focused window, or a specific app. Per-window sharing by PID is best-effort (it uses an undocumented Discord RPC command); the picker mode is reliable.
    - The per-control **mute color** follows your Discord self-mute, self-deafen and a user's local-mute state — including when you toggle it in Discord directly.
    - Target pickers are searchable and list the members you've controlled plus, optionally, your **Discord friends** (needs the Social SDK Terms accepted for your app).
- New General setting **Focus volume skips controlled apps** (off by default): when the focused app is already controlled elsewhere — an App-volume action on another control, or a Wave Link channel — the focused-app volume dial leaves it alone instead of fighting that dedicated control.
- #49 - New **Focus Volume Override** settings tab: redirect the *Focused-app volume* dial elsewhere for chosen apps. Each rule has one or more source apps; when any of them is focused the dial drives the rule's targets instead. Targets can be any volume action (App/Device volume, Wave Link channel, OBS source, generic HTTP/MQTT/OSC output, …) and are all controlled at once, on every audio device the target plays on. An optional **also control the source app** toggle covers apps that don't play audio themselves but spawn a helper that does — point Steam at `steamwebhelper.exe` and leave the silent launcher alone, or control every browser at once from one dial. A **detect focused app** button captures whatever Windows reports as focused (which often isn't the launcher — Steam's window is `steamwebhelper.exe`), so picking the right source isn't guesswork.
- **Push-to-talk** — buttons can now run a separate set of actions when *released*, not just when pressed (e.g. unmute on press, mute on release). Configure it under the new "On release" tab when editing a button.
- New generic output actions for dials and buttons, so you can drive almost anything:
    - **HTTP request** (URL, method, headers, body), **MQTT publish** (topic + payload, reusing the MQTT connection) and **OSC send** (address).
    - On a dial the position maps into the message via `{{ value }}` with a min/max range or a translate formula; on a button it sends at full scale — the same value model as the Home Assistant action.
- Expanded **OBS** actions: start/stop/toggle streaming, recording (including pause/resume), virtual camera and replay buffer — alongside the existing scene switch, source mute and source volume.
- The per-control **mute color** now follows OBS and Wave Link *mute buttons* too, not just their volume dials: a button that mutes an OBS source or a Wave Link channel lights its control in the muted color while that target is muted.
- Attempts to improve Wayland tray support (now works on Ubuntu)
- #74 - (Linux) New audio sessions should trigger initial volume setting
- #74 - (Linux) New setting 'Force application volume to panel volume', this tries to reset the volume when an application changes it. This seems to solve for instance Firefox from going back to 100% when playing a new song.
- #74 - (Linux) Allow using [kdotool](https://github.com/jinliu/kdotool) for getting the active window on Wayland and control its volume, see linux instructions for more information
- #88 - (Linux) Focus volume now works for sandboxed (Flatpak) apps. Flatpak apps report a sandbox-internal PID to PipeWire that never matched the host PID from KWin, so the focused-app knob silently did nothing; it now also matches the focused window's app id (`pipewire.access.portal.app_id`) across the sandbox boundary.
- (Linux) `kdotool` is now **bundled** with the `.deb`, AppImage and Flatpak, so focus volume works out of the box on KDE Plasma (Wayland and X11) without installing anything. Inside the Flatpak it runs in the sandbox and drives the host KWin over D-Bus. `kdotool` covers X11 too, so `xdotool` is no longer needed alongside it. If no window tool is available the app now logs a clear warning and shows a desktop notification instead of failing silently.
- (Linux) The version shown in the UI now includes the build number for official GitHub builds (e.g. `v2.0.123`) instead of just `v2.0-SNAPSHOT`.
- There is now a **Quit** button in the settings (General tab), so you can stop the app from the UI on any platform instead of killing it from a terminal — handy on macOS, which has no tray icon yet (#104).
- When no device is connected the UI shows a clear "No PCPanel connected" state with platform-specific help (the Linux device-access rule, the macOS Input Monitoring permission) instead of an endless spinner (#104).
- First run now opens the UI in your browser with a short welcome and a link to the setup instructions, and there's a new General setting to **open the UI in the browser whenever the app starts** (off by default — it otherwise just sits in the tray). On Windows the browser also opens once right after installing.
- #105 - (macOS) Fixed every Core Audio volume and mute action failing with a JNA reflection error in the packaged app (`ByteByReference` was not registered for the native image).
- #100 - (Linux) The Wayland tray now has a proper right-click menu — **Open PCPanel**, **Open settings folder** (the data dir holding your `profiles.json`, with `logs/` inside it) and **Quit** — matching the Windows tray, instead of quitting the app on a right or middle click.
- #106 - (macOS) Fixed the audio device dropdown ignoring clicks: picking a device now actually selects it. The option list could rebuild mid-click and drop the click; it no longer does (also fixes the Wave Link channel/mix dropdowns).
- #107 - (Linux) Fixed the system tray not appearing in the Flatpak — the sandbox was missing permission to own its tray name.
- #107 - (Linux) Fixed devices being detected but never opening. The bundled HID library now uses the **hidraw** backend, which needs a `hidraw` udev access rule. The `.deb` installs it automatically; AppImage/Flatpak/manual installs must add the new `hidraw` lines to their rule (see [linux.md](linux.md)) — a usb-only rule from an older version is no longer enough.

## [1.7.1]

- #79 - Added Wayland system tray support via SNI protocol (thanks to @ldumancas)

## [1.7]

**Warning:** This version uses a new format for the savefile.
A backup will be made when converting. If you want to downgrade to a previous version, you can restore the backup.

**New:**

- #38 - Add double click action to buttons
- It is now possible to add more than one action to a button or slider
    - There is also an option to run them all at once when a button is pressed, or sequentially
    - Dials currently only support all at once
- #41 - Dial/Slider values are applied when VoiceMeeter starts
- Dial/Slider values are applied when OBS starts
- #39 - Allow showing the actual volume number (0-100, linear) and additional color settings in overlay
- Dials/sliders can be inverted (combined with multiple commands, this will make it possible to cross-fade, but volume levels aren't useful for that yet)
- The overlay allows showing the actual value (this differs from the slider state when using logarithmic scaling)
- #59 - Additional overlay options (colors, rounding, size and position)
- #45 - Voicemeeter string values are now supported for advanced button actions
- #67 - It's now possible to add a 'dead-zone' (move-start/end) to the dials and sliders which allows better control of multiple items at the same time
- #69 - It's now possible to connect to mqtt. This is a two-way connection for the led's
- #69 - The mqtt option also allows Home Assistant auto-discovery

**Fixes:**

- Pressing escape when a dialog is open will close the dialog
- Version check is done using the GitHub version api and will notify when a new snapshot is available
- [Linux] #44 - pactl commands are run in English so that their output can be parsed correctly
- [Windows] #57 - The end focused task command works again
- #58 - VoiceMeeter lowest value is now 60 instead of -inf making it behave better

**Fixes within the snapshot:**
(not relevant when not upgrading from a previous snapshot)

- Commands can be removed again
- Commands that are not supported or not enabled are not shown

## [1.6]

**New:**

- [Windows] There is now also an advanced toggle that allows changing the media/communication devices through toggles
- There is now a slider for device brightness. This will apply to all device options. It's also possible to adjust the device brightness via a knob/slider.
- #22 - Mute override colors also work when controlling OBS input volume
- Button action to toggle focus mute ([from request](https://www.reddit.com/r/PCPanel/comments/zyh3sr/toggle_muteunmute_focused_application/))
- Some button actions (the default device toggles) now also show overlay hints ([from request](https://www.reddit.com/r/PCPanel/comments/zhun8a/feature_suggestion_add_a_little_indicatoroverlay/))
- #26 - Allow switching default device for a process (specific or follow focus)
- #27 - Initial support for OSC (Open Sound Control) protocol
- #29 - VoiceMeeter mute state support

**Fixes:**

- If it wasn't possible to get the executable for a path, the AppFinder dialog would not show any results
- When the connection to OBS fails with an error, the reconnect attempts will still be done
- [Windows] Some additional checks are being done in the c++ parts so that the application should crash less (or hopefully not at all anymore)
- [Linux] The application doesn't use `pacmd` anymore, only `pactl` to also be compatible with PipeWire
- [Linux] The application can start when no tray extensions are available
- [Linux] It's possible to disable the tray icon by adding `-Ddisable.tray` as a command line parameter
- [Linux] All audio streams for a process will be changed when a process is controlled
- [Linux] Processes without a PID or Executable can be controlled
- Starting the application again (when skipfilecheck is not specified) will show the main window
- #24 - Controlling Discord via focus volume would also change the microphone volume
- The mute color should not overwrite the color configuration anymore
- The application should start with the profile that was last used (unless a Main profile is specified)

## [1.5]

**New:**

- Added a feature that might fix twitching sliders on faulty hardware (#6)
- [Linux] Allow controlling input volume (#10)
- Allow configuring what the mute override color follows
- OBS Websocket 5 (OBS 28) support. Don't use this version of the software if you are still using OBS 27 or lower without the Websocket 5 plugin.
- [Windows] An option was added to show an overlay when volume is changed and to show icons of the controlled applications in the main ui.
  From [request](https://www.reddit.com/r/PCPanel/comments/xf14ol)

**Fixes:**

- An error would be logged when the mute override service triggered while a device did not use custom colors
- The application names are now case-insensitive for volume changing or muting
- Profile switching using a shortcut is disabled on Linux, it crashed the VM on certain distros
- OBS volume range is now from -97 (-inf db) to 0 instead of -100 to 26
- Removed Roboto font, hoping to fix [this issue](https://www.reddit.com/r/PCPanel/comments/xh0dy4/)

## [1.4]

**New:**

- Added button action to set the default device based on the (partial) name. This might be helpful if Windows reconnects devices with different id's.
- The 'Toggle device' action only works for all output or all input devices, not a combination of both
- Allow controlling only Spotify with the media keys instead of any application that is playing sound (fix for #3)

**Fixes:**

- When connecting a mini or rgb for the first time, an NPE would occur which would prevent the software from finding the device.
- The right-click link to open lighting options was broken, should actually work now.
- Fix the process picker, it gave a ClassCastException
- Allow setting system sounds when the process does not have pid 0
- It's possible to drag audio devices into the Selected Devices list in the Toggle Device button option again (fix for #2)
- Updated JNativeHook so that dead keys keep working (fix for #4)
- Applications that have multiple audio sessions should now be controlled correctly

## [1.3]

**New:**

- When there is no saved profile but there is one from the original software, ask to migrate on startup
- Right clicking a knob or slider opens the lighting dialog
    - Middle click already triggered the click action (I did not know that)
- It's now possible to configure a 'Mute override' color which will show a different color when the controlled device is muted
- Volume change actions now have an option to unmute the device/process
- The App Finder dialogs have a filter field
- An option was added to assign a shortcut to profiles to switch between them
- **Initial Linux compatibility**
    - A lot of options probably won't work correctly yet
    - The UI seems a bit buggy on Ubuntu 22.04 (flashing/blacking out)
    - But volume controlling seems to work mostly for processes, devices and focus volume

**Fixes:**

- Its possible to configure an alternative profile folder for development purposes
- Controlling OBS volume is now done with [db's instead of mul](https://github.com/obsproject/obs-websocket/blob/4.x-compat/docs/generated/protocol.md#setvolume), this gives the slider a better range

## [1.2]

**New:**

- Added options to automatically switch to a profile when other windows get focus
- You can set a main profile which will be loaded when you start the application
- Added version checker. If a new version is released the UI will show that with a link to the download page.
- More than 2 processes can be selected for volume control
- More than 1 process can be selected for muting
- If a controlled application starts, the volume will be set immediately

**Fixes:**

- Profile save structure is changed to allow adding new features more easily
- Getting the list of running processes doesn't crash the application anymore
- The 'Open logfile' button now opens the correct folder

## [1.1.1]

- Adding/removing devices should now work

## [1.1]

- Added SndCtrl.dll as a replacement for sndctrl.exe
- Put all changing files in the user directory (settings, log-files, etc)
- Removed dependency on MediaKeys.dll
- VoiceMeeter path can be configured
- File pickers start at their current selection
- System Sounds volume can be changed
- Terminate process dialog shows all processes, not only the ones with sound
- Removed javafx.web dependency to make the bundle smaller
- Sleep detection is now done without sndctrl.exe, turns off the lights for all devices and works on lock/unlock too
- List of devices is also done without sndctrl.exe, sndctrl.exe is no longer needed

## [1.0]

- Decompile and cleanup of original app
- Added logging framework
- JPackage installer
- Make PCPanel start after install
- Add autostart registry entry and allow not installing shortcuts
- Store saved state in user profile
- Changed title and version number
