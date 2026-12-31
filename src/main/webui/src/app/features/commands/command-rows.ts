import { IconName } from '../../ui';
import { COMMAND_BY_TYPE, CommandDef, CommandKind, COMMANDS, Integration, VM_BUTTON_TYPES, VM_DIAL_TYPES } from './command-catalog';

/** The groups of the list of actions, integrations after the app's own. */
export type RowGroupId = 'audio' | 'media' | 'apps' | 'pcpanel' | 'network' | Integration;
export interface RowGroup {
  id: RowGroupId;
  label: string;
  /** Its name beside a row, where the full one takes too much room. */
  short?: string;
  icon?: IconName;
  integration?: Integration;
}

export const ROW_GROUPS: RowGroup[] = [
  { id: 'audio', label: 'Audio', icon: 'volume' },
  { id: 'media', label: 'Media', icon: 'play' },
  { id: 'apps', label: 'Apps & PC', icon: 'window' },
  { id: 'pcpanel', label: 'PCPanel', icon: 'sliders' },
  { id: 'network', label: 'Network', icon: 'globe' },
  ...([
    { id: 'obs', label: 'OBS' },
    { id: 'voicemeeter', label: 'Voicemeeter' },
    { id: 'wavelink', label: 'Wave Link' },
    { id: 'discord', label: 'Discord' },
    { id: 'homeassistant', label: 'Home Assistant' },
    { id: 'sonar', label: 'SteelSeries Sonar', short: 'Sonar' },
    { id: 'streamdeck', label: 'Stream Deck' },
  ] as const).map(g => ({ ...g, integration: g.id })),
];

/**
 * One row of the list of actions: a command, or one function of a command with that choice filled in. `def` is what
 * picking it adds.
 */
/** A row of a list, as searching sees it. */
export interface FindableRow {
  key: string;
  group: string;
  name: string;
  description?: string;
  words?: string;
  /** Only found by searching, in place of the row with this key. */
  replaces?: string;
}

export interface CommandRow {
  key: string;
  group: RowGroupId;
  name: string;
  description?: string;
  icon: IconName;
  /** Other words the search finds it by; never shown. */
  words: string;
  /** Url of a picture shown in place of the icon. */
  picture?: string;
  tooltip?: string;
  def: CommandDef;
  /** Listed only when searching, in place of the row with this key. */
  replaces?: string;
  /** Whether a command is this function; absent on a row that stands for the whole command. */
  is?: (cmd: Record<string, any>) => boolean;
}

/** What makes a row one function of its command: its name and icon, and the values it fills in. */
interface Variant {
  name: string;
  icon: IconName;
  set: Record<string, any>;
  /** Recognizes a saved command as this function; by default its values are the ones filled in. */
  is?: (cmd: Record<string, any>) => boolean;
  replaces?: string;
}

function lowerFirst(text: string): string {
  return text.charAt(0).toLowerCase() + text.slice(1);
}

/** A command's name under its group's header: "Discord — join voice" is "Join voice" there. */
function nameInGroup(def: CommandDef): string {
  const at = def.category === 'integration' ? def.label.indexOf(' — ') : -1;
  const name = at < 0 ? def.label : def.label.slice(at + 3);
  return name.charAt(0).toUpperCase() + name.slice(1);
}

function row(group: RowGroupId, type: string, description: string, words = '', variant?: Variant): CommandRow {
  const def = COMMAND_BY_TYPE.get(type);
  if (!def) throw new Error('No command ' + type);
  if (!variant) return { key: type, group, name: nameInGroup(def), description, icon: def.icon, words, def };
  const { name, icon, set, replaces } = variant;
  return {
    key: `${type}:${name}`, group, name, description, icon, words, replaces,
    def: { ...def, buildEmpty: () => ({ ...def.buildEmpty(), ...set }) },
    is: variant.is ?? (cmd => Object.entries(set).every(([key, value]) => cmd[key] === value)),
  };
}

// ── one function of a command per row ────────────────────────────────────────
const media = (button: string, name: string, description: string, icon: IconName, words: string) =>
  row('media', 'keyboard.media', description, words, { name, icon, set: { button } });

const obs = (action: string, name: string, description: string, icon: IconName, words = '') =>
  row('obs', 'obs.action', description, words, { name, icon, set: { action } });

const waveLink = (type: 'wavelink.change-level' | 'wavelink.change-mute', commandType: string, name: string, description: string, icon: IconName) =>
  row('wavelink', type, description, '', { name, icon, set: { commandType } });

const HA_WORDS = 'light lamp scene smart home';

/** A ready-made Home Assistant action: the YAML with an example entity to replace, and on a dial the value it sets with its ends. */
function homeAssistant(name: string, description: string, icon: IconName, action: string, entity: string, value?: { key: string; min: number; max: number }): CommandRow {
  const yaml = `action: ${action}\ntarget:\n  entity_id: ${entity}` + (value ? `\ndata:\n  ${value.key}: {{ value }}` : '');
  const performs = new RegExp(`^\\s*(?:action|service):\\s*["']?${action.replace('.', '\\.')}["']?\\s*$`, 'm');
  const sets = value && new RegExp(`^\\s*${value.key}:`, 'm');
  return row('homeassistant', value ? 'homeassistant.value' : 'homeassistant.action', description, HA_WORDS, {
    name, icon,
    set: { action: yaml, ...(value ? { min: value.min, max: value.max } : {}) },
    is: cmd => performs.test(cmd['action'] ?? '') && (!sets || sets.test(cmd['action'])),
  });
}

const VM_BUTTON = 'com.getpcpanel.commands.command.CommandVoiceMeeterBasicButton';
const VM_DIAL = 'com.getpcpanel.commands.command.CommandVoiceMeeterBasic';
/** The buttons (or values) of a Voicemeeter strip or bus, each found by its own name. */
const voicemeeterParts = (type: string, key: string, what: string, parts: { value: string; label: string }[]) =>
  parts.map(p => row('voicemeeter', type, `${what}, already set to ${p.label}`, '',
    { name: p.label, icon: 'sliders', set: { [key]: p.value }, replaces: type }));

const SET_LEVEL = 'Sets a volume or other level to a fixed value';
const SET_LEVEL_WORDS = 'preset fixed set volume';
const LOUDNESS = 'loudness sound';
const HTTP_WORDS = 'url api webhook rest';
const MESSAGE_WORDS = 'message send topic';

// ── the lists ────────────────────────────────────────────────────────────────
const PRESS_ROWS: CommandRow[] = [
  row('audio', 'volume.process-mute', 'Mutes one or more apps', 'silence sound off program game'),
  row('audio', 'volume.focus-mute', 'Mutes the app you are working in', 'silence active current window'),
  row('audio', 'volume.device-mute', 'Mutes speakers, a headset or a microphone', 'silence mic speakers headset'),
  row('audio', 'volume.default-device', 'Makes the device you choose the default', 'switch output input headset speakers'),
  row('audio', 'volume.default-device-toggle', 'Goes to the next device in a list you make', 'switch toggle next output headset'),
  row('audio', 'volume.default-device-advanced', 'Input and output, for media and for calls', 'advanced communication comms recording'),
  row('audio', 'volume.app-output', 'Plays an app on another device', 'route output move'),
  row('audio', 'volume.choose-app', 'Opens a list to pick the app a dial controls', 'pick assign select switch menu picker window knob slider fader wheel volume program'),
  row('audio', 'volume.focus-to-dial', 'The dial then controls the app you are working in', 'add remove toggle assign pick active current window knob slider fader wheel volume program'),

  media('playPause', 'Play / pause', 'Starts or pauses what is playing', 'play', 'resume music song spotify'),
  media('next', 'Next track', 'Goes to the next track', 'skip-forward', 'skip song music back'),
  media('prev', 'Previous track', 'Goes to the previous track', 'skip-back', 'skip song music back'),
  media('stop', 'Stop', 'Stops playback', 'square', ''),
  media('mute', 'Mute', 'Presses the mute key', 'volume-x', 'silence sound off'),

  row('apps', 'keyboard.keystroke', 'Presses a shortcut or types text', 'hotkey shortcut key macro type'),
  row('apps', 'program.shortcut', 'Opens it, or brings the app to the front', 'launch start url link folder browser'),
  row('apps', 'program.run', 'Runs a command or program', 'script execute cmd terminal shell'),
  row('apps', 'program.end-program', 'Closes the apps you choose, or the one you are working in', 'kill quit stop close'),
  row('apps', 'clipboard.set', 'Puts text on the clipboard', 'copy paste'),
  row('apps', 'display.off', 'Switches off all monitors, or the ones you choose', 'screen monitor sleep'),

  row('pcpanel', 'profile.switch', 'Goes to another profile', 'change'),
  row('pcpanel', 'profile.select-bank', 'Goes to the next, previous or a chosen bank', 'layer page'),
  row('pcpanel', 'dial.set-value', SET_LEVEL, SET_LEVEL_WORDS),
  row('pcpanel', 'device.show-controls', 'Shows your device on the screen, with what each control does', 'overlay help overview legend cheat sheet map buttons knobs display labels'),
  row('pcpanel', 'device.show-virtual', 'Opens a virtual device on the screen, to use with the mouse', 'overlay on-screen window popup panel deck template mixer faders knobs buttons'),
  row('pcpanel', 'webui.open', 'Opens PCPanel', 'settings window'),

  row('network', 'output.http-request', 'Calls a web address', HTTP_WORDS),
  row('network', 'mqtt.publish', 'Sends an MQTT message', MESSAGE_WORDS),
  row('network', 'osc.send', 'Sends an OSC message', MESSAGE_WORDS),

  row('obs', 'obs.set-scene', 'Shows another scene'),
  row('obs', 'obs.mute-source', 'Mutes an audio source'),
  obs('TOGGLE_STREAM', 'Toggle streaming', 'Starts or stops the stream', 'radio', 'live broadcast'),
  obs('START_STREAM', 'Start streaming', 'Goes live', 'radio-tower', 'live broadcast'),
  obs('STOP_STREAM', 'Stop streaming', 'Ends the stream', 'radio-off', 'live broadcast'),
  obs('TOGGLE_RECORD', 'Toggle recording', 'Starts a recording, or ends it', 'record-toggle', 'record rec'),
  obs('START_RECORD', 'Start recording', 'Starts recording', 'record', 'record rec'),
  obs('STOP_RECORD', 'Stop recording', 'Ends the recording', 'record-stop', 'record rec'),
  obs('TOGGLE_RECORD_PAUSE', 'Toggle recording pause', 'Pauses the recording, or goes on with it', 'pause', 'record rec'),
  obs('PAUSE_RECORD', 'Pause recording', 'Pauses without ending the recording', 'circle-pause', 'record rec'),
  obs('RESUME_RECORD', 'Resume recording', 'Goes on in the same recording', 'circle-play', 'record rec'),
  obs('TOGGLE_VIRTUAL_CAM', 'Toggle virtual camera', 'Turns the virtual camera on or off', 'switch-camera', 'webcam'),
  obs('START_VIRTUAL_CAM', 'Start virtual camera', 'Turns the virtual camera on', 'video', 'webcam'),
  obs('STOP_VIRTUAL_CAM', 'Stop virtual camera', 'Turns the virtual camera off', 'video-off', 'webcam'),
  obs('TOGGLE_REPLAY_BUFFER', 'Toggle replay buffer', 'Turns the replay buffer on or off', 'history'),
  obs('START_REPLAY_BUFFER', 'Start replay buffer', 'Turns the replay buffer on', 'play'),
  obs('STOP_REPLAY_BUFFER', 'Stop replay buffer', 'Turns the replay buffer off', 'square'),
  obs('SAVE_REPLAY_BUFFER', 'Save replay buffer', 'Saves the last moments as a clip', 'download'),

  row('voicemeeter', VM_BUTTON, 'Mute, Solo, Mono, A1 to A5 and 10 more'),
  ...voicemeeterParts(VM_BUTTON, 'bt', 'Strip or bus button', VM_BUTTON_TYPES),
  row('voicemeeter', 'voicemeeter.advanced-button', 'Turns a button you choose on or off, or sets a text'),

  waveLink('wavelink.change-mute', 'Channel', 'Mute channel', 'Mutes a channel in every mix', 'audio-lines-off'),
  waveLink('wavelink.change-mute', 'Mix', 'Mute channel in one mix', 'The other mixes still hear it', 'waveform-off'),
  waveLink('wavelink.change-mute', 'MixMaster', 'Mute mix', 'Mutes a whole mix', 'blend-off'),
  waveLink('wavelink.change-mute', 'Input', 'Mute input', 'Mutes a microphone or other input', 'mic-off'),
  waveLink('wavelink.change-mute', 'Output', 'Mute output', 'Mutes speakers or a headset', 'speaker-off'),
  row('wavelink', 'wavelink.main-output', 'Makes another device the main output'),
  row('wavelink', 'wavelink.add-focus-to-channel', 'Moves the app you are working in to that channel'),

  row('discord', 'discord.mute', 'Mutes yourself or a member'),
  row('discord', 'discord.self-deafen', 'Stops you hearing others, and mutes you', 'headphones'),
  row('discord', 'discord.join-voice', 'Joins a voice channel', 'call hang up'),
  row('discord', 'discord.leave-voice', 'Leaves the voice channel', 'call hang up'),
  row('discord', 'discord.toggle-video', 'Turns your camera on or off', 'webcam video'),
  row('discord', 'discord.screen-share', 'Shares your screen or one app', 'stream go live'),
  row('discord', 'discord.select-user', 'Goes to the next, previous or first member'),
  row('discord', 'discord.selected-user-mute', 'Mutes the member you selected'),

  homeAssistant('Toggle a device', 'Turns a light, switch or other device on or off', 'power', 'homeassistant.toggle', 'light.living_room'),
  homeAssistant('Activate scene', 'Turns on a scene', 'palette', 'scene.turn_on', 'scene.movie_night'),
  homeAssistant('Run script', 'Starts a script', 'scroll-text', 'script.turn_on', 'script.good_night'),
  row('homeassistant', 'homeassistant.action', 'Any action, pasted from Home Assistant', HA_WORDS),

  row('sonar', 'sonar.mute', 'Mutes a Sonar channel'),
  row('streamdeck', 'streamdeck.action', 'Presses a key on the MCP Deck'),
];

const DIAL_ROWS: CommandRow[] = [
  row('audio', 'volume.process', 'Volume of one or more apps', LOUDNESS),
  row('audio', 'volume.focus', 'Volume of the app you are working in', LOUDNESS),
  row('audio', 'volume.device', 'Volume of speakers, a headset or a microphone', LOUDNESS),

  row('pcpanel', 'analogbands.ranges', 'Divides the range into positions, each with its own actions', 'positions ranges zones'),
  row('pcpanel', 'analogbands.steps', 'Runs actions for every step up or down', 'tick scroll'),
  row('pcpanel', 'analogbands.change', 'Runs actions whenever it moves'),
  row('pcpanel', 'dial.set-value', SET_LEVEL, SET_LEVEL_WORDS),
  row('apps', 'display.brightness', 'Brightness of all your monitors, or the ones you choose', 'screen display backlight dim'),
  row('pcpanel', 'device.brightness', 'Brightness of the lights on your PCPanel', 'dim led lights'),

  row('network', 'output.http-request', 'Sends the value to a web address', HTTP_WORDS),
  row('network', 'mqtt.publish', 'Sends the value as an MQTT message', MESSAGE_WORDS),
  row('network', 'osc.send', 'Sends the value as an OSC message', MESSAGE_WORDS),

  row('obs', 'obs.set-source-volume', 'Volume of an audio source'),

  row('voicemeeter', VM_DIAL, 'Gain and 15 other values of a strip or bus'),
  ...voicemeeterParts(VM_DIAL, 'dt', 'Strip or bus', VM_DIAL_TYPES),
  row('voicemeeter', 'voicemeeter.advanced', 'Moves a Voicemeeter value you choose'),

  waveLink('wavelink.change-level', 'Channel', 'Channel volume', 'Volume of a channel in every mix', 'audio-lines'),
  waveLink('wavelink.change-level', 'Mix', 'Channel volume in one mix', 'The other mixes stay as they are', 'audio-waveform'),
  waveLink('wavelink.change-level', 'MixMaster', 'Mix volume', 'Volume of a whole mix', 'blend'),
  waveLink('wavelink.change-level', 'Input', 'Input volume', 'Volume of a microphone or other input', 'mic'),
  waveLink('wavelink.change-level', 'Output', 'Output volume', 'Volume of speakers or a headset', 'speaker'),

  row('discord', 'discord.volume', 'Volume of a member, or your own input and output'),
  row('discord', 'discord.selected-user-volume', 'Volume of the member you selected'),

  homeAssistant('Light brightness', 'Dims a light', 'lightbulb', 'light.turn_on', 'light.living_room', { key: 'brightness_pct', min: 0, max: 100 }),
  homeAssistant('Media player volume', 'Volume of a speaker or TV', 'music', 'media_player.volume_set', 'media_player.living_room', { key: 'volume_level', min: 0, max: 1 }),
  homeAssistant('Blinds position', 'Opens or closes blinds', 'blinds', 'cover.set_cover_position', 'cover.living_room', { key: 'position', min: 0, max: 100 }),
  homeAssistant('Temperature', 'Sets a thermostat', 'thermometer', 'climate.set_temperature', 'climate.living_room', { key: 'temperature', min: 15, max: 25 }),
  row('homeassistant', 'homeassistant.value', 'Any action, pasted from Home Assistant', HA_WORDS),

  row('sonar', 'sonar.volume', 'Volume of a Sonar channel'),
];

export const COMMAND_ROWS: Record<CommandKind, CommandRow[]> = { button: PRESS_ROWS, dial: DIAL_ROWS };

// Every assignable command is in the list of each kind of slot it fits.
for (const kind of ['button', 'dial'] as const) {
  const listed = new Set(COMMAND_ROWS[kind].map(r => r.def.type));
  const missing = COMMANDS.filter(c => c.kinds.includes(kind) && !listed.has(c.type));
  if (missing.length) throw new Error(`Not in the list of ${kind} actions: ${missing.map(c => c.type).join(', ')}`);
}

const FUNCTION_ROWS = new Map<string, CommandRow[]>();
for (const r of [...PRESS_ROWS, ...DIAL_ROWS]) {
  if (r.is && !r.replaces) FUNCTION_ROWS.set(r.def.type, [...(FUNCTION_ROWS.get(r.def.type) ?? []), r]);
}

function functionRow(cmd: Record<string, any> | null | undefined): CommandRow | undefined {
  return cmd ? FUNCTION_ROWS.get(cmd['_type'])?.find(r => r.is!(cmd)) : undefined;
}

/** The icon a command has in the list of actions: its function's own where that has one. */
export function commandIcon(cmd: Record<string, any> | null | undefined): IconName | undefined {
  return functionRow(cmd)?.icon ?? COMMAND_BY_TYPE.get(cmd?.['_type'])?.icon;
}

/** What a command is called where it names no target: "App volume", "Wave Link — mute input". */
export function commandLabel(cmd: Record<string, any> | null | undefined): string | undefined {
  const fn = functionRow(cmd);
  if (!fn) return COMMAND_BY_TYPE.get(cmd?.['_type'])?.label;
  const group = ROW_GROUPS.find(g => g.id === fn.group);
  return group?.integration ? `${group.label} — ${lowerFirst(fn.name)}` : fn.name;
}

// ── search ───────────────────────────────────────────────────────────────────
const wordsOf = (text: string) => text.toLowerCase().split(/[^\p{L}\p{N}]+/u).filter(Boolean);

/** Words for the same thing: a row with one of them is found by the others too. */
const SAME = [
  'app application program software', 'apps applications programs', 'mute silence', 'volume loudness', 'microphone mic', 'headset headphones earphones',
  'monitor screen display', 'light lamp', 'shortcut hotkey keystroke keyboard', 'website webpage url link', 'folder directory', 'song track music', 'picture image',
].map(words => words.split(' '));
const alike = (words: string[]) => [...words, ...SAME.filter(group => group.some(w => words.includes(w))).flat()];

/** Letters that may be wrong in a typed word of this length. */
const slips = (length: number) => length < 5 ? 0 : length < 9 ? 1 : 2;

/** Whether `word` starts as `typed` does but for a few wrong, missing, extra or swapped letters, or `typed` is a longer form of it ("opened" for "open"). */
function nearly(typed: string, word: string): boolean {
  if (word.length >= 4 && typed.startsWith(word)) return true;
  const most = slips(typed.length);
  if (!most || word.length < typed.length - most) return false;
  let before: number[] = [];
  let row = Array.from({ length: word.length + 1 }, (_, i) => i);
  for (let t = 1; t <= typed.length; t++) {
    const next = [t];
    for (let w = 1; w <= word.length; w++) {
      const same = typed[t - 1] === word[w - 1];
      next[w] = Math.min(row[w] + 1, next[w - 1] + 1, row[w - 1] + (same ? 0 : 1));
      if (!same && t > 1 && w > 1 && typed[t - 1] === word[w - 2] && typed[t - 2] === word[w - 1]) next[w] = Math.min(next[w], before[w - 2] + 1);
    }
    before = row;
    row = next;
  }
  return Math.min(...row) <= most; // the rest of the word is still to be typed
}

/** How well a row matches: the name holds what was typed as it is, holds its words, or the words are elsewhere in it. */
enum Match { phrase, name, text }

function matchOf(row: FindableRow, typed: string[], loosely: boolean): Match | null {
  const nameWords = wordsOf(row.name);
  const name = nameWords.join(' ');
  // A row that stands in for another one is there for its own name.
  if (row.replaces && !typed.some(t => t.length > 1 && nameWords.some(w => w.startsWith(t)))) return null;
  if (name.includes(typed.join(' '))) return Match.phrase;
  if (typed.every(t => name.includes(t))) return Match.name;
  const words = wordsOf(`${row.description ?? ''} ${ROW_GROUPS.find(g => g.id === row.group)?.label ?? ''} ${row.words ?? ''}`);
  const all = alike([...nameWords, ...words]);
  return typed.every(t => name.includes(t) || all.some(w => w.startsWith(t) || loosely && nearly(t, w))) ? Match.text : null;
}

/**
 * The rows that match every word typed: anywhere in the name, or at the start of a word of the explanation, the group or
 * the extra words, or of a word that means the same. When none do, words that are nearly the ones typed count too. The group with the best match comes first, and within a group its best matches do.
 */
export function searchRows<T extends FindableRow>(rows: T[], query: string): T[] {
  const typed = wordsOf(query);
  if (!typed.length) return [];
  const matching = (loosely: boolean) => rows.flatMap((row, at) => {
    const match = matchOf(row, typed, loosely);
    return match === null ? [] : [{ row, at, match, group: ROW_GROUPS.findIndex(g => g.id === row.group) }];
  });
  const exact = matching(false);
  const found = exact.length ? exact : matching(true);
  const replaced = new Set(found.map(f => f.row.replaces).filter(Boolean));
  const shown = found.filter(f => !replaced.has(f.row.key));
  const best = new Map<number, Match>();
  for (const f of shown) best.set(f.group, Math.min(best.get(f.group) ?? f.match, f.match));
  return shown.sort((a, b) => best.get(a.group)! - best.get(b.group)! || a.group - b.group || a.match - b.match || a.at - b.at).map(f => f.row);
}
