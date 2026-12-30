import { IconName } from '../../ui';
import type { RowGroupId } from '../commands/command-rows';

/**
 * Everything a condition can be about ("when") and everything a text or level can show ("shows"), each as one row of the
 * lists. A row knows the template expression it stands for, both ways: {@link conditionOf} and {@link valueOf} write it,
 * {@link readCondition} and {@link readValue} recognize a written one, so what is saved is only ever the expression.
 */
export interface ArgSpec {
  id: string;
  label: string;
  /** Where its choices come from: a level of the variable tree (with earlier arguments filled in) or a list of the app's own. */
  from: { catalog: string } | 'apps' | 'controls' | 'sensors' | 'topic';
  /** Its place in a list (`get(0)`) rather than a name (`get('music')`). */
  number?: boolean;
  /** More than one can be chosen, kept in one argument with a line each. */
  many?: boolean;
}

interface BaseRow {
  key: string;
  group: ValueGroupId;
  name: string;
  description: string;
  icon: IconName;
  /** Other words the search finds it by. */
  words?: string;
  args: ArgSpec[];
  /** No source for it on a Mac. */
  notOnMac?: boolean;
}

export type ValueGroupId = 'notifications' | RowGroupId;

/** One thing that is so or not. */
export interface State { is: string; not: string; expr: string; }
/** What is chosen of a row with more than one: all of them, any, none, or not all. */
export const SEVERAL = { all: 'All of them', any: 'One or more of them', none: 'None of them', notAll: 'Not all of them' };

export type WhenForm =
  | { kind: 'state'; states: State[] }
  | { kind: 'number'; expr: string; unit: string; start: number }
  /** One of several; `label` is what is compared, `value` what is written of a choice ('value' of the option or its label). */
  | { kind: 'oneOf'; expr: string; from: OneOf; custom?: boolean }
  /** Is, above or below. */
  | { kind: 'compare'; expr: string }
  | { kind: 'time' }
  | { kind: 'days' }
  | { kind: 'own' };

export type OneOf = 'profiles' | 'devices-out' | 'devices-in' | 'apps' | 'players' | 'scenes' | 'banks' | 'members' | 'sonar-modes' | 'deck-states' | 'ha-states';

export interface WhenRow extends BaseRow {
  /** A notification trigger rather than a condition. */
  trigger?: 'NOTIFICATION' | 'TASKBAR_FLASH' | 'WINDOW_TITLE' | 'MIC_IN_USE';
  /** What it is about, for a title: "OBS — Is streaming". With arguments the chosen thing takes its place. */
  subject: string;
  /** What of the subject is compared: "Spotify — Volume above 70 %". */
  property?: string;
  form: WhenForm;
}

export interface ShowRow extends BaseRow {
  subject: string;
  property: string;
  expr: string;
  /** A number from 0 to 100, which a ring or meter can show too. */
  level?: boolean;
}

const LEVEL = 'Higher or lower than a number';

const app: ArgSpec = { id: 'app', label: 'App', from: 'apps' };
const device: ArgSpec = { id: 'device', label: 'Device', from: { catalog: 'audio.device' } };
const control: ArgSpec = { id: 'control', label: 'Control', from: 'controls' };
const sensor: ArgSpec = { id: 'sensor', label: 'Which', from: 'sensors' };
const topic: ArgSpec = { id: 'topic', label: 'Topic', from: 'topic' };
const source: ArgSpec = { id: 'source', label: 'Source', from: { catalog: 'obs.source' } };
const strip: ArgSpec = { id: 'strip', label: 'Strip', from: { catalog: 'vm.strip' }, number: true };
const bus: ArgSpec = { id: 'bus', label: 'Bus', from: { catalog: 'vm.bus' }, number: true };
const deckAction: ArgSpec = { id: 'action', label: 'Action', from: { catalog: 'streamDeck.action' } };
const wlChannel: ArgSpec = { id: 'channel', label: 'Channel', from: { catalog: 'wl.channel' } };
const wlChannelMix: ArgSpec = { id: 'mix', label: 'Mix', from: { catalog: 'wl.channel.get({channel}).mix' } };
const wlMix: ArgSpec = { id: 'mix', label: 'Mix', from: { catalog: 'wl.mix' } };
const wlInput: ArgSpec = { id: 'input', label: 'Input', from: { catalog: 'wl.input' } };
const wlOutput: ArgSpec = { id: 'output', label: 'Output', from: { catalog: 'wl.output' } };
const entity: ArgSpec = { id: 'entity', label: 'Entity', from: { catalog: 'ha.entity' } };
const attribute: ArgSpec = { id: 'attribute', label: 'Attribute', from: { catalog: 'ha.entity.get({entity}).attribute' } };
const member: ArgSpec = { id: 'member', label: 'Member', from: { catalog: 'discord.user' } };
const sonarChannel: ArgSpec = { id: 'channel', label: 'Channel', from: { catalog: 'sonar.channel' } };
const sonarMix: ArgSpec = { id: 'mix', label: 'Mix', from: { catalog: 'sonar.channel.get({channel}).mix' } };

const muted = (expr: string): WhenForm => ({ kind: 'state', states: [{ is: 'Muted', not: 'Not muted', expr }] });
const so = (is: string, not: string, expr: string): WhenForm => ({ kind: 'state', states: [{ is, not, expr }] });
const number = (expr: string, unit = '%', start = 50): WhenForm => ({ kind: 'number', expr, unit, start });
const oneOf = (expr: string, from: OneOf, custom = false): WhenForm => ({ kind: 'oneOf', expr, from, custom });
/** A state that what a control does is in: on or off, and muted or not. */
const onOrMuted = (path: string): WhenForm => ({ kind: 'state', states: [
  { is: 'On', not: 'Off', expr: `${path}.on` }, { is: 'Muted', not: 'Not muted', expr: `${path}.muted` }] });

type Extra = Partial<Pick<WhenRow, 'words' | 'notOnMac' | 'trigger' | 'property'>>;
function when(group: ValueGroupId, key: string, name: string, description: string, icon: IconName, subject: string, form: WhenForm, args: ArgSpec[] = [],
  extra: Extra = {}): WhenRow {
  return { key: `${group}.${key}`, group, name, description, icon, subject, form, args, ...extra };
}
function connected(group: ValueGroupId, name: string, expr: string): WhenRow {
  return when(group, 'connected', `${name} is connected`, `PCPanel reaches ${name === 'MQTT' ? 'the broker' : name}`, 'plug', name, so('Connected', 'Not connected', expr));
}

export const WHEN_ROWS: WhenRow[] = [
  when('notifications', 'notification', 'An app shows a notification', 'Until you open the app', 'bell', '', { kind: 'own' }, [], { trigger: 'NOTIFICATION', notOnMac: true }),
  when('notifications', 'flash', 'An app flashes in the taskbar', 'Until you open the app', 'taskbar', '', { kind: 'own' }, [], { trigger: 'TASKBAR_FLASH', words: 'dock' }),
  when('notifications', 'title', 'A window title contains', 'Such as (1) for a new message', 'window', '', { kind: 'own' }, [], { trigger: 'WINDOW_TITLE', notOnMac: true }),
  when('notifications', 'mic', 'An app uses the microphone', 'Such as during a call', 'mic', '', { kind: 'own' }, [], { trigger: 'MIC_IN_USE', words: 'call meeting' }),

  when('audio', 'app-muted', 'App is muted', 'One app you choose', 'volume-x', 'App', muted('audio.app.get({app}).muted'), [app]),
  when('audio', 'app-volume', 'App volume', LEVEL, 'volume', 'App', number('audio.app.get({app}).volume'), [app], { property: 'Volume' }),
  when('audio', 'app-playing', 'App plays sound', 'While you hear it', 'audio-lines', 'App', so('Playing sound', 'Silent', 'audio.app.get({app}).playing'), [app], { notOnMac: true }),
  when('audio', 'focus-muted', 'Focused app is muted', 'The app you are working in', 'focus-x', 'Focused app', muted('focusApp.muted')),
  when('audio', 'focus-volume', 'Focused-app volume', LEVEL, 'focus', 'Focused app', number('focusApp.volume'), [], { property: 'Volume' }),
  when('audio', 'output-muted', 'Default output is muted', 'The speakers or headset in use', 'speaker-off', 'Default output', muted('audio.defaultOutput.muted'), [], { words: 'speakers headphones' }),
  when('audio', 'output-volume', 'Default output volume', LEVEL, 'speaker', 'Default output', number('audio.defaultOutput.volume'), [], { property: 'Volume', words: 'speakers headphones' }),
  when('audio', 'output-is', 'Default output is', 'Such as your headset', 'headphones', 'Default output', oneOf('audio.defaultOutput.name', 'devices-out')),
  when('audio', 'mic-muted', 'Default microphone is muted', 'The microphone in use', 'mic-off', 'Default microphone', muted('audio.defaultInput.muted'), [], { words: 'input' }),
  when('audio', 'mic-volume', 'Default microphone volume', LEVEL, 'mic', 'Default microphone', number('audio.defaultInput.volume'), [], { property: 'Volume', words: 'input' }),
  when('audio', 'mic-is', 'Default microphone is', 'Such as your headset', 'mic', 'Default microphone', oneOf('audio.defaultInput.name', 'devices-in'), [], { words: 'input' }),
  when('audio', 'device-muted', 'Device is muted', 'Speakers, a headset or a microphone', 'speaker-off', 'Device', muted('audio.device.get({device}).muted'), [device]),
  when('audio', 'device-volume', 'Device volume', LEVEL, 'speaker', 'Device', number('audio.device.get({device}).volume'), [device], { property: 'Volume' }),

  when('media', 'playing', 'Something plays', 'Music or a video, in any player', 'circle-play', 'Media', so('Playing', 'Not playing', 'media.playing'), [], { notOnMac: true, words: 'music video' }),
  when('media', 'paused', 'Player is paused', 'Something is open, but paused', 'circle-pause', 'Media', so('Paused', 'Not paused', 'media.paused'), [], { notOnMac: true }),
  when('media', 'player', 'Player is', 'The app that plays, such as Spotify', 'music', 'Player', oneOf('media.app', 'players', true), [], { notOnMac: true }),

  when('apps', 'focused', 'Focused app is', 'The app you are working in', 'focus', 'Focused app', oneOf('focusApp.name', 'apps', true), [], { words: 'front window' }),
  when('apps', 'on-dial', 'Focused app is on a dial', 'One dial or any dial controls it', 'focus', 'Focused app', so('On this dial', 'Not on this dial', 'focusApp.onDial.get({dial})'),
    [{ id: 'dial', label: 'Dial', from: { catalog: 'focusApp.onDial' } }], { property: 'on dial' }),
  when('apps', 'running', 'An app is running', 'One or more apps, also in the background', 'window', 'App', so('Running', 'Not running', 'apps.running.get({app})'), [{ ...app, label: 'Apps', many: true }], { words: 'open started process' }),
  when('apps', 'sensor', 'Sensor', 'Load, temperature or fan, above or below', 'thermometer', 'Sensor', number('sensor.reading.get({sensor}).value', 'unit'), [sensor], { notOnMac: true, words: 'cpu gpu memory' }),
  when('apps', 'time', 'Time', 'Between two times', 'clock', 'Time', { kind: 'time' }, [], { words: 'clock hour night' }),
  when('apps', 'day', 'Day of the week', 'One or more days', 'calendar', 'Day', { kind: 'days' }, [], { words: 'weekend monday' }),

  when('pcpanel', 'this-on', 'This control is on or muted', 'What its action controls', 'toggle-right', 'This control', onOrMuted('panel.target')),
  when('pcpanel', 'this-level', "This control's level", LEVEL, 'gauge', 'This control', number('panel.target.level'), [], { property: 'Level' }),
  when('pcpanel', 'other-on', 'Another control is on or muted', 'Point at it on the device', 'pointer', 'Another control', onOrMuted('panel.control.get({control})'), [control]),
  when('pcpanel', 'other-level', "Another control's level", LEVEL, 'pointer', 'Another control', number('panel.control.get({control}).level'), [control], { property: 'Level' }),
  when('pcpanel', 'moved', 'A control is moved', 'While you turn or slide it', 'rotate-cw', 'A control', so('Moved', 'Not moved', 'panel.control.get({control}).moved'), [control], { words: 'turned' }),
  when('pcpanel', 'held', 'A button is held', 'This button or another one', 'square', 'A button', so('Held', 'Not held', 'panel.control.get({control}).held'), [control], { words: 'pressed' }),
  when('pcpanel', 'profile', 'Profile is', 'The profile in use', 'swap', 'Profile', oneOf('profile', 'profiles')),
  when('pcpanel', 'bank', 'Bank is', 'The bank in use', 'layers', 'Bank', oneOf('bank.name', 'banks')),
  when('pcpanel', 'own', 'Own condition', 'Write it yourself', 'split', 'Own condition', { kind: 'own' }, [], { words: 'and or advanced' }),

  when('network', 'topic', 'MQTT topic', 'Its last message: is, above or below', 'message-square', 'Topic', { kind: 'compare', expr: 'mqtt.topic.get({topic})' }, [topic]),
  connected('network', 'MQTT', 'mqtt.connected'),

  when('obs', 'recording', 'Recording', 'OBS is recording', 'record', 'OBS', so('Recording', 'Not recording', 'obs.recording')),
  when('obs', 'recording-paused', 'Recording is paused', 'Started, but paused', 'circle-pause', 'OBS', so('Paused', 'Not paused', 'obs.recordingPaused')),
  when('obs', 'streaming', 'Streaming', 'OBS is live', 'radio', 'OBS', so('Streaming', 'Not streaming', 'obs.streaming'), [], { words: 'live' }),
  when('obs', 'replay', 'Replay buffer is on', 'OBS keeps the last moments', 'history', 'OBS', so('Replay buffer on', 'Replay buffer off', 'obs.replayBuffer')),
  when('obs', 'camera', 'Virtual camera is on', 'Other apps can use the picture', 'camera', 'OBS', so('Virtual camera on', 'Virtual camera off', 'obs.virtualCam')),
  when('obs', 'source-muted', 'Source is muted', 'One source you choose', 'volume-x', 'Source', muted('obs.source.get({source}).muted'), [source]),
  when('obs', 'scene', 'Scene is', 'The scene in use', 'clapperboard', 'Scene', oneOf('obs.scene', 'scenes', true)),
  connected('obs', 'OBS', 'obs.connected'),

  when('voicemeeter', 'strip-muted', 'Strip is muted', 'One input strip', 'volume-x', 'Strip', muted('vm.strip.get({strip}).muted'), [strip]),
  when('voicemeeter', 'strip-gain', 'Strip gain', LEVEL, 'sliders', 'Strip', number('vm.strip.get({strip}).gain', 'dB', 0), [strip], { property: 'Gain' }),
  when('voicemeeter', 'bus-muted', 'Bus is muted', 'One output bus', 'volume-x', 'Bus', muted('vm.bus.get({bus}).muted'), [bus]),
  when('voicemeeter', 'bus-gain', 'Bus gain', LEVEL, 'sliders', 'Bus', number('vm.bus.get({bus}).gain', 'dB', 0), [bus], { property: 'Gain' }),
  connected('voicemeeter', 'Voicemeeter', 'vm.connected'),

  when('wavelink', 'channel-muted', 'Channel is muted', 'In every mix', 'audio-lines-off', 'Channel', muted('wl.channel.get({channel}).muted'), [wlChannel]),
  when('wavelink', 'channel-level', 'Channel level', LEVEL, 'audio-lines', 'Channel', number('wl.channel.get({channel}).level'), [wlChannel], { property: 'Level' }),
  when('wavelink', 'channel-mix-muted', 'Channel is muted in a mix', 'One channel in one mix', 'audio-lines-off', 'Channel', muted('wl.channel.get({channel}).mix.get({mix}).muted'), [wlChannel, wlChannelMix]),
  when('wavelink', 'channel-mix-level', 'Channel level in a mix', LEVEL, 'audio-lines', 'Channel', number('wl.channel.get({channel}).mix.get({mix}).level'), [wlChannel, wlChannelMix], { property: 'Level' }),
  when('wavelink', 'mix-muted', 'Mix is muted', 'One mix you choose', 'blend-off', 'Mix', muted('wl.mix.get({mix}).muted'), [wlMix]),
  when('wavelink', 'mix-level', 'Mix level', LEVEL, 'blend', 'Mix', number('wl.mix.get({mix}).level'), [wlMix], { property: 'Level' }),
  when('wavelink', 'input-muted', 'Input is muted', 'Such as your Wave microphone', 'mic-off', 'Input', muted('wl.input.get({input}).muted'), [wlInput]),
  when('wavelink', 'input-gain', 'Input gain', LEVEL, 'mic', 'Input', number('wl.input.get({input}).gain'), [wlInput], { property: 'Gain' }),
  when('wavelink', 'output-muted', 'Output is muted', 'One output device', 'headphone-off', 'Output', muted('wl.output.get({output}).muted'), [wlOutput]),
  when('wavelink', 'output-level', 'Output level', LEVEL, 'headphones', 'Output', number('wl.output.get({output}).level'), [wlOutput], { property: 'Level' }),
  connected('wavelink', 'Wave Link', 'wl.connected'),

  when('discord', 'muted', 'You are muted', 'Your microphone in Discord', 'mic-off', 'Discord', so('Muted', 'Not muted', 'discord.selfMuted')),
  when('discord', 'deafened', 'You are deafened', 'You hear nobody', 'headphone-off', 'Discord', so('Deafened', 'Not deafened', 'discord.deafened')),
  when('discord', 'speaking', 'You are talking', 'While Discord hears you', 'mic', 'Discord', so('Talking', 'Not talking', 'discord.selfSpeaking'), [], { words: 'speaking voice' }),
  when('discord', 'someone-speaking', 'Someone is talking', 'Anyone else in your voice channel', 'audio-lines', 'Discord', so('Talking', 'Not talking', 'discord.someoneSpeaking'), [], { words: 'speaking voice anybody' }),
  when('discord', 'input', 'Your input volume', LEVEL, 'mic', 'Discord', number('discord.inputVolume'), [], { property: 'Input volume' }),
  when('discord', 'output', 'Your output volume', LEVEL, 'headphones', 'Discord', number('discord.outputVolume'), [], { property: 'Output volume' }),
  when('discord', 'member', 'Member is in your channel', 'One person you choose', 'user', 'Member', so('In your channel', 'Not in your channel', 'discord.user.containsKey({member})'), [member]),
  when('discord', 'member-muted', 'Member is muted', 'One person you choose', 'user-x', 'Member', muted('discord.user.get({member}).muted'), [member]),
  when('discord', 'member-speaking', 'Member is talking', 'One person you choose', 'audio-lines', 'Member', so('Talking', 'Not talking', 'discord.user.get({member}).speaking'), [member], { words: 'speaking voice' }),
  when('discord', 'member-volume', "Member's volume", LEVEL, 'user', 'Member', number('discord.user.get({member}).volume'), [member], { property: 'Volume' }),
  when('discord', 'selected-muted', 'Selected member is muted', 'The one a control has selected', 'user-x', 'Selected member', muted('discord.selected.muted')),
  when('discord', 'selected-speaking', 'Selected member is talking', 'The one a control has selected', 'audio-lines', 'Selected member', so('Talking', 'Not talking', 'discord.selected.speaking'), [], { words: 'speaking voice' }),
  when('discord', 'selected-volume', "Selected member's volume", LEVEL, 'users', 'Selected member', number('discord.selected.volume'), [], { property: 'Volume' }),
  when('discord', 'selected', 'Selected member is', 'The one a control has selected', 'users', 'Selected member', oneOf('discord.selected.name', 'members', true)),
  connected('discord', 'Discord', 'discord.connected'),

  when('homeassistant', 'on', 'Device is on', 'A lamp, switch or other device', 'lightbulb', 'Device', so('On', 'Off', 'ha.entity.get({entity}).on'), [entity], { words: 'open' }),
  when('homeassistant', 'level', 'Device level', 'Such as brightness, above or below', 'sun', 'Device', number('ha.entity.get({entity}).percent'), [entity], { property: 'Level', words: 'brightness' }),
  when('homeassistant', 'sensor', 'Sensor value', 'Such as temperature, above or below', 'thermometer', 'Sensor', number('ha.entity.get({entity}).state', 'unit', 20), [entity], { property: 'Value' }),
  when('homeassistant', 'state', 'State is', 'Such as home, open or playing', 'house', 'Device', oneOf('ha.entity.get({entity}).state', 'ha-states', true), [entity]),
  when('homeassistant', 'attribute', 'Attribute', 'Anything else a device reports', 'list', 'Device', { kind: 'compare', expr: 'ha.entity.get({entity}).attribute.get({attribute})' }, [entity, attribute]),

  when('sonar', 'muted', 'Channel is muted', 'Such as Game or Chat', 'volume-x', 'Channel', muted('sonar.channel.get({channel}).muted'), [sonarChannel]),
  when('sonar', 'level', 'Channel level', LEVEL, 'volume', 'Channel', number('sonar.channel.get({channel}).level'), [sonarChannel], { property: 'Level' }),
  when('sonar', 'mix-muted', 'Channel is muted in a mix', 'Personal or Stream', 'volume-x', 'Channel', muted('sonar.channel.get({channel}).mix.get({mix}).muted'), [sonarChannel, sonarMix]),
  when('sonar', 'mix-level', 'Channel level in a mix', LEVEL, 'volume', 'Channel', number('sonar.channel.get({channel}).mix.get({mix}).level'), [sonarChannel, sonarMix], { property: 'Level' }),
  when('sonar', 'mode', 'Mode is', 'Streamer or classic', 'swap', 'Sonar', oneOf('sonar.mode', 'sonar-modes')),
  connected('sonar', 'Sonar', 'sonar.connected'),

  when('streamdeck', 'state', 'Action is in state', 'On or off for a key you choose', 'grid', 'Action', oneOf('streamDeck.action.get({action}).state', 'deck-states'), [deckAction]),
  connected('streamdeck', 'Stream Deck', 'streamDeck.connected'),
];

function show(group: ValueGroupId, key: string, name: string, description: string, icon: IconName, subject: string, property: string, expr: string, args: ArgSpec[] = [],
  extra: Partial<Pick<ShowRow, 'level' | 'notOnMac' | 'words'>> = {}): ShowRow {
  return { key: `${group}.${key}`, group, name, description, icon, subject, property, expr, args, ...extra };
}
const L = { level: true };

/** Shown only for a notification's text. */
export const NOTIFICATION_SHOWS = new Set(['apps.n-app', 'apps.n-title', 'apps.n-text', 'apps.n-count']);

export const SHOW_ROWS: ShowRow[] = [
  show('audio', 'app-name', 'App name', 'One app you choose', 'window', 'App', 'Name', 'audio.app.get({app}).name', [app]),
  show('audio', 'app-volume', 'App volume', 'One app you choose', 'volume', 'App', 'Volume', 'audio.app.get({app}).volume', [app], L),
  show('audio', 'focus-volume', 'Focused-app volume', 'The app you are working in', 'focus', 'Focused app', 'Volume', 'focusApp.volume', [], L),
  show('audio', 'output-name', 'Default output name', 'The speakers or headset in use', 'speaker', 'Default output', 'Name', 'audio.defaultOutput.name'),
  show('audio', 'output-volume', 'Default output volume', 'The speakers or headset in use', 'speaker', 'Default output', 'Volume', 'audio.defaultOutput.volume', [], L),
  show('audio', 'mic-name', 'Default microphone name', 'The microphone in use', 'mic', 'Default microphone', 'Name', 'audio.defaultInput.name'),
  show('audio', 'mic-volume', 'Default microphone volume', 'The microphone in use', 'mic', 'Default microphone', 'Volume', 'audio.defaultInput.volume', [], L),
  show('audio', 'device-name', 'Device name', 'Speakers, a headset or a microphone', 'speaker', 'Device', 'Name', 'audio.device.get({device}).name', [device]),
  show('audio', 'device-volume', 'Device volume', 'Speakers, a headset or a microphone', 'speaker', 'Device', 'Volume', 'audio.device.get({device}).volume', [device], L),

  show('media', 'player', 'Player name', 'The app that plays', 'circle-play', 'Player', 'Name', 'media.app', [], { notOnMac: true }),
  show('media', 'title', 'Song title', 'What plays now', 'music', 'Song', 'Title', 'media.title', [], { notOnMac: true, words: 'track' }),
  show('media', 'artist', 'Artist', 'Of what plays now', 'user', 'Song', 'Artist', 'media.artist', [], { notOnMac: true }),

  show('apps', 'n-app', 'Notification app', 'Who it comes from', 'bell', 'Notification', 'App', 'notification.app'),
  show('apps', 'n-title', 'Notification title', 'Often the sender', 'bell', 'Notification', 'Title', 'notification.title'),
  show('apps', 'n-text', 'Notification text', 'The message itself', 'bell', 'Notification', 'Text', 'notification.text'),
  show('apps', 'n-count', 'Number of notifications', 'How many are waiting', 'bell', 'Notification', 'Number', 'notification.count'),
  show('apps', 'focused', 'Focused app name', 'The app you are working in', 'focus', 'Focused app', 'Name', 'focusApp.name'),
  show('apps', 'time', 'Time', 'Hours and minutes', 'clock', 'Time', '', 'time.clock', [], { words: 'clock' }),
  show('apps', 'time-seconds', 'Time with seconds', 'Hours, minutes and seconds', 'clock', 'Time', 'With seconds', 'time.clockWithSeconds', [], { words: 'clock' }),
  show('apps', 'time-digits', 'Time on a display of digits', 'Hours, minutes and seconds at their places', 'clock', 'Time', 'At its places on a display of digits', 'time.digits', [], { words: 'clock seconds timecode segments' }),
  show('apps', 'weekday', 'Day of the week', 'Such as Sunday', 'calendar', 'Day of the week', '', 'time.weekday'),
  show('apps', 'date', 'Date', 'Day and month', 'calendar', 'Date', '', 'time.date'),
  show('apps', 'sensor', 'Sensor', 'Load, temperature or fan', 'thermometer', 'Sensor', '', 'sensor.reading.get({sensor}).text', [sensor], { notOnMac: true, words: 'cpu gpu memory' }),

  show('pcpanel', 'this-name', "This control's name", 'What its action controls', 'sliders', 'This control', 'Name', 'name'),
  show('pcpanel', 'this-level', "This control's level", 'How far it is open', 'gauge', 'This control', 'Level', 'percent', [], L),
  show('pcpanel', 'other-name', "Another control's name", 'Point at it on the device', 'pointer', 'Another control', 'Name', 'panel.control.get({control}).name', [control]),
  show('pcpanel', 'other-level', "Another control's level", 'Point at it on the device', 'pointer', 'Another control', 'Level', 'panel.control.get({control}).level', [control], L),
  show('pcpanel', 'last', 'Last moved control', 'Its name and level', 'rotate-cw', 'Last moved control', '', 'panel.last'),
  show('pcpanel', 'profile', 'Profile', 'The profile in use', 'swap', 'Profile', '', 'profile'),
  show('pcpanel', 'bank', 'Bank', 'The bank in use', 'layers', 'Bank', '', 'bank.name'),
  show('pcpanel', 'banks', 'All banks', 'Every bank of this profile', 'layers', 'All banks', '', 'bank.all'),
  show('pcpanel', 'device', 'Device name', 'The name you gave the device', 'usb', 'Device', 'Name', 'device.name'),

  show('network', 'topic', 'MQTT topic', 'Its last message', 'message-square', 'Topic', '', 'mqtt.topic.get({topic})', [topic]),

  show('obs', 'source-name', 'Source name', 'One source you choose', 'volume', 'Source', 'Name', 'obs.source.get({source}).name', [source]),
  show('obs', 'source-volume', 'Source volume', 'One source you choose', 'volume', 'Source', 'Volume', 'obs.source.get({source}).volume', [source], L),
  show('obs', 'scene', 'Scene name', 'The scene in use', 'clapperboard', 'Scene', '', 'obs.scene'),
  show('obs', 'recording-time', 'Recording time', 'How long it records', 'record', 'Recording time', '', 'obs.recordingTime'),
  show('obs', 'streaming-time', 'Streaming time', 'How long you are live', 'radio', 'Streaming time', '', 'obs.streamingTime'),

  show('voicemeeter', 'strip-label', 'Strip label', 'One input strip', 'sliders', 'Strip', 'Label', 'vm.strip.get({strip}).label', [strip]),
  show('voicemeeter', 'strip-gain', 'Strip gain', 'One input strip', 'sliders', 'Strip', 'Gain', 'vm.strip.get({strip}).gain', [strip]),
  show('voicemeeter', 'bus-label', 'Bus label', 'One output bus', 'sliders', 'Bus', 'Label', 'vm.bus.get({bus}).label', [bus]),
  show('voicemeeter', 'bus-gain', 'Bus gain', 'One output bus', 'sliders', 'Bus', 'Gain', 'vm.bus.get({bus}).gain', [bus]),

  show('wavelink', 'focused', 'Focused app', 'By its name in Wave Link', 'focus', 'Focused app', '', 'wl.focusApp'),
  show('wavelink', 'channel-name', 'Channel name', 'One channel you choose', 'audio-lines', 'Channel', 'Name', 'wl.channel.get({channel}).name', [wlChannel]),
  show('wavelink', 'channel-level', 'Channel level', 'One channel you choose', 'audio-lines', 'Channel', 'Level', 'wl.channel.get({channel}).level', [wlChannel], L),
  show('wavelink', 'channel-mix-level', 'Channel level in a mix', 'One channel in one mix', 'audio-lines', 'Channel', 'Level', 'wl.channel.get({channel}).mix.get({mix}).level', [wlChannel, wlChannelMix], L),
  show('wavelink', 'channel-apps', 'Apps in a channel', 'Which apps play in it', 'window', 'Channel', 'Apps', 'wl.channel.get({channel}).apps', [wlChannel]),
  show('wavelink', 'mix-name', 'Mix name', 'One mix you choose', 'blend', 'Mix', 'Name', 'wl.mix.get({mix}).name', [wlMix]),
  show('wavelink', 'mix-level', 'Mix level', 'One mix you choose', 'blend', 'Mix', 'Level', 'wl.mix.get({mix}).level', [wlMix], L),
  show('wavelink', 'input-name', 'Input name', 'Such as your Wave microphone', 'mic', 'Input', 'Name', 'wl.input.get({input}).name', [wlInput]),
  show('wavelink', 'input-gain', 'Input gain', 'Such as your Wave microphone', 'mic', 'Input', 'Gain', 'wl.input.get({input}).gain', [wlInput], L),
  show('wavelink', 'output-name', 'Output name', 'One output device', 'headphones', 'Output', 'Name', 'wl.output.get({output}).name', [wlOutput]),
  show('wavelink', 'output-level', 'Output level', 'One output device', 'headphones', 'Output', 'Level', 'wl.output.get({output}).level', [wlOutput], L),

  show('discord', 'speakers', 'Who is talking', 'The others in your voice channel', 'audio-lines', 'Discord', 'Who is talking', 'discord.speakers'),
  show('discord', 'input', 'Your input volume', 'Your microphone in Discord', 'mic', 'Discord', 'Input volume', 'discord.inputVolume', [], L),
  show('discord', 'output', 'Your output volume', 'How loud you hear Discord', 'headphones', 'Discord', 'Output volume', 'discord.outputVolume', [], L),
  show('discord', 'member-name', "Member's name", 'One person you choose', 'user', 'Member', 'Name', 'discord.user.get({member}).name', [member]),
  show('discord', 'member-volume', "Member's volume", 'One person you choose', 'user', 'Member', 'Volume', 'discord.user.get({member}).volume', [member], L),
  show('discord', 'selected-name', "Selected member's name", 'The one a control has selected', 'users', 'Selected member', 'Name', 'discord.selected.name'),
  show('discord', 'selected-volume', "Selected member's volume", 'The one a control has selected', 'users', 'Selected member', 'Volume', 'discord.selected.volume', [], L),

  show('homeassistant', 'name', 'Device name', 'A lamp, switch or other device', 'lightbulb', 'Device', 'Name', 'ha.entity.get({entity}).name', [entity]),
  show('homeassistant', 'level', 'Device level', 'Such as brightness', 'sun', 'Device', 'Level', 'ha.entity.get({entity}).percent', [entity], L),
  show('homeassistant', 'state', 'State or reading', 'Such as open, or 21.4 degrees', 'thermometer', 'Device', 'State', 'ha.entity.get({entity}).state', [entity]),
  show('homeassistant', 'attribute', 'Attribute', 'Anything else a device reports', 'list', 'Device', 'Attribute', 'ha.entity.get({entity}).attribute.get({attribute})', [entity, attribute]),

  show('sonar', 'name', 'Channel name', 'Such as Game or Chat', 'volume', 'Channel', 'Name', 'sonar.channel.get({channel}).name', [sonarChannel]),
  show('sonar', 'level', 'Channel level', 'Such as Game or Chat', 'volume', 'Channel', 'Level', 'sonar.channel.get({channel}).level', [sonarChannel], L),
  show('sonar', 'mix-level', 'Channel level in a mix', 'Personal or Stream', 'volume', 'Channel', 'Level', 'sonar.channel.get({channel}).mix.get({mix}).level', [sonarChannel, sonarMix], L),
  show('sonar', 'mode', 'Mode', 'Streamer or classic', 'swap', 'Mode', '', 'sonar.mode'),

  show('streamdeck', 'name', 'Action name', 'A key you choose', 'grid', 'Action', 'Name', 'streamDeck.action.get({action}).name', [deckAction]),
  show('streamdeck', 'state', 'Action state', 'A key you choose', 'grid', 'Action', 'State', 'streamDeck.action.get({action}).stateName', [deckAction]),
];

/** An app on its own, as a condition: whether it has a volume to set now. No list offers it, but a written condition can hold it. */
export const APP_ITSELF: ShowRow = show('audio', 'app', 'App', '', 'window', 'App', '', 'audio.app.get({app})', [app]);

/** The sensor a level shows: its number rather than its text with the unit. */
const LEVEL_SENSOR: ShowRow = { ...SHOW_ROWS.find(r => r.key === 'apps.sensor')!, key: 'apps.sensor-level', expr: 'sensor.reading.get({sensor}).value', level: true };
export const LEVEL_ROWS: ShowRow[] = [...SHOW_ROWS.filter(r => r.level), LEVEL_SENSOR];

// ── writing ─────────────────────────────────────────────────────────────────

export type Args = Record<string, string>;
/** A condition as a card shows it: the row, what it is about, and how it compares. */
export interface WhenChoice {
  row: WhenRow;
  args: Args;
  /** Which of the row's states, and whether it must not be so. */
  state?: number;
  not?: boolean;
  /** With several chosen: one of them is enough, rather than all. */
  any?: boolean;
  op?: Op;
  value?: string;
}
export type Op = '==' | '>' | '<';

const quote = (text: string): string => `'${text.replace(/\\/g, '\\\\').replace(/'/g, "\\'")}'`;
const unquote = (text: string): string => text.replace(/\\(.)/g, '$1');
const isNumber = (text: string | undefined): text is string => !!text && /^-?\d+(\.\d+)?$/.test(text.trim());

/** `expr` with the arguments filled in; one still to be chosen is written empty, so what is saved keeps the row. */
export function fill(expr: string, args: Args, specs: ArgSpec[]): string {
  return expr.replace(/\{(\w+)}/g, (_, id: string) => specs.find(s => s.id === id)?.number ? args[id] || '-1' : quote(args[id] ?? ''));
}

/** What is chosen of a row that takes more than one, else nothing. */
export function severalOf(row: { args: ArgSpec[] }, args: Args): string[] {
  const spec = row.args[0];
  return spec?.many ? (args[spec.id] ?? '').split('\n').filter(Boolean) : [];
}

/** Whether everything the choice is about has been chosen. */
export function complete(row: { args: ArgSpec[] }, args: Args): boolean {
  return row.args.every(a => !!args[a.id]);
}

/** Added to a condition in which something is still to be chosen: it is never so meanwhile. */
const UNFINISHED = ' && false';

/** Whether a choice says enough to be tested. */
export function finished(c: WhenChoice): boolean {
  return complete(c.row, c.args) && (c.row.form.kind === 'state' || c.row.form.kind === 'own' || !!c.value);
}

/** The condition a choice stands for. */
export function conditionOf(c: WhenChoice): string {
  const text = expressionOf(c);
  return text && !finished(c) ? text + UNFINISHED : text;
}

/** A condition as people see it, without what marks it as unfinished. */
export function readable(condition: string): string {
  return condition.endsWith(UNFINISHED) ? condition.slice(0, -UNFINISHED.length) : condition;
}

function expressionOf(c: WhenChoice): string {
  const form = c.row.form;
  const filled = (expr: string) => fill(expr, c.args, c.row.args);
  switch (form.kind) {
    case 'state': {
      const one = (args: Args) => (c.not ? '!' : '') + fill(form.states[c.state ?? 0].expr, args, c.row.args);
      const several = severalOf(c.row, c.args);
      return several.length > 1 ? several.map(v => one({ ...c.args, [c.row.args[0].id]: v })).join(c.any ? ' || ' : ' && ') : one(c.args);
    }
    case 'number': return `${filled(form.expr)} ${c.op === '<' ? '<' : '>'} ${isNumber(c.value) ? c.value.trim() : form.start}`;
    case 'oneOf': return `${filled(form.expr)} == ${form.from === 'deck-states' ? c.value || '-1' : quote(c.value ?? '')}`;
    case 'compare':
      return c.op && c.op !== '==' ? `${filled(form.expr)} ${c.op} ${isNumber(c.value) ? c.value.trim() : 50}` : `${filled(form.expr)} == ${quote(c.value ?? '')}`;
    case 'time': return `time.between.get(${quote(c.value || '22:00-06:00')})`;
    case 'days': return `time.on.get(${quote(c.value ?? '')})`;
    case 'own': return '';
  }
}

/** A row as it starts out when picked. */
export function startOf(row: WhenRow): WhenChoice {
  const c: WhenChoice = { row, args: {} };
  switch (row.form.kind) {
    case 'state': return { ...c, state: 0, not: false };
    case 'number': return { ...c, op: '>', value: String(row.form.start) };
    case 'compare': return { ...c, op: '==', value: '' };
    case 'time': return { ...c, value: '22:00-06:00' };
    case 'days': return { ...c, value: 'sat,sun' };
    case 'oneOf': return { ...c, op: '==', value: '' };
    default: return c;
  }
}

export function valueOf(row: ShowRow, args: Args): string {
  return fill(row.expr, args, row.args);
}

// ── reading ─────────────────────────────────────────────────────────────────

const escape = (text: string): string => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
const cache = new Map<string, { re: RegExp; ids: string[] }>();

/** Matches `expr` with any arguments: `get('music')` as well as the short `.music`. */
function pattern(expr: string, specs: ArgSpec[]): { re: RegExp; ids: string[] } {
  const known = cache.get(expr);
  if (known) return known;
  const ids: string[] = [];
  let source = '';
  let at = 0;
  for (const m of expr.matchAll(/(\.get)?(\()\{(\w+)}\)/g)) {
    source += escape(expr.slice(at, m.index));
    at = m.index! + m[0].length;
    ids.push(m[3]);
    if (specs.find(s => s.id === m[3])?.number) source += `\\.get\\((?<${m[3]}>-?\\d+)\\)`;
    else if (m[1]) source += `(?:\\.get\\('(?<${m[3]}>(?:[^'\\\\]|\\\\.)*)'\\)|\\.(?<${m[3]}_>[A-Za-z_]\\w*))`;
    else source += `\\('(?<${m[3]}>(?:[^'\\\\]|\\\\.)*)'\\)`;
  }
  const made = { re: new RegExp(`^${source}${escape(expr.slice(at))}$`), ids };
  cache.set(expr, made);
  return made;
}

function argsIn(text: string, expr: string, specs: ArgSpec[]): Args | null {
  const { re, ids } = pattern(expr, specs);
  const groups = re.exec(text.trim())?.groups;
  if (!groups) return re.test(text.trim()) ? {} : null;
  const args: Args = {};
  for (const id of ids) {
    const number = specs.find(s => s.id === id)?.number;
    args[id] = groups[id] === undefined ? groups[`${id}_`] ?? '' : number && groups[id].startsWith('-') ? '' : unquote(groups[id]);
  }
  return args;
}

/** "Slack runs and Teams runs": the same state of several, all of them or any. */
function readSeveral(text: string): WhenChoice | null {
  for (const sign of ['||', '&&']) {
    const parts = split(text, sign);
    if (parts.length < 2) continue;
    const choices = parts.map(readCondition);
    const first = choices[0];
    const spec = first?.row.args[0];
    if (!first || !spec?.many || choices.some(c => !c || c.row !== first.row || c.state !== first.state || c.not !== first.not || c.any !== undefined)) return null;
    const args = { [spec.id]: [...new Set(choices.map(c => c!.args[spec.id]))].join('\n') };
    return { ...first, args, any: sign === '||' };
  }
  return null;
}

/** The choice a written condition is; null when it is more than the list can show. */
export function readCondition(condition: string): WhenChoice | null {
  const text = readable(withoutSigns(condition).trim());
  if (!text) return null;
  const several = readSeveral(text);
  if (several) return several;
  const between = /^time\.between\.get\('(\d\d:\d\d-\d\d:\d\d)'\)$/.exec(text);
  if (between) return { row: rowOf('time'), args: {}, value: between[1] };
  const days = /^time\.on\.get\('([a-z,]*)'\)$/.exec(text);
  if (days) return { row: rowOf('days'), args: {}, value: days[1] };
  const compared = /^(.+?)\s*(==|>|<)\s*('(?:[^'\\]|\\.)*'|-?\d+(?:\.\d+)?)$/.exec(text);
  for (const row of WHEN_ROWS) {
    const form = row.form;
    if (form.kind === 'state') {
      const not = text.startsWith('!');
      const bare = not ? text.slice(1).trim() : text;
      for (let i = 0; i < form.states.length; i++) {
        const args = argsIn(bare, form.states[i].expr, row.args);
        if (args) return { row, args, state: i, not };
      }
    } else if (compared && (form.kind === 'number' || form.kind === 'oneOf' || form.kind === 'compare')) {
      const [, left, op, right] = compared;
      const quoted = right.startsWith("'");
      const value = quoted ? unquote(right.slice(1, -1)) : form.kind === 'oneOf' && right === '-1' ? '' : right;
      const fits = form.kind === 'number' ? op !== '==' && !quoted : form.kind === 'oneOf' ? op === '==' && quoted === (form.from !== 'deck-states') : quoted === (op === '==');
      const args = fits ? argsIn(left, form.expr, row.args) : null;
      if (args) return { row, args, op: op as Op, value };
    }
  }
  return null;
}

/** `text` cut at each `sign` that stands outside quotes and brackets. */
export function split(text: string, sign: string): string[] {
  const parts: string[] = [];
  let depth = 0;
  let from = 0;
  let quoted = false;
  for (let i = 0; i < text.length; i++) {
    const ch = text[i];
    if (quoted && ch === '\\') i++;
    else if (ch === "'") quoted = !quoted;
    else if (!quoted && ch === '(') depth++;
    else if (!quoted && ch === ')') depth--;
    else if (!quoted && depth === 0 && text.startsWith(sign, i)) {
      parts.push(text.slice(from, i).trim());
      from = i + sign.length;
      i = from - 1;
    }
  }
  return [...parts, text.slice(from).trim()];
}

function rowOf(kind: 'time' | 'days'): WhenRow { return WHEN_ROWS.find(r => r.form.kind === kind)!; }

/** A condition or level without the {{ }} around it, when it is one tag. */
export function withoutSigns(written: string): string {
  const m = /^\s*\{\{([^{}]*(?:\{(?!\{)[^{}]*)*)}}\s*$/.exec(written);
  return m && !m[1].trim().startsWith('#') ? m[1].trim() : written;
}

/** The row a written value is, with what it is about; null for anything else. */
export function readValue(expression: string, rows: ShowRow[]): { row: ShowRow; args: Args } | null {
  const text = expression.trim();
  if (!text) return null;
  for (const row of rows) {
    const args = argsIn(text, row.expr, row.args);
    if (args) return { row, args };
  }
  return null;
}

/** A line of a text that is one value and nothing else. */
export function readLine(line: string): { row: ShowRow; args: Args } | null {
  const bare = withoutSigns(line);
  return bare === line ? null : readValue(bare, SHOW_ROWS);
}

/** Whether an {{#if}} or loop of `text` runs over more than one line, so it can't be cut into lines. */
export function runsOverLines(text: string): boolean {
  let open = 0;
  const lines = text.split('\n');
  for (const line of lines.slice(0, -1)) {
    for (const m of line.matchAll(/\{\{\s*([#/])\s*(\w+)[^}]*}}/g)) if (m[2] !== 'else') open += m[1] === '#' ? 1 : -1;
    if (open !== 0 || (line.lastIndexOf('{{') > line.lastIndexOf('}}'))) return true;
  }
  return false;
}
