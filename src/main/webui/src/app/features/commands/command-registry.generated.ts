// GENERATED FILE — do not edit. Source: @CommandMeta on the command classes
// (com.getpcpanel.**.command). Regenerate via CommandRegistryGeneratorTest.
import { IconName } from '../../ui';
import type { CommandCategory, CommandKind, Integration } from './command-catalog';

export interface GeneratedCommand {
  type: string;
  label: string;
  category: CommandCategory;
  kinds: CommandKind[];
  integration?: Integration;
  icon: IconName;
  /** previous _type id(s) for joining hand-written field schemas keyed by the old id */
  legacy?: string;
  /** the action's current level can be read back (LevelReadable) */
  levelReadable?: boolean;
}

export const GENERATED_COMMANDS: GeneratedCommand[] = [
  { type: 'analogbands.change', label: 'Action on change', category: 'system', kinds: ['dial'], icon: 'rotate-cw' },
  { type: 'analogbands.ranges', label: 'Stepped switch', category: 'system', kinds: ['dial'], icon: 'stairs-arrow-up-right', legacy: 'com.getpcpanel.commands.command.CommandAnalogBands' },
  { type: 'analogbands.steps', label: 'Action per step', category: 'system', kinds: ['dial'], icon: 'footprints' },
  { type: 'clipboard.set', label: 'Set clipboard', category: 'system', kinds: ['button'], icon: 'clipboard' },
  { type: 'com.getpcpanel.commands.command.CommandVoiceMeeterBasic', label: 'Voicemeeter — strip or bus', category: 'integration', kinds: ['dial'], integration: 'voicemeeter', icon: 'sliders' },
  { type: 'com.getpcpanel.commands.command.CommandVoiceMeeterBasicButton', label: 'Voicemeeter — strip or bus button', category: 'integration', kinds: ['button'], integration: 'voicemeeter', icon: 'sliders' },
  { type: 'device.brightness', label: 'Brightness', category: 'system', kinds: ['dial'], icon: 'sun', legacy: 'com.getpcpanel.commands.command.CommandBrightness' },
  { type: 'device.show-controls', label: 'Show what the controls do', category: 'system', kinds: ['button'], icon: 'grid' },
  { type: 'device.show-virtual', label: 'Show a virtual device', category: 'system', kinds: ['button'], icon: 'sliders' },
  { type: 'dial.set-value', label: 'Run dial actions at a level', category: 'system', kinds: ['button', 'dial'], icon: 'gauge' },
  { type: 'discord.join-voice', label: 'Discord — join voice', category: 'integration', kinds: ['button'], integration: 'discord', icon: 'phone', legacy: 'com.getpcpanel.discord.command.CommandDiscordJoinVoice' },
  { type: 'discord.leave-voice', label: 'Discord — leave voice', category: 'integration', kinds: ['button'], integration: 'discord', icon: 'phone-off', legacy: 'com.getpcpanel.discord.command.CommandDiscordLeaveVoice' },
  { type: 'discord.mute', label: 'Discord — mute', category: 'integration', kinds: ['button'], integration: 'discord', icon: 'mic-off', legacy: 'com.getpcpanel.discord.command.CommandDiscordMute' },
  { type: 'discord.screen-share', label: 'Discord — screen share', category: 'integration', kinds: ['button'], integration: 'discord', icon: 'screen-share', legacy: 'com.getpcpanel.discord.command.CommandDiscordScreenShare' },
  { type: 'discord.select-user', label: 'Discord — select a member', category: 'integration', kinds: ['button'], integration: 'discord', icon: 'users' },
  { type: 'discord.selected-user-mute', label: 'Discord — mute the selected member', category: 'integration', kinds: ['button'], integration: 'discord', icon: 'user-x' },
  { type: 'discord.selected-user-volume', label: 'Discord — selected member\'s volume', category: 'integration', kinds: ['dial'], integration: 'discord', icon: 'user', levelReadable: true },
  { type: 'discord.self-deafen', label: 'Discord — deafen self', category: 'integration', kinds: ['button'], integration: 'discord', icon: 'headphone-off', legacy: 'com.getpcpanel.discord.command.CommandDiscordSelfDeafen' },
  { type: 'discord.toggle-video', label: 'Discord — toggle camera', category: 'integration', kinds: ['button'], integration: 'discord', icon: 'camera', legacy: 'com.getpcpanel.discord.command.CommandDiscordToggleVideo' },
  { type: 'discord.volume', label: 'Discord — volume', category: 'integration', kinds: ['dial'], integration: 'discord', icon: 'headphones', legacy: 'com.getpcpanel.discord.command.CommandDiscordVolume', levelReadable: true },
  { type: 'display.brightness', label: 'Monitor brightness', category: 'system', kinds: ['dial'], icon: 'sun', levelReadable: true },
  { type: 'display.off', label: 'Turn displays off', category: 'system', kinds: ['button'], icon: 'monitor-off' },
  { type: 'homeassistant.action', label: 'Home Assistant — perform action', category: 'integration', kinds: ['button'], integration: 'homeassistant', icon: 'house', legacy: 'com.getpcpanel.homeassistant.command.CommandHomeAssistantAction' },
  { type: 'homeassistant.value', label: 'Home Assistant — perform action with a value', category: 'integration', kinds: ['dial'], integration: 'homeassistant', icon: 'house', legacy: 'com.getpcpanel.homeassistant.command.CommandHomeAssistantValue', levelReadable: true },
  { type: 'keyboard.keystroke', label: 'Keystroke', category: 'system', kinds: ['button'], icon: 'keyboard', legacy: 'com.getpcpanel.commands.command.CommandKeystroke' },
  { type: 'keyboard.media', label: 'Media', category: 'system', kinds: ['button'], icon: 'play', legacy: 'com.getpcpanel.commands.command.CommandMedia' },
  { type: 'mqtt.publish', label: 'MQTT publish', category: 'system', kinds: ['dial', 'button'], icon: 'message-square', legacy: 'com.getpcpanel.commands.command.CommandMqttPublish' },
  { type: 'obs.action', label: 'OBS — stream / record', category: 'integration', kinds: ['button'], integration: 'obs', icon: 'film', legacy: 'com.getpcpanel.commands.command.CommandObsAction' },
  { type: 'obs.mute-source', label: 'OBS — mute source', category: 'integration', kinds: ['button'], integration: 'obs', icon: 'mic-off', legacy: 'com.getpcpanel.commands.command.CommandObsMuteSource' },
  { type: 'obs.set-scene', label: 'OBS — switch scene', category: 'integration', kinds: ['button'], integration: 'obs', icon: 'clapperboard', legacy: 'com.getpcpanel.commands.command.CommandObsSetScene' },
  { type: 'obs.set-source-volume', label: 'OBS — source volume', category: 'integration', kinds: ['dial'], integration: 'obs', icon: 'mic', legacy: 'com.getpcpanel.commands.command.CommandObsSetSourceVolume' },
  { type: 'osc.send', label: 'OSC send', category: 'system', kinds: ['dial', 'button'], icon: 'send', legacy: 'com.getpcpanel.commands.command.CommandOscSend' },
  { type: 'output.http-request', label: 'HTTP request', category: 'system', kinds: ['dial', 'button'], icon: 'globe', legacy: 'com.getpcpanel.commands.command.CommandHttpRequest' },
  { type: 'profile.select-bank', label: 'Select bank', category: 'system', kinds: ['button'], icon: 'layers' },
  { type: 'profile.switch', label: 'Switch profile', category: 'system', kinds: ['button'], icon: 'swap', legacy: 'com.getpcpanel.commands.command.CommandProfile' },
  { type: 'program.end-program', label: 'End program', category: 'system', kinds: ['button'], icon: 'circle-x', legacy: 'com.getpcpanel.commands.command.CommandEndProgram' },
  { type: 'program.run', label: 'Run command', category: 'system', kinds: ['button'], icon: 'terminal', legacy: 'com.getpcpanel.commands.command.CommandRun' },
  { type: 'program.shortcut', label: 'Open app, file or website', category: 'system', kinds: ['button'], icon: 'external-link', legacy: 'com.getpcpanel.commands.command.CommandShortcut' },
  { type: 'sonar.mute', label: 'SteelSeries Sonar — mute', category: 'integration', kinds: ['button'], integration: 'sonar', icon: 'volume-x' },
  { type: 'sonar.volume', label: 'SteelSeries Sonar — volume', category: 'integration', kinds: ['dial'], integration: 'sonar', icon: 'volume', levelReadable: true },
  { type: 'streamdeck.action', label: 'Stream Deck action', category: 'integration', kinds: ['button'], integration: 'streamdeck', icon: 'grid' },
  { type: 'voicemeeter.advanced', label: 'Voicemeeter — any value', category: 'integration', kinds: ['dial'], integration: 'voicemeeter', icon: 'sliders-horizontal', legacy: 'com.getpcpanel.commands.command.CommandVoiceMeeterAdvanced' },
  { type: 'voicemeeter.advanced-button', label: 'Voicemeeter — any button', category: 'integration', kinds: ['button'], integration: 'voicemeeter', icon: 'toggle-right', legacy: 'com.getpcpanel.commands.command.CommandVoiceMeeterAdvancedButton' },
  { type: 'volume.app-output', label: 'Send app to audio device', category: 'audio', kinds: ['button'], icon: 'route' },
  { type: 'volume.choose-app', label: 'Choose a dial\'s app', category: 'audio', kinds: ['button'], icon: 'list' },
  { type: 'volume.default-device', label: 'Set default input or output', category: 'audio', kinds: ['button'], icon: 'star', legacy: 'com.getpcpanel.commands.command.CommandVolumeDefaultDevice' },
  { type: 'volume.default-device-advanced', label: 'Set several default devices', category: 'audio', kinds: ['button'], icon: 'split', legacy: 'com.getpcpanel.commands.command.CommandVolumeDefaultDeviceAdvanced' },
  { type: 'volume.default-device-toggle', label: 'Cycle default device', category: 'audio', kinds: ['button'], icon: 'refresh', legacy: 'com.getpcpanel.commands.command.CommandVolumeDefaultDeviceToggle' },
  { type: 'volume.device', label: 'Device volume', category: 'audio', kinds: ['dial'], icon: 'speaker', legacy: 'com.getpcpanel.commands.command.CommandVolumeDevice', levelReadable: true },
  { type: 'volume.device-mute', label: 'Device mute', category: 'audio', kinds: ['button'], icon: 'speaker-off', legacy: 'com.getpcpanel.commands.command.CommandVolumeDeviceMute' },
  { type: 'volume.focus', label: 'Focused-app volume', category: 'audio', kinds: ['dial'], icon: 'focus', legacy: 'com.getpcpanel.commands.command.CommandVolumeFocus', levelReadable: true },
  { type: 'volume.focus-mute', label: 'Focused-app mute', category: 'audio', kinds: ['button'], icon: 'focus-x', legacy: 'com.getpcpanel.commands.command.CommandVolumeFocusMute' },
  { type: 'volume.focus-to-dial', label: 'Put the focused app on a dial', category: 'audio', kinds: ['button'], icon: 'focus' },
  { type: 'volume.process', label: 'App volume', category: 'audio', kinds: ['dial'], icon: 'volume', legacy: 'com.getpcpanel.commands.command.CommandVolumeProcess', levelReadable: true },
  { type: 'volume.process-mute', label: 'App mute', category: 'audio', kinds: ['button'], icon: 'volume-x', legacy: 'com.getpcpanel.commands.command.CommandVolumeProcessMute' },
  { type: 'wavelink.add-focus-to-channel', label: 'Wave Link — add focused app to channel', category: 'integration', kinds: ['button'], integration: 'wavelink', icon: 'plus', legacy: 'com.getpcpanel.wavelink.command.CommandWaveLinkAddFocusToChannel' },
  { type: 'wavelink.change-level', label: 'Wave Link — level', category: 'integration', kinds: ['dial'], integration: 'wavelink', icon: 'audio-lines', legacy: 'com.getpcpanel.wavelink.command.CommandWaveLinkChangeLevel', levelReadable: true },
  { type: 'wavelink.change-mute', label: 'Wave Link — mute', category: 'integration', kinds: ['button'], integration: 'wavelink', icon: 'audio-lines-off', legacy: 'com.getpcpanel.wavelink.command.CommandWaveLinkChangeMute' },
  { type: 'wavelink.main-output', label: 'Wave Link — main output', category: 'integration', kinds: ['button'], integration: 'wavelink', icon: 'monitor-speaker', legacy: 'com.getpcpanel.wavelink.command.CommandWaveLinkMainOutput' },
  { type: 'webui.open', label: 'Open web UI', category: 'system', kinds: ['button'], icon: 'window' },
];
