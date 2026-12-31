import { IconName } from '../../ui';
import { GENERATED_COMMANDS } from './command-registry.generated';

/**
 * Data-driven catalog of every assignable command. One generic editor renders a
 * command's `fields`; `buildEmpty` produces a valid empty instance (shapes copied
 * verbatim from the backend command contract). `kinds` says which control slots a
 * command is valid for: 'dial' = a knob/slider rotate slot (0–100%); 'button' =
 * a knob press / double-press slot.
 */
export type CommandCategory = 'audio' | 'system' | 'integration';
export type CommandKind = 'dial' | 'button';
export type Integration = 'obs' | 'voicemeeter' | 'wavelink' | 'discord' | 'homeassistant' | 'sonar' | 'streamdeck';
export type LiveSource =
  | 'obs-scenes' | 'obs-sources' | 'vm-advanced' | 'vm-advanced-buttons' | 'vm-indices'
  | 'wl-channels' | 'wl-inputs' | 'wl-mixes' | 'wl-outputs' | 'profiles' | 'banks'
  | 'discord-users' | 'discord-channels' | 'discord-mute-targets' | 'discord-volume-targets'
  | 'ha-servers' | 'virtual-devices';

// `showWhen` hides a field unless another field's current value matches — e.g. a process picker shown
// only for the "specific app" mode. Intersected onto every variant so it stays optional everywhere.
// `positionOf` hides a field while the dial chosen under that key sends steps, so has no position the field could apply to;
// `stepsOf` shows a field only then.
// `slot` shows a field only on a control slot of that kind, for a command offered on both (a press-only option).
export type FieldDef = (
  // template: the field is a {{ }} template, edited with variable completion and a live preview
  // now: on a control that sends steps, a NOW line under it with the value received where the action reads (`reading`),
  // or else the value it sent last to the field `sent` names
  | { kind: 'text'; key: string; label: string; placeholder?: string; mono?: boolean; template?: boolean; now?: { sent: string; reading: StepReading } }
  | { kind: 'textarea'; key: string; label: string; placeholder?: string; rows?: number; template?: boolean }
  | { kind: 'number'; key: string; label: string; min?: number; max?: number }
  | { kind: 'percent'; key: string; label: string }    // 0–100: number box beside a slider
  // enabledWhenReadable: the toggle is disabled unless an action in the nested Commands under this key has a readable level
  // help: a (?) beside the label that explains it
  | { kind: 'toggle'; key: string; label: string; enabledWhenReadable?: string; help?: string }
  | { kind: 'select'; key: string; label: string; options: { value: string; label: string }[] }
  // allowCustom: the options are suggestions; typed text that matches none is accepted as the value
  | { kind: 'select-live'; key: string; label: string; source: LiveSource; searchable?: boolean; allowCustom?: boolean }
  // everythingElse: offers the app groups "All apps", "All apps without their own control" and "All apps except the focused one"
  | { kind: 'apps'; key: string; label: string; single?: boolean; everythingElse?: boolean }  // single: pick exactly one app (still stored as a 1-element array)
  // defaultInput: also offers DEFAULT_INPUT, whichever microphone is the default one at that moment
  // defaultOutput: also offers DEFAULT_OUTPUT, for an app action whose blank device is every output
  // defaultLabel: adds a selectable empty option (e.g. "Default device") for commands where blank = the default
  // nameKey: a picked device's name goes under this key too, for the backend to fall back on while its id is not
  // connected; the field also accepts free text, which the backend matches on part of a device name
  | { kind: 'device'; key: string; label: string; filter?: 'output' | 'input' | 'all'; defaultLabel?: string; defaultInput?: boolean; defaultOutput?: boolean; nameKey?: string }
  | { kind: 'mute'; key: string; label: string }
  // what a volume does to the mute, stored as two switches: `unmuteKey` and muteAtZero, which always unmutes above 0 too
  | { kind: 'volume-mute'; unmuteKey: string }
  // a dial or slider of the control's own device, stored as its index; -1 (defaultLabel) is the dial the button belongs to
  // dial: it has to be a dial or slider, so a button without one gets no -1 and asks for a choice
  | { kind: 'control'; key: string; label: string; defaultLabel: string; dial?: boolean }
  | { kind: 'keystroke' }                       // CommandKeystroke: KEY/TEXT toggle + combo/text
  | { kind: 'open-or-focus' }                   // CommandShortcut: App / Website / File or folder; for an app, what a press does while it runs
  | { kind: 'end-program' }                    // CommandEndProgram: the apps to end, or the focused one
  | { kind: 'wavelink-target' }                 // id1 (+id2 for Mix), with the source driven by commandType
  | { kind: 'ha-help'; withValue?: boolean }    // links to HA's action builder + server config (+ {{ value }} hint)
  | { kind: 'devices-list'; key: string; label: string }  // cycle list of device ids
  | { kind: 'displays'; key: string; use: 'power' | 'brightness' } // "All displays" (empty list) or ids of the monitors that can be switched, or whose brightness can be set
  | { kind: 'ha-light'; key: string }           // the entity a button's light follows; only where the control has such a light
  | { kind: 'streamdeck-action' }               // CommandStreamDeckAction: an action on Stream Deck's MCP Deck, by id plus its name
  | { kind: 'analog-bands' }                    // CommandAnalogBands: ordered ranges, each with a color + nested action
  | { kind: 'step-actions' }                    // CommandStepActions: step size + nested up/down actions
  | { kind: 'nested-commands'; key: string; label: string; commandKind: CommandKind }  // a Commands list of actions of one kind
  | { kind: 'group'; label: string; help?: string; cols?: number }  // a heading over the fields below it (in `cols` columns), with an optional (?)
) & { showWhen?: { key: string; equals: string }; slot?: CommandKind; steps?: boolean; positionOf?: string; stepsOf?: string };

/** Where an action on a control that sends steps reads its current value, as the backend names it (mqtt:, osc:, ha:, http:). */
export type StepReading = 'mqtt' | 'osc' | 'ha' | 'http';

const READ_HELP = 'A step only goes up or down, so the app has to know the current value. Fill in where it can read that. If you leave this empty, it goes on from the last value it sent.';

/** The fields of an action with a value of its own on a control that sends steps: its lowest and highest value and its change per step. */
function rangeAndStep(): FieldDef[] {
  return [
    { kind: 'group', label: 'RANGE AND STEP', cols: 3, steps: true },
    { kind: 'number', key: 'min', label: 'Lowest value', steps: true },
    { kind: 'number', key: 'max', label: 'Highest value', steps: true },
    { kind: 'number', key: 'stepValue', label: 'Change per step', steps: true },
    { kind: 'toggle', key: 'wrap', label: 'Wrap around', help: 'After the highest value comes the lowest, and before the lowest comes the highest.', steps: true },
  ];
}

/** The fields that map a position to a value, which a control that sends steps has no use for. */
function positionMapping(formulaPlaceholder: string): FieldDef[] {
  return [
    { kind: 'number', key: 'min', label: 'Value at 0% (no formula)', steps: false },
    { kind: 'number', key: 'max', label: 'Value at 100% (no formula)', steps: false },
    { kind: 'text', key: 'formula', label: 'Translate formula (optional)', placeholder: formulaPlaceholder, mono: true, steps: false },
  ];
}

export interface CommandDef {
  type: string;
  label: string;
  category: CommandCategory;
  kinds: CommandKind[];
  integration?: Integration;
  icon: IconName;
  levelReadable?: boolean;
  buildEmpty: () => Record<string, any>;
  fields: FieldDef[];
}

const P = 'com.getpcpanel.commands.command.';
const WL = 'com.getpcpanel.wavelink.command.';
const DC = 'com.getpcpanel.discord.command.';
const HA = 'com.getpcpanel.homeassistant.command.';

const MUTE_OPTS = [
  { value: 'toggle', label: 'Toggle' }, { value: 'mute', label: 'Mute' }, { value: 'unmute', label: 'Unmute' },
];
// Chat is incoming chat audio (chatRender), Mic is your own capture (chatCapture).
const SONAR_CHANNEL_OPTS = [
  { value: 'Game', label: 'Game' }, { value: 'Chat', label: 'Chat' }, { value: 'Mic', label: 'Mic' },
  { value: 'Media', label: 'Media' }, { value: 'Aux', label: 'Aux' }, { value: 'Master', label: 'Master' },
];
const SONAR_MIX_OPTS = [
  { value: 'monitoring', label: 'Personal Mix' }, { value: 'streaming', label: 'Stream Mix' }, { value: 'both', label: 'Both mixes' },
];
const dialParams = () => ({ invert: false, moveStart: 0, moveEnd: 0 });

// Voicemeeter.ControlType / DialType / ButtonType. A strip or bus ignores a parameter it does not have.
const VM_CONTROL_TYPES = [{ value: 'STRIP', label: 'Input (strip)' }, { value: 'BUS', label: 'Output (bus)' }];
export const VM_DIAL_TYPES = [
  ['GAIN', 'Gain'], ['AUDIBILITY', 'Audibility'], ['COMP', 'Comp'], ['GATE', 'Gate'], ['LIMIT', 'Limit'],
  ['EQGAIN1', 'EQ gain 1'], ['EQGAIN2', 'EQ gain 2'], ['EQGAIN3', 'EQ gain 3'], ['REVERB', 'Reverb'], ['DELAY', 'Delay'],
  ['FX1', 'FX 1'], ['FX2', 'FX 2'], ['RETURNREVERB', 'Return reverb'], ['RETURNDELAY', 'Return delay'],
  ['RETURNFX1', 'Return FX 1'], ['RETURNFX2', 'Return FX 2'],
].map(([value, label]) => ({ value, label }));
export const VM_BUTTON_TYPES = [
  ['MUTE', 'Mute'], ['SOLO', 'Solo'], ['MONO', 'Mono'], ['MC', 'M.C'], ['EQ', 'EQ'], ['SEL', 'Sel'],
  ['A1', 'A1'], ['A2', 'A2'], ['A3', 'A3'], ['A4', 'A4'], ['A5', 'A5'], ['B1', 'B1'], ['B2', 'B2'], ['B3', 'B3'],
  ['MIXA', 'Mix A'], ['MIXB', 'Mix B'], ['REPEAT', 'Repeat'], ['COMPOSITE', 'Composite'],
].map(([value, label]) => ({ value, label }));

/** The file name of a path ending in `.exe` (any case), else null — the rule `CommandShortcut.defaultFocusApp` applies. */
export function defaultFocusApp(shortcut: string | null | undefined): string | null {
  const name = (shortcut ?? '').trim().split(/[\\/]/).pop() ?? '';
  return name.toLowerCase().endsWith('.exe') ? name : null;
}

interface FieldDef_ { type: string; buildEmpty: () => Record<string, any>; fields: FieldDef[]; }
const FIELD_DEFS: FieldDef_[] = [
  // ── AUDIO ────────────────────────────────────────────────────────────────
  {
    type: P + 'CommandVolumeProcess',
    buildEmpty: () => ({ _type: P + 'CommandVolumeProcess', device: '', processName: [], unMuteOnVolumeChange: false, muteAtZero: false, dialParams: dialParams(), invert: false }),
    fields: [
      { kind: 'apps', key: 'processName', label: 'Applications', everythingElse: true },
      { kind: 'device', key: 'device', label: 'Audio device', filter: 'output', defaultLabel: 'All devices', defaultOutput: true },
      { kind: 'volume-mute', unmuteKey: 'unMuteOnVolumeChange' },
    ],
  },
  {
    type: P + 'CommandVolumeProcessMute',
    buildEmpty: () => ({ _type: P + 'CommandVolumeProcessMute', muteType: 'toggle', processName: [], device: '', overlayText: '' }),
    fields: [
      { kind: 'apps', key: 'processName', label: 'Applications', everythingElse: true },
      { kind: 'device', key: 'device', label: 'Audio device', filter: 'output', defaultLabel: 'All devices', defaultOutput: true },
      { kind: 'mute', key: 'muteType', label: 'Action' },
    ],
  },
  {
    type: P + 'CommandVolumeFocus',
    buildEmpty: () => ({ _type: P + 'CommandVolumeFocus', unMuteOnVolumeChange: false, muteAtZero: false, dialParams: dialParams(), invert: false }),
    fields: [{ kind: 'volume-mute', unmuteKey: 'unMuteOnVolumeChange' }],
  },
  {
    type: P + 'CommandVolumeFocusMute',
    buildEmpty: () => ({ _type: P + 'CommandVolumeFocusMute', muteType: 'toggle', overlayText: '' }),
    fields: [{ kind: 'mute', key: 'muteType', label: 'Action' }],
  },
  {
    type: P + 'CommandVolumeDevice',
    buildEmpty: () => ({ _type: P + 'CommandVolumeDevice', deviceId: '', unMuteOnVolumeChange: false, muteAtZero: false, dialParams: dialParams(), invert: false }),
    fields: [
      { kind: 'device', key: 'deviceId', label: 'Audio device', filter: 'all', defaultLabel: 'Default output', defaultInput: true },
      { kind: 'volume-mute', unmuteKey: 'unMuteOnVolumeChange' },
    ],
  },
  {
    type: P + 'CommandVolumeDeviceMute',
    buildEmpty: () => ({ _type: P + 'CommandVolumeDeviceMute', deviceId: '', muteType: 'toggle', overlayText: '' }),
    fields: [
      { kind: 'device', key: 'deviceId', label: 'Audio device', filter: 'all', defaultLabel: 'Default output', defaultInput: true },
      { kind: 'mute', key: 'muteType', label: 'Action' },
    ],
  },
  {
    type: P + 'CommandVolumeDefaultDevice',
    buildEmpty: () => ({ _type: P + 'CommandVolumeDefaultDevice', deviceId: '', overlayText: '' }),
    fields: [{ kind: 'device', key: 'deviceId', label: 'Default device', filter: 'all' }],
  },
  {
    type: P + 'CommandVolumeDefaultDeviceToggle',
    buildEmpty: () => ({ _type: P + 'CommandVolumeDefaultDeviceToggle', currentIdx: 0, devices: [], overlayText: '' }),
    fields: [{ kind: 'devices-list', key: 'devices', label: 'Devices to cycle' }],
  },
  {
    type: P + 'CommandVolumeDefaultDeviceAdvanced',
    buildEmpty: () => ({ _type: P + 'CommandVolumeDefaultDeviceAdvanced', communicationPb: '', communicationRec: '', mediaPb: '', mediaRec: '', name: '', overlayText: '' }),
    fields: [
      { kind: 'device', key: 'mediaPb', label: 'Media — playback', filter: 'output', nameKey: 'mediaPbName' },
      { kind: 'device', key: 'mediaRec', label: 'Media — recording', filter: 'input', nameKey: 'mediaRecName' },
      { kind: 'device', key: 'communicationPb', label: 'Comms — playback', filter: 'output', nameKey: 'communicationPbName' },
      { kind: 'device', key: 'communicationRec', label: 'Comms — recording', filter: 'input', nameKey: 'communicationRecName' },
    ],
  },
  {
    type: 'volume.choose-app',
    buildEmpty: () => ({ _type: 'volume.choose-app', control: -1, mode: 'replace', step: 10, stepsPerRow: 1, pickup: false, integrations: true }),
    fields: [
      { kind: 'control', key: 'control', label: 'Dial', defaultLabel: 'This dial', dial: true },
      { kind: 'select', key: 'mode', label: 'Choosing an app', options: [
        { value: 'replace', label: "Replaces the dial's app" },
        { value: 'add', label: "Adds it to the dial's apps, or removes it" },
      ] },
      { kind: 'number', key: 'step', label: 'Turn per row (%)', min: 1, max: 50, positionOf: 'control' },
      { kind: 'number', key: 'stepsPerRow', label: 'Steps per row', min: 1, max: 500, stepsOf: 'control' },
      { kind: 'toggle', key: 'integrations', label: 'Also list Wave Link, Sonar, Voicemeeter and OBS levels' },
      { kind: 'toggle', key: 'pickup', label: "Wait for the dial to reach the new app's level", positionOf: 'control' },
    ],
  },
  {
    type: 'volume.focus-to-dial',
    buildEmpty: () => ({ _type: 'volume.focus-to-dial', control: -1, mode: 'replace' }),
    fields: [
      { kind: 'control', key: 'control', label: 'Dial', defaultLabel: 'This dial', dial: true },
      { kind: 'select', key: 'mode', label: 'The focused app', options: [
        { value: 'replace', label: "Replaces the dial's app" },
        { value: 'toggle', label: "Is added to the dial's apps, or removed" },
        { value: 'add', label: "Is added to the dial's apps" },
        { value: 'remove', label: "Is removed from the dial's apps" },
      ] },
    ],
  },
  {
    type: 'volume.app-output',
    buildEmpty: () => ({ _type: 'volume.app-output', processName: [], device: '', overlayText: '' }),
    fields: [
      { kind: 'apps', key: 'processName', label: 'Applications', everythingElse: true },
      { kind: 'device', key: 'device', label: 'Audio device', filter: 'output', defaultLabel: 'Default output' },
    ],
  },

  // ── DEVICE & SYSTEM ────────────────────────────────────────────────────────
  {
    type: P + 'CommandBrightness',
    buildEmpty: () => ({ _type: P + 'CommandBrightness', dialParams: dialParams(), invert: false }),
    fields: [],
  },
  {
    type: 'dial.set-value',
    buildEmpty: () => ({ _type: 'dial.set-value', value: 0, commands: { commands: [], type: 'allAtOnce' }, toggleBack: false }),
    fields: [
      { kind: 'percent', key: 'value', label: 'Value' },
      { kind: 'nested-commands', key: 'commands', label: 'Dial actions to run at this value', commandKind: 'dial' },
      { kind: 'toggle', key: 'toggleBack', label: 'Toggle back on the next press', enabledWhenReadable: 'commands', slot: 'button' },
    ],
  },
  {
    type: P + 'CommandProfile',
    buildEmpty: () => ({ _type: P + 'CommandProfile', profile: '' }),
    fields: [{ kind: 'select-live', key: 'profile', label: 'Profile', source: 'profiles' }],
  },
  {
    type: 'profile.select-bank',
    buildEmpty: () => ({ _type: 'profile.select-bank', bank: 'next' }),
    fields: [{ kind: 'select-live', key: 'bank', label: 'Bank', source: 'banks' }],
  },
  {
    type: P + 'CommandAnalogBands',
    buildEmpty: () => ({ _type: P + 'CommandAnalogBands', bands: [] }),
    fields: [{ kind: 'analog-bands' }],
  },
  {
    type: 'analogbands.steps',
    buildEmpty: () => ({ _type: 'analogbands.steps', stepsPerTurn: 20, up: { commands: [], type: 'allAtOnce' }, down: { commands: [], type: 'allAtOnce' } }),
    fields: [{ kind: 'step-actions' }],
  },
  {
    type: 'analogbands.change',
    buildEmpty: () => ({ _type: 'analogbands.change', commands: { commands: [], type: 'allAtOnce' }, throttleMs: 150 }),
    fields: [
      { kind: 'nested-commands', key: 'commands', label: 'Actions to run when it moves', commandKind: 'button' },
      { kind: 'number', key: 'throttleMs', label: 'Run at most every (ms, 0 = every move)', min: 0, max: 10000 },
    ],
  },
  {
    type: P + 'CommandRun',
    buildEmpty: () => ({ _type: P + 'CommandRun', command: '', overlayText: '' }),
    fields: [{ kind: 'text', key: 'command', label: 'Command / program', placeholder: 'e.g. notepad.exe', mono: true, template: true }],
  },
  {
    type: P + 'CommandShortcut',
    buildEmpty: () => ({ _type: P + 'CommandShortcut', shortcut: '', focusApp: '', focusIfRunning: true, minimizeIfFocused: false, leaveIfRunning: false, program: '', overlayText: '' }),
    fields: [{ kind: 'open-or-focus' }],
  },
  {
    type: P + 'CommandEndProgram',
    buildEmpty: () => ({ _type: P + 'CommandEndProgram', specific: true, apps: [], overlayText: '' }),
    fields: [{ kind: 'end-program' }],
  },
  {
    type: P + 'CommandKeystroke',
    buildEmpty: () => ({ _type: P + 'CommandKeystroke', type: 'KEY', keystroke: '', text: '', overlayText: '' }),
    fields: [{ kind: 'keystroke' }],
  },
  {
    type: P + 'CommandMedia',
    buildEmpty: () => ({ _type: P + 'CommandMedia', button: 'playPause', apps: [], overlayText: '' }),
    fields: [
      {
        kind: 'select', key: 'button', label: 'Media key', options: [
          { value: 'playPause', label: 'Play / pause' }, { value: 'next', label: 'Next track' },
          { value: 'prev', label: 'Previous track' }, { value: 'stop', label: 'Stop' }, { value: 'mute', label: 'Mute' },
        ],
      },
      // Windows: the first listed app that's running gets the key directly; if none run, it goes global.
      { kind: 'apps', key: 'apps', label: 'Send to app if running (Windows)' },
    ],
  },
  // Generic outputs: send to anything over HTTP/MQTT/OSC. On a dial the position maps (min/max or
  // formula) to the number replacing {{ value }}; on a button the value resolves at full scale.
  {
    type: P + 'CommandHttpRequest',
    buildEmpty: () => ({ _type: P + 'CommandHttpRequest', url: '', method: 'GET', headers: '', body: '', min: 0, max: 100, formula: '', dialParams: dialParams(), invert: false }),
    fields: [
      { kind: 'group', label: 'SET THE VALUE', steps: true },
      { kind: 'text', key: 'url', label: 'URL', placeholder: 'https://host/path?v={{ value }}', mono: true, template: true },
      {
        kind: 'select', key: 'method', label: 'Method', options: [
          { value: 'GET', label: 'GET' }, { value: 'POST', label: 'POST' }, { value: 'PUT', label: 'PUT' },
          { value: 'PATCH', label: 'PATCH' }, { value: 'DELETE', label: 'DELETE' },
        ],
      },
      { kind: 'textarea', key: 'headers', label: 'Headers (one Name: Value per line)', rows: 3, placeholder: 'Content-Type: application/json\nAuthorization: Bearer …', template: true },
      { kind: 'textarea', key: 'body', label: 'Body', rows: 4, placeholder: '{ "value": {{ value }} }', template: true },
      ...positionMapping('x is 0..1 — e.g. x*255 or 2000+x*4000'),
      { kind: 'group', label: 'READ THE CURRENT VALUE', help: READ_HELP, cols: 2, steps: true },
      { kind: 'text', key: 'readUrl', label: 'URL', placeholder: 'http://wled.local/json/state', mono: true, now: { sent: 'url', reading: 'http' }, steps: true },
      { kind: 'text', key: 'readProperty', label: 'Property, if it is JSON', placeholder: 'bri', mono: true, steps: true },
      ...rangeAndStep(),
    ],
  },
  {
    type: P + 'CommandMqttPublish',
    buildEmpty: () => ({ _type: P + 'CommandMqttPublish', topic: '', payload: '', min: 0, max: 100, formula: '', dialParams: dialParams(), invert: false }),
    fields: [
      { kind: 'group', label: 'SET THE VALUE', steps: true },
      { kind: 'text', key: 'topic', label: 'Topic', placeholder: 'home/livingroom/light', mono: true, template: true },
      { kind: 'textarea', key: 'payload', label: 'Payload', rows: 3, placeholder: '{{ value }} or e.g. {"brightness": {{ value }}}', template: true },
      ...positionMapping('x is 0..1 — e.g. x*255'),
      { kind: 'group', label: 'READ THE CURRENT VALUE', help: READ_HELP, cols: 2, steps: true },
      { kind: 'text', key: 'readTopic', label: 'Topic', placeholder: 'zigbee2mqtt/desk-lamp', mono: true, now: { sent: 'topic', reading: 'mqtt' }, steps: true },
      { kind: 'text', key: 'readProperty', label: 'Property, if it is JSON', placeholder: 'brightness', mono: true, steps: true },
      ...rangeAndStep(),
    ],
  },
  {
    type: P + 'CommandOscSend',
    buildEmpty: () => ({ _type: P + 'CommandOscSend', address: '', min: 0, max: 100, formula: '', dialParams: dialParams(), invert: false }),
    fields: [
      { kind: 'group', label: 'SET THE VALUE', steps: true },
      { kind: 'text', key: 'address', label: 'OSC address', placeholder: '/track/1/volume', mono: true, template: true },
      ...positionMapping('x is 0..1 — e.g. x or x*127'),
      { kind: 'group', label: 'READ THE CURRENT VALUE', help: READ_HELP, steps: true },
      { kind: 'text', key: 'readAddress', label: 'OSC address', placeholder: '/track/1/volume', mono: true, now: { sent: 'address', reading: 'osc' }, steps: true },
      ...rangeAndStep(),
    ],
  },

  // ── INTEGRATIONS ───────────────────────────────────────────────────────────
  {
    type: P + 'CommandObsSetSourceVolume',
    buildEmpty: () => ({ _type: P + 'CommandObsSetSourceVolume', sourceName: '', unMuteOnVolumeChange: false, muteAtZero: false, dialParams: dialParams(), invert: false }),
    fields: [
      { kind: 'select-live', key: 'sourceName', label: 'Source', source: 'obs-sources' },
      { kind: 'volume-mute', unmuteKey: 'unMuteOnVolumeChange' },
    ],
  },
  {
    type: P + 'CommandObsSetScene',
    buildEmpty: () => ({ _type: P + 'CommandObsSetScene', scene: '', overlayText: '' }),
    fields: [{ kind: 'select-live', key: 'scene', label: 'Scene', source: 'obs-scenes' }],
  },
  {
    type: P + 'CommandObsMuteSource',
    buildEmpty: () => ({ _type: P + 'CommandObsMuteSource', source: '', type: 'toggle', overlayText: '' }),
    fields: [
      { kind: 'select-live', key: 'source', label: 'Source', source: 'obs-sources' },
      { kind: 'mute', key: 'type', label: 'Action' },
    ],
  },
  {
    type: P + 'CommandObsAction',
    buildEmpty: () => ({ _type: P + 'CommandObsAction', action: 'TOGGLE_STREAM', overlayText: '' }),
    fields: [
      {
        kind: 'select', key: 'action', label: 'Action', options: [
          { value: 'START_STREAM', label: 'Start streaming' }, { value: 'STOP_STREAM', label: 'Stop streaming' }, { value: 'TOGGLE_STREAM', label: 'Toggle streaming' },
          { value: 'START_RECORD', label: 'Start recording' }, { value: 'STOP_RECORD', label: 'Stop recording' }, { value: 'TOGGLE_RECORD', label: 'Toggle recording' },
          { value: 'TOGGLE_RECORD_PAUSE', label: 'Toggle recording pause' },
          { value: 'PAUSE_RECORD', label: 'Pause recording' }, { value: 'RESUME_RECORD', label: 'Resume recording' },
          { value: 'START_VIRTUAL_CAM', label: 'Start virtual camera' }, { value: 'STOP_VIRTUAL_CAM', label: 'Stop virtual camera' }, { value: 'TOGGLE_VIRTUAL_CAM', label: 'Toggle virtual camera' },
          { value: 'START_REPLAY_BUFFER', label: 'Start replay buffer' }, { value: 'STOP_REPLAY_BUFFER', label: 'Stop replay buffer' },
          { value: 'TOGGLE_REPLAY_BUFFER', label: 'Toggle replay buffer' }, { value: 'SAVE_REPLAY_BUFFER', label: 'Save replay buffer' },
        ],
      },
    ],
  },
  {
    type: 'com.getpcpanel.commands.command.CommandVoiceMeeterBasic',
    buildEmpty: () => ({ _type: 'com.getpcpanel.commands.command.CommandVoiceMeeterBasic', ct: 'STRIP', index: 0, dt: 'GAIN', unMuteOnVolumeChange: false, muteAtZero: false, dialParams: dialParams(), invert: false }),
    fields: [
      { kind: 'select', key: 'ct', label: 'Type', options: VM_CONTROL_TYPES },
      { kind: 'select-live', key: 'index', label: 'Strip or bus', source: 'vm-indices' },
      { kind: 'select', key: 'dt', label: 'Parameter', options: VM_DIAL_TYPES },
      { kind: 'volume-mute', unmuteKey: 'unMuteOnVolumeChange', showWhen: { key: 'dt', equals: 'GAIN' } },
    ],
  },
  {
    type: 'com.getpcpanel.commands.command.CommandVoiceMeeterBasicButton',
    buildEmpty: () => ({ _type: 'com.getpcpanel.commands.command.CommandVoiceMeeterBasicButton', ct: 'STRIP', index: 0, bt: 'MUTE', overlayText: '' }),
    fields: [
      { kind: 'select', key: 'ct', label: 'Type', options: VM_CONTROL_TYPES },
      { kind: 'select-live', key: 'index', label: 'Strip or bus', source: 'vm-indices' },
      { kind: 'select', key: 'bt', label: 'Button', options: VM_BUTTON_TYPES },
    ],
  },
  {
    type: P + 'CommandVoiceMeeterAdvanced',
    buildEmpty: () => ({ _type: P + 'CommandVoiceMeeterAdvanced', ct: 'NEG_12_TO_12', fullParam: '', dialParams: dialParams(), invert: false }),
    fields: [
      { kind: 'select-live', key: 'fullParam', label: 'Parameter', source: 'vm-advanced', allowCustom: true },
      {
        kind: 'select', key: 'ct', label: 'Range', options: [
          { value: 'NEG_12_TO_12', label: '-12 … +12' }, { value: 'ZERO_TO_10', label: '0 … 10' },
          { value: 'NEG_40_TO_12', label: '-40 … +12' }, { value: 'NEG_60_TO_12', label: '-60 … +12' },
          { value: 'NEG_INF_TO_12', label: '-∞ … +12' }, { value: 'NEG_INF_TO_ZERO', label: '-∞ … 0' },
        ],
      },
    ],
  },
  {
    type: P + 'CommandVoiceMeeterAdvancedButton',
    buildEmpty: () => ({ _type: P + 'CommandVoiceMeeterAdvancedButton', bt: 'TOGGLE', fullParam: '', stringValue: '', overlayText: '' }),
    fields: [
      { kind: 'select-live', key: 'fullParam', label: 'Parameter', source: 'vm-advanced-buttons', allowCustom: true },
      {
        kind: 'select', key: 'bt', label: 'Action', options: [
          { value: 'TOGGLE', label: 'Toggle' }, { value: 'ENABLE', label: 'Turn on' },
          { value: 'DISABLE', label: 'Turn off' }, { value: 'STRING', label: 'Set value' },
        ],
      },
      { kind: 'text', key: 'stringValue', label: 'Value (for Set)', mono: true },
    ],
  },
  {
    type: WL + 'CommandWaveLinkChangeLevel',
    buildEmpty: () => ({ _type: WL + 'CommandWaveLinkChangeLevel', commandType: 'Channel', id1: '', id2: '', unMuteOnVolumeChange: false, muteAtZero: false, dialParams: dialParams(), invert: false }),
    fields: [
      {
        kind: 'select', key: 'commandType', label: 'Target', options: [
          { value: 'Channel', label: 'Channel' }, { value: 'Input', label: 'Input' },
          { value: 'Mix', label: 'Mix' }, { value: 'MixMaster', label: 'Master Mix' }, { value: 'Output', label: 'Output' },
        ],
      },
      { kind: 'wavelink-target' },
      { kind: 'volume-mute', unmuteKey: 'unMuteOnVolumeChange' },
    ],
  },
  {
    type: WL + 'CommandWaveLinkChangeMute',
    buildEmpty: () => ({ _type: WL + 'CommandWaveLinkChangeMute', commandType: 'Channel', id1: '', id2: '', muteType: 'toggle', overlayText: '' }),
    fields: [
      {
        kind: 'select', key: 'commandType', label: 'Target', options: [
          { value: 'Channel', label: 'Channel' }, { value: 'Input', label: 'Input' },
          { value: 'Mix', label: 'Mix' }, { value: 'MixMaster', label: 'Master Mix' }, { value: 'Output', label: 'Output' },
        ],
      },
      { kind: 'wavelink-target' },
      { kind: 'mute', key: 'muteType', label: 'Action' },
    ],
  },
  {
    type: WL + 'CommandWaveLinkMainOutput',
    buildEmpty: () => ({ _type: WL + 'CommandWaveLinkMainOutput', id: '', name: '', overlayText: '' }),
    fields: [{ kind: 'select-live', key: 'id', label: 'Output', source: 'wl-outputs' }],
  },
  {
    type: WL + 'CommandWaveLinkAddFocusToChannel',
    buildEmpty: () => ({ _type: WL + 'CommandWaveLinkAddFocusToChannel', id: '', name: '', overlayText: '' }),
    fields: [{ kind: 'select-live', key: 'id', label: 'Channel', source: 'wl-channels' }],
  },
  {
    type: 'sonar.volume',
    buildEmpty: () => ({ _type: 'sonar.volume', channel: 'Game', mix: 'monitoring', unMuteOnVolumeChange: false, muteAtZero: false, dialParams: dialParams(), invert: false }),
    fields: [
      { kind: 'select', key: 'channel', label: 'Channel', options: SONAR_CHANNEL_OPTS },
      { kind: 'select', key: 'mix', label: 'Mix', options: SONAR_MIX_OPTS },
      { kind: 'volume-mute', unmuteKey: 'unMuteOnVolumeChange' },
    ],
  },
  {
    type: 'sonar.mute',
    buildEmpty: () => ({ _type: 'sonar.mute', channel: 'Game', mix: 'monitoring', muteType: 'toggle', overlayText: '' }),
    fields: [
      { kind: 'select', key: 'channel', label: 'Channel', options: SONAR_CHANNEL_OPTS },
      { kind: 'select', key: 'mix', label: 'Mix', options: SONAR_MIX_OPTS },
      { kind: 'mute', key: 'muteType', label: 'Action' },
    ],
  },
  {
    type: 'streamdeck.action',
    buildEmpty: () => ({ _type: 'streamdeck.action', actionId: '', actionName: '', overlayText: '' }),
    fields: [{ kind: 'streamdeck-action' }],
  },
  {
    type: DC + 'CommandDiscordMute',
    buildEmpty: () => ({ _type: DC + 'CommandDiscordMute', target: 'self', muteType: 'toggle', overlayText: '' }),
    fields: [
      { kind: 'select-live', key: 'target', label: 'Target', source: 'discord-mute-targets', searchable: true },
      { kind: 'mute', key: 'muteType', label: 'Action' },
    ],
  },
  {
    type: DC + 'CommandDiscordSelfDeafen',
    buildEmpty: () => ({ _type: DC + 'CommandDiscordSelfDeafen', muteType: 'toggle', overlayText: '' }),
    fields: [{ kind: 'mute', key: 'muteType', label: 'Action' }],
  },
  {
    type: DC + 'CommandDiscordVolume',
    buildEmpty: () => ({ _type: DC + 'CommandDiscordVolume', target: 'mic', clearMuteOnChange: false, muteAtZero: false, dialParams: dialParams(), invert: false }),
    fields: [
      { kind: 'select-live', key: 'target', label: 'Target', source: 'discord-volume-targets', searchable: true },
      { kind: 'volume-mute', unmuteKey: 'clearMuteOnChange' },
    ],
  },
  {
    type: 'discord.select-user',
    buildEmpty: () => ({ _type: 'discord.select-user', control: -1, step: 'next' }),
    fields: [
      { kind: 'control', key: 'control', label: 'Control', defaultLabel: 'This control' },
      { kind: 'select', key: 'step', label: 'Member', options: [
        { value: 'next', label: 'Next member' },
        { value: 'previous', label: 'Previous member' },
        { value: 'first', label: 'First member' },
      ] },
    ],
  },
  {
    type: 'discord.selected-user-volume',
    buildEmpty: () => ({ _type: 'discord.selected-user-volume', clearMuteOnChange: false, muteAtZero: false, dialParams: dialParams(), invert: false }),
    fields: [{ kind: 'volume-mute', unmuteKey: 'clearMuteOnChange' }],
  },
  {
    type: 'discord.selected-user-mute',
    buildEmpty: () => ({ _type: 'discord.selected-user-mute', control: -1, muteType: 'toggle' }),
    fields: [
      { kind: 'control', key: 'control', label: 'Control', defaultLabel: 'This control' },
      { kind: 'mute', key: 'muteType', label: 'Action' },
    ],
  },
  {
    type: DC + 'CommandDiscordScreenShare',
    buildEmpty: () => ({ _type: DC + 'CommandDiscordScreenShare', mode: 'SCREEN', processName: [], overlayText: '' }),
    fields: [
      {
        kind: 'select', key: 'mode', label: 'Share', options: [
          { value: 'SCREEN', label: 'Choose in Discord' }, { value: 'PROCESS', label: 'Specific app' }, { value: 'FOCUS', label: 'Focused app' },
        ],
      },
      { kind: 'apps', key: 'processName', label: 'App', single: true, showWhen: { key: 'mode', equals: 'PROCESS' } },
    ],
  },
  {
    type: DC + 'CommandDiscordToggleVideo',
    buildEmpty: () => ({ _type: DC + 'CommandDiscordToggleVideo', overlayText: '' }),
    fields: [],
  },
  {
    type: DC + 'CommandDiscordJoinVoice',
    buildEmpty: () => ({ _type: DC + 'CommandDiscordJoinVoice', channelId: '', channelName: '', overlayText: '' }),
    fields: [{ kind: 'select-live', key: 'channelId', label: 'Voice channel', source: 'discord-channels' }],
  },
  {
    type: DC + 'CommandDiscordLeaveVoice',
    buildEmpty: () => ({ _type: DC + 'CommandDiscordLeaveVoice', overlayText: '' }),
    fields: [],
  },
  {
    type: HA + 'CommandHomeAssistantValue',
    buildEmpty: () => ({ _type: HA + 'CommandHomeAssistantValue', server: '', action: '', min: 0, max: 100, formula: '', dialParams: dialParams(), invert: false }),
    fields: [
      { kind: 'select-live', key: 'server', label: 'Server', source: 'ha-servers' },
      { kind: 'group', label: 'SET THE VALUE', steps: true },
      { kind: 'textarea', key: 'action', label: 'Action (paste YAML from Home Assistant)', rows: 6, placeholder: 'action: light.turn_on\ntarget:\n  entity_id: light.living_room\ndata:\n  brightness: {{ value }}', template: true },
      { kind: 'ha-help', withValue: true },
      ...positionMapping('x is 0..1 — e.g. x*255 or 2000+x*4000'),
      { kind: 'group', label: 'READ THE CURRENT VALUE', help: READ_HELP, cols: 2, steps: true },
      { kind: 'group', label: 'READ THE CURRENT VALUE', help: 'A motor fader or LED ring then follows this value, and {{ percent }} shows it. The attribute brightness_pct is the brightness of a light in %.', cols: 2, steps: false },
      { kind: 'text', key: 'readEntity', label: 'Entity', placeholder: 'media_player.living_room', mono: true, now: { sent: 'action', reading: 'ha' } },
      { kind: 'text', key: 'readAttribute', label: 'Attribute', placeholder: 'volume_level', mono: true },
      ...rangeAndStep(),
    ],
  },
  {
    type: HA + 'CommandHomeAssistantAction',
    buildEmpty: () => ({ _type: HA + 'CommandHomeAssistantAction', server: '', action: '', overlayText: '', readEntity: '' }),
    fields: [
      { kind: 'select-live', key: 'server', label: 'Server', source: 'ha-servers' },
      { kind: 'textarea', key: 'action', label: 'Action (paste YAML from Home Assistant)', rows: 6, placeholder: 'action: light.toggle\ntarget:\n  entity_id: light.living_room', template: true },
      { kind: 'ha-help' },
      { kind: 'ha-light', key: 'readEntity' },
    ],
  },
  {
    type: 'clipboard.set',
    buildEmpty: () => ({ _type: 'clipboard.set', text: '' }),
    fields: [
      { kind: 'text', key: 'text', label: 'Text', placeholder: 'Text to copy to the clipboard' },
    ],
  },
  {
    type: 'display.off',
    buildEmpty: () => ({ _type: 'display.off', displays: [] }),
    fields: [{ kind: 'displays', key: 'displays', use: 'power' }],
  },
  {
    type: 'display.brightness',
    buildEmpty: () => ({ _type: 'display.brightness', displays: [], dialParams: dialParams(), invert: false }),
    fields: [{ kind: 'displays', key: 'displays', use: 'brightness' }],
  },
  {
    type: 'device.show-controls',
    buildEmpty: () => ({ _type: 'device.show-controls', whileHeld: false, seconds: 10, size: 100 }),
    fields: [
      { kind: 'toggle', key: 'whileHeld', label: 'Only while the button or keys are held' },
      { kind: 'number', key: 'seconds', label: 'Show for (seconds, 0 = until the next press)', min: 0, max: 600 },
      { kind: 'number', key: 'size', label: 'Size (%)', min: 40, max: 200 },
    ],
  },
  {
    type: 'device.show-virtual',
    buildEmpty: () => ({ _type: 'device.show-virtual', device: '', place: 'mouse', size: 100, whileHeld: false, seconds: 0 }),
    fields: [
      { kind: 'select-live', key: 'device', label: 'Virtual device', source: 'virtual-devices' },
      { kind: 'select', key: 'place', label: 'Opens', options: [
        { value: 'mouse', label: 'At the mouse' },
        { value: 'last', label: 'Where it was last' },
        { value: 'middle', label: 'In the middle of the screen' },
      ] },
      { kind: 'number', key: 'size', label: 'Size (%)', min: 40, max: 200 },
      { kind: 'toggle', key: 'whileHeld', label: 'Only while the button or keys are held' },
      { kind: 'number', key: 'seconds', label: 'Close after not being used for (seconds, 0 = stays open)', min: 0, max: 600 },
    ],
  },
  {
    type: 'webui.open',
    buildEmpty: () => ({ _type: 'webui.open' }),
    fields: [],
  },
];

// COMMANDS is assembled from the Java-generated registry (label/category/kinds/integration/icon)
// joined with the hand-written field editors above, keyed by the command's persisted type id.
const FIELDS_BY_TYPE = new Map(FIELD_DEFS.map(d => [d.type, d] as const));
export const COMMANDS: CommandDef[] = GENERATED_COMMANDS.map(g => {
  // field schemas are keyed by the command's historical id; join on `legacy` so renaming the
  // persisted id to a nice one needs no change here. buildEmpty stamps the current (nice) _type.
  const f = FIELDS_BY_TYPE.get(g.legacy ?? g.type);
  if (!f) throw new Error('No field schema for command ' + g.type);
  return { ...g, buildEmpty: () => ({ ...f.buildEmpty(), _type: g.type }), fields: f.fields };
});

export const COMMAND_BY_TYPE = new Map(COMMANDS.map(c => [c.type, c]));

/**
 * Whether "Run dial actions at a level" can read the current level of an action of this type: brightness (the device's
 * runtime brightness) or a dial action implementing LevelReadable.
 */
export function isLevelReadable(type: string | undefined): boolean {
  return type === 'device.brightness' || !!(type && COMMAND_BY_TYPE.get(type)?.levelReadable);
}

