import { InputBinding, InputType, RelativeEncoding } from '../../models/generated/backend.types';

/** A MIDI device template as its JSON file holds it (see `MidiTemplate` on the backend). */
export interface TemplateJson {
  formatVersion: number;
  id: string;
  name: string;
  author?: string;
  description?: string;
  match?: { portName?: string };
  controls: ControlJson[];
  layout: { width: number; height: number };
  setups?: unknown[];
}

export type ControlKind = 'fader' | 'knob' | 'encoder' | 'wheel' | 'button' | 'touch' | 'pad' | 'display' | 'segmentDisplay' | 'led';
export type Recipe = 'sameAsInput' | 'noteLed' | 'ccValue' | 'mackieRing' | 'mackieScribble' | 'mackieTimecode' | 'sysex';

export interface RectJson { x: number; y: number; w: number; h: number; rotation?: number }

export interface OutputJson {
  recipe: Recipe;
  channel?: number; number?: number; on?: number; off?: number; blink?: number;
  deviceId?: number; line?: number; offset?: number; width?: number; pattern?: string;
}

export interface ControlJson {
  id: string;
  kind: ControlKind;
  label?: string;
  input?: InputBinding;
  outputs: OutputJson[];
  rect: RectJson;
}

export const KINDS: { value: ControlKind; label: string }[] = [
  { value: 'fader', label: 'Fader' }, { value: 'knob', label: 'Knob' }, { value: 'encoder', label: 'Endless knob' },
  { value: 'wheel', label: 'Jog wheel' }, { value: 'button', label: 'Button' }, { value: 'touch', label: 'Touch sensor' },
  { value: 'pad', label: 'Pad' }, { value: 'display', label: 'Text display' }, { value: 'segmentDisplay', label: 'Number display' },
  { value: 'led', label: 'Light' },
];

export const INPUT_TYPES: { value: InputType; label: string }[] = [
  { value: 'cc', label: 'Control change' }, { value: 'cc14', label: 'Control change, 14-bit' },
  { value: 'pitchBend', label: 'Pitch bend' }, { value: 'note', label: 'Note' },
  { value: 'ccButton', label: 'Control change, on/off' }, { value: 'programChange', label: 'Program change' },
];

export const ENCODINGS: { value: RelativeEncoding; label: string }[] = [
  { value: 'signMagnitude', label: 'Sign and magnitude (1 / 65)' },
  { value: 'twosComplement', label: 'Two\'s complement (1 / 127)' },
  { value: 'binaryOffset', label: 'Offset from 64 (65 / 63)' },
];

export type OutputField = 'channel' | 'number' | 'on' | 'off' | 'blink' | 'deviceId' | 'line' | 'offset' | 'width' | 'pattern';

/** The outputs offered, by what they do; each lists the fields it takes. */
export const RECIPES: { value: Recipe; label: string; fields: OutputField[]; advanced?: boolean }[] = [
  { value: 'sameAsInput', label: 'Moves with the level', fields: [] },
  { value: 'noteLed', label: 'Light: on, off or blinking', fields: ['channel', 'number', 'on', 'off', 'blink'] },
  { value: 'ccValue', label: 'Level as a control change', fields: ['channel', 'number'] },
  { value: 'mackieRing', label: 'LED ring (Mackie)', fields: ['number'] },
  { value: 'mackieScribble', label: 'Text display (Mackie)', fields: ['line', 'offset', 'width', 'deviceId'] },
  { value: 'mackieTimecode', label: 'Timecode display (Mackie)', fields: ['width'] },
  { value: 'sysex', label: 'Custom SysEx', fields: ['pattern'], advanced: true },
];

export const FIELD_LABELS: Record<OutputField, string> = {
  channel: 'Channel', number: 'Number', on: 'On value', off: 'Off value', blink: 'Blink value',
  deviceId: 'SysEx device id', line: 'Line', offset: 'Start', width: 'Characters', pattern: 'Pattern',
};

/** Where a binding's messages come from, as learning names it (`cc:0:7`); null when it can't receive. */
export function sourceKey(input: InputBinding | undefined): string | null {
  if (!input) return null;
  switch (input.type) {
    case 'cc': case 'cc14': case 'ccButton': return `cc:${input.channel}:${input.number}`;
    case 'note': return `note:${input.channel}:${input.number}`;
    case 'pitchBend': return `pb:${input.channel}:0`;
    case 'programChange': return `pc:${input.channel}:${input.number}`;
  }
}

export function emptyTemplate(): TemplateJson {
  return { formatVersion: 1, id: 'my-device', name: 'My device', controls: [], layout: { width: 100, height: 50 } };
}

export function outputOnly(kind: ControlKind): boolean {
  return kind === 'display' || kind === 'segmentDisplay' || kind === 'led';
}

/** A control id not used yet, from `base`. */
export function freeId(template: TemplateJson, base: string): string {
  const taken = new Set(template.controls.map(c => c.id));
  const clean = base.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/(^-|-$)/g, '') || 'control';
  if (!taken.has(clean)) return clean;
  for (let i = 2; ; i++) if (!taken.has(`${clean}-${i}`)) return `${clean}-${i}`;
}

/** A sensible size for a new control of `kind`, in layout units. */
export function defaultSize(kind: ControlKind, layout: { width: number }): { w: number; h: number } {
  const u = Math.max(layout.width / 25, 1);
  switch (kind) {
    case 'fader': return { w: u, h: u * 5 };
    case 'display': case 'segmentDisplay': return { w: u * 6, h: u * 1.5 };
    case 'wheel': return { w: u * 4, h: u * 4 };
    case 'knob': case 'encoder': return { w: u * 1.6, h: u * 1.6 };
    default: return { w: u * 1.4, h: u };
  }
}
