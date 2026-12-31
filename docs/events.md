# CDI event catalog

This app wires its subsystems together largely through the **CDI event bus**
(`jakarta.enterprise.event.Event#fire` + `@Observes`) rather than direct calls. That keeps modules
decoupled, but there is no compile-time "who handles this?" link, so this file is the map. Keep it
up to date when you add or remove an event or an observer.

> Note: several producers fire through a generic `Event<Object>` (e.g. `SaveService`, `Voicemeeter`,
> `DeviceCommunicationHandler`), so the firer is not always greppable by event type. The tables below
> list the primary producer(s); search for the event's class name to find every observer.

## Lifecycle (Quarkus framework events)

| Event | Fired by | Observed by |
|-------|----------|-------------|
| `StartupEvent` | Quarkus | `SaveService` (priority 1, fires the initial `SaveEvent`), `DeviceScanner`, `AppShutdownState`, `TrayInitializer`, `SndCtrlPulseAudio`, `OverlayDemoTrigger`, `WindowsInstallerUpdater` (clears earlier downloads from the install folder) |
| `ShutdownEvent` | Quarkus | `SaveService`, `DeviceScanner`, `AppShutdownState`, `AlertLighting`, `AlertService` and `FeedbackService` (priority 1: stop notification-light frames, relights and device feedback before the lights-off), `GlobalShortcutService` (priority 1: runs the release of held shortcuts), `ScheduledJobsPause` (priority 1: no `@Scheduled` job starts any more), `SleepDetector` |

## Hardware input

| Event | Fired by | Observed by |
|-------|----------|-------------|
| `PCPanelControlEvent` | `InputInterpreter` | `CommandDispatcher` (runs the configured commands), `Overlay` |
| `TaskbarFlashEvent` | `WindowsShellHookMonitor`, `LinuxAttentionMonitor` | `AlertService` (notification lights) |
| `TaskbarFlashEndedEvent` | `LinuxAttentionMonitor` (no window of the app asks any more) | `AlertService` (notification lights) |
| `TakeoverPendingEvent` | `InputInterpreter` (via `SoftTakeover`) | `Overlay` ("move to N% to take over") |
| `ButtonFeedbackEvent` | button actions, from inside the press's `TemplateContext`: the mute actions, *Set default device*, *Cycle default device*, *Send app to audio device*, *Switch profile*, *Run dial actions at a level*, *Select bank*, *Stream Deck action* (once Stream Deck answered) | `Overlay` (shows what the button did, unless the button's actions carry a typed overlay text) |
| `ButtonClickEvent` | `InputInterpreter` | `InputInterpreter` (self, click resolution), `MqttDeviceService` |
| `DeviceCommunicationHandler.KnobRotateEvent` | `DeviceHolder` (re-fires from the HID handler), `MidiProvider` | `InputInterpreter`, `EventBroadcaster` (→ UI), `MqttDeviceService`, `OSCService`, `MovedControls` (`{{ panel.….moved }}`, `{{ panel.last }}`), `FeedbackService` (after `InputInterpreter`: what reads the control's position), `VirtualDeviceOverlay` (draws it), `GlobalShortcutService` (which device was used last) |
| `DeviceCommunicationHandler.ButtonPressEvent` | `DeviceCommunicationHandler`, `MidiProvider` | `InputInterpreter`, `EventBroadcaster` (→ UI), `MqttDeviceService`, `OSCService`, `FeedbackService` (lit while held), `ControlMapService` (hides what the controls do once its button comes up), `VirtualDeviceOverlay` (closes a device shown while its button is held), `GlobalShortcutService` (which device was used last) |
| `ShortcutPressEvent` | `GlobalShortcutService` (the keys of a global shortcut went down or came up) | `ControlMapService`, `VirtualDeviceOverlay` (as for a button) |

## Device lifecycle

| Event | Fired by | Observed by |
|-------|----------|-------------|
| `DeviceScanner.DeviceConnectedEvent` | `DeviceScanner` | `DeviceHolder` |
| `DeviceScanner.DeviceDisconnectedEvent` | `DeviceScanner` | `DeviceHolder`, `InputInterpreter` (runs the release of held buttons), `EventBroadcaster` (→ UI), `VirtualInput` (forgets what the mouse held), `ControlMapService` (hides that device's controls), `VirtualDeviceOverlay` (closes that device) |
| `DeviceHolder.DeviceFullyConnectedEvent` | `DeviceHolder` | `EventBroadcaster` (→ UI), `MuteColorService`, `MqttDeviceService`, `FeedbackService` (starts its tick once a device can show something) |

## Profile & configuration

| Event | Fired by | Observed by |
|-------|----------|-------------|
| `SaveService.SaveEvent` | `SaveService` (on load and after saves) | `DeviceHolder`, `Overlay`, `GlobalShortcutService` (asks the system for the keys), `MqttService`, `MqttDeviceService`, `OSCService`, `WaveLinkService`, `SleepDetector` (relights if sleep detection was switched off while dark), `AlertService` (takes in the notification lights and wakes its threads), `SonarService` (recomputes the poll in-use gate from every profile's commands), `FeedbackService`, `MidiProvider` (reopens a device whose stored template differs, as after an undo, and opens and closes virtual devices as the save has them) |
| `ProfileSwitchedEvent` | `Device`, `DeviceResource` | `EventBroadcaster` (→ UI), `MuteColorService`, `FeedbackService`, `AlertService` (its lists of conditions), `ControlMapService` (shows the controls of the new profile) |
| `BankChangedEvent` | `BankSwitcher` (*Select bank*) | `FeedbackService` (moves the fader, names the bank on the display), `MuteColorService`, `AnalogBandColorService`, `EventBroadcaster` (→ UI), `ControlMapService` (shows the controls of the new bank) |
| `SaveService.SaveEvent` (offline devices) | `SaveService` | `EventBroadcaster.onSave` (shows saved devices that are not connected, `device_removed` for one that left the save) |
| `FeedbackRefreshEvent` | `MidiProvider.testOutput` (an output test ended), `MidiProvider` (the UI opened: its virtual devices; one of them is shown on the screen), `VirtualInput` (the mouse let go of a control), `AlertService` (a control shows another notification, or that one's count, title or text changed) | `FeedbackService` (shows the device's whole state again, focus-dependent controls included) |
| `EventBroadcaster.BanksChangedEvent` | `DeviceResource` (control page save), `ChooseAppService` (an app chosen, or the focused app put, into a running bank) | `EventBroadcaster` (→ UI) |
| `EventBroadcaster.OutputChangedEvent` | `DeviceResource` | `EventBroadcaster` (→ UI) |
| `OutputLevelsChangedEvent` | `MidiProvider.MidiDevice` (a level output, light or display was sent something new) | `EventBroadcaster` (→ UI, and the snapshot), `VirtualDeviceOverlay` (draws it) |
| `ControlPositionEvent` | `MidiProvider.MidiDevice` (a virtual device's fader or knob follows the level of what it controls) | `DeviceHolder` (keeps the position), `EventBroadcaster` (→ UI), `VirtualDeviceOverlay` (draws it) |
| `UiOpenEvent` | `EventWebSocket` (the first UI connected, or the last one left) | `MidiProvider` (virtual devices show things only while the UI is open or they are on the screen) |
| `DeviceOnScreenEvent` | `VirtualDeviceOverlay` (a virtual device is shown on the screen, or none is any more) | `MidiProvider` (that device shows things, also with the UI closed) |
| `VirtualFunctionEvent` | `VirtualFunctions` (the drawing of a virtual device shows another function) | `EventBroadcaster` (→ UI), `VirtualDeviceOverlay` (draws it) |
| `FollowingOutputsChangedEvent` | `FeedbackService` (which outputs follow something changed: a light's condition template or actions' state, a ring's level, a meter) | `EventBroadcaster` (→ UI, and the snapshot) |
| `DiscordSpeakingEvent` | `DiscordService` (someone in your voice channel starts or stops talking) | `AlertService` (conditions, at once); as `IntegrationStateChanged` |
| `DiscordSelectionChangedEvent` | `DiscordSelection` (*Select a member*) | `FeedbackService` |
| `LightingChangedEvent` (`EventBroadcaster.LightingChangedEvent`) | `DeviceResource` | `EventBroadcaster` (→ UI) |
| `LightingChangedToDefaultEvent` | `Device`, `DeviceResource` | `MuteColorService`, `VoiceMeeterMuteService` |
| `VisualColorsChangedEvent` (`EventBroadcaster.…`) | `DeviceResource` / `CommandsResource` / `MuteColorService` | `EventBroadcaster` (→ UI) |
| `KnobSettingChangedEvent` (`EventBroadcaster.…`) | `DeviceResource` | `EventBroadcaster` (→ UI) |
| `AssignmentChangedEvent` (`EventBroadcaster.…`) | `DeviceResource`, `CommandsResource` | `EventBroadcaster` (→ UI) |
| `DeviceRenamedEvent` (`EventBroadcaster.…`) | `DeviceResource` | `EventBroadcaster` (→ UI) |
| `GlobalBrightnessChangedEvent` | `MqttDeviceColorService` | `MqttDeviceService` |
| `BrightnessOwnerChangedEvent` (`BrightnessService.…`) | `BrightnessService` (a button set or released the brightness; a save added or removed a brightness dial) | `EventBroadcaster` (→ UI `brightness_owner`, which grays out the brightness slider) |

## Native audio

| Event | Fired by | Observed by |
|-------|----------|-------------|
| `AudioDeviceEvent` | `AudioDevice` / `OsxAudioDevice` | `MuteColorService`; as `IntegrationStateChanged` |
| `AudioSessionEvent` | `AudioSession` / `WindowsAudioDevice` | `MuteColorService`, `NewSessionVolumeService`, `MutedAtZero` (unmutes an app raised from 0 while it was silent); as `IntegrationStateChanged` |
| `AudioReadyEvent` | `SndCtrlWindows` (once the DLL has listed devices and sessions) | `AudioReadyVolumeService` |
| `LinuxDeviceChangedEvent` | `PulseAudioEventListener` | `SndCtrlPulseAudio` |
| `LinuxSessionChangedEvent` | `PulseAudioEventListener` | `SndCtrlPulseAudio` |

## Integrations

`IntegrationStateChanged` is the one type to observe for "something an integration knows changed", whichever it is: an
interface whose `source()` names the integration (`apps`, `audio`, `discord`, `homeAssistant`, `media`, `mqtt`, `obs`,
`sensors`, `sonar`, `streamDeck`, `voicemeeter`, `waveLink`). The events below marked *as `IntegrationStateChanged`* implement it, and
`StateChangedEvent` is its plain form for every other change. It is fired once the new state can be read (a
`StateChangedEvent` only when it differs), on the source's own thread and often in bursts, so an observer queues its work and returns. A new
integration whose state templates, lights or levels read must fire it.

| Event | Fired by | Observed by |
|-------|----------|-------------|
| `IntegrationStateChanged` (interface) | every source below, `AudioDevice`/`AudioSession` | `FeedbackService` (refreshes MIDI devices, at most every 50 ms) |
| `StateChangedEvent` | `HomeAssistantStates` (a followed entity changed, or the connection was lost), `PolledMediaPlayback` (the players differ), `OBS` (an output, a scene or a source's volume changed, or a connection closed from here), `MqttService` (connected or not), `MqttTopics` (another message on a followed topic), `PlayingApps`, `RunningApps` and `SensorTemplateNamespace` (what they read while something asks differs), `VoiceMeeterMuteService` (after a `VoiceMeeterDirtyEvent`, once the mute states are read), `Voicemeeter` (connection lost), `SonarService` (a level written here), `StreamDeckStates` (the deck differs), `SndCtrlWindows`/`SndCtrlPulseAudio`/`SndCtrlOsx` (another default device; on Linux also the device list, a stream volume written here and other stream changes) | as `IntegrationStateChanged` |
| `OBSConnectEvent` | `OBS` | `MuteColorService`, `ObsConnectedVolumeService`; as `IntegrationStateChanged` |
| `OBSMuteEvent` | `OBS` (from the websocket client callback) | `MuteColorService`; as `IntegrationStateChanged` |
| `IntegrationStatusChangedEvent` | `IntegrationStatusService` (an integration connected or lost its connection) | `EventBroadcaster` (→ UI `integration_status`, replayed to clients that connect later) |
| `VoiceMeeterConnectedEvent` | `Voicemeeter` | `VoiceMeeterConnectedVolumeService`; as `IntegrationStateChanged` |
| `VoiceMeeterDirtyEvent` | `Voicemeeter` (looks once a second, and every 100 ms while something shows its state) | `VoiceMeeterMuteService` |
| `VoiceMeeterMuteEvent` | `VoiceMeeterMuteService` | `VoiceMeeterMuteResolver` (mute-color) |
| `WaveLinkChangedEvent` | `WaveLinkService` (Wave Link state incl. mute changed, its focused app changed, or it became ready) | `MuteColorService`; as `IntegrationStateChanged` |
| `DiscordChangedEvent` | `DiscordService` (Discord voice/mute/deafen state changed) | `MuteColorService`; as `IntegrationStateChanged` |
| `MuteOverridesDirtyEvent` | mute-color resolvers (e.g. `VoiceMeeterMuteResolver` after caching a mute change), `StreamDeckStates` (an action changed state, or to see whether a light still follows one) | `MuteColorService` |
| `MqttStatusEvent` | `MqttService` | `MqttDeviceService`, `MqttTopics` (forgets the messages of the previous broker) |
| `SonarChangedEvent` | `SonarService` (a local write changed a mute; a poll picked up a state change; the mode went away or Sonar was switched off) | `MuteColorService`; as `IntegrationStateChanged` |

## System & UI

| Event | Fired by | Observed by |
|-------|----------|-------------|
| `SystemEvent` (sleep/wake/wake-with-displays-off/lock/display-off/display-on) | `WindowsSystemEventService` / `LinuxSystemEventService` / `MacSystemEventService` | `SleepDetector`, `LightingTrace` (records it while the lighting trace is on) |
| `PanelsDarkEvent` (`dark`, `awake`: dark for a lock/display-off only, not sleep) | `SleepDetector` (before the lights-off for sleep/lock/display-off; again when a dark PC goes to sleep or wakes still dark; after the relight on wake) | `AlertLighting` (no notification-light frames while dark; repaints on wake), `AlertService` (no notification-light relights while dark; with *Keep notification lights on while locked* and `awake`, asks `SleepDetector.showDarkFrame` instead), `VisualizerService` (wakes to park, or with *Keep the music visualizer running while locked* and `awake`, to carry on onto dark frames) |
| `FrontWindowChangedEvent` | `KwinFocus` (KDE: another window came to the front) | `LinuxProcessHelper` (looks the window up anew), then `LinuxWindowFocusPoller` (fires `WindowFocusChangedEvent`) |
| `WindowFocusChangedEvent` | focus watchers | `IntegrationAppWatcher` (connects an integration whose app came to the front), `DeviceHolder`, `ProfileWindowFocusService`, `MuteColorService` (a focused-app control's muted color tracks the app that now has focus), `AlertService` (clears the focused app's taskbar-flash lights), `FeedbackService` (refreshes controls that follow the focused app) |
| `ShowMainEvent` | `FileChecker`, `StatusNotifierItemImpl`, `TrayServiceWin`, `DBusMenuImpl`, `CommandOpenWebUi`, `StartupOnboarding`, `AgentOAuthResource` (an agent logs in from a browser without a session), `VirtualDeviceOverlay` (a right-click opens the control) | `ShowMainService` (optional `redirect` lands the browser on a named in-app path, e.g. the tray's "Report a problem" → `/?report=1`) |
| `OpenFolderEvent` | `TrayServiceWin`, `DBusMenuImpl` (tray "Open settings folder") | `ShowMainService` (reveals the folder in the OS file manager) |
| `NewVersionAvailableEvent` | `VersionChecker` | (UI/notification consumers) |
| `AgentRequestsChangedEvent` | `AgentRequests` (when what agents wait for the user to agree to changes) | `EventBroadcaster` (→ UI `agent_requests`, replayed to clients that connect later) |
| `AgentChangedSettingsEvent` | `AgentEditor` (when an agent changes the curve library, or takes a change back) | `EventBroadcaster` (→ UI `settings_changed`, which reads the settings again) |
| `AlertsLitEvent` | `AlertService` (when the notification lights showing change, previews included) | `EventBroadcaster` (→ UI `alerts_lit`, replayed to clients that connect later) |

---

The `Ws*` events under `rest/model/ws/` are **not** CDI events — they are the JSON DTOs
`EventBroadcaster` serializes and pushes to the Angular UI over the `/ws/events` websocket. The
backend→UI flow is always: a CDI event above → `EventBroadcaster` `@Observes` it → builds the
matching `Ws*` DTO → `EventWebSocket.broadcast(...)`.
