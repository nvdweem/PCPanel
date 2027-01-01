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
  layout: { width: number; height: number; decorations?: DecorationJson[] };
  setups?: unknown[];
  /** The Mackie channel strip (0–7) a single-strip device is kept on. */
  mackieStrip?: number;
}

export type ControlKind = 'fader' | 'knob' | 'encoder' | 'wheel' | 'button' | 'touch' | 'pad' | 'display' | 'segmentDisplay' | 'led' | 'meter';
export type Recipe = 'sameAsInput' | 'noteLed' | 'ccValue' | 'mackieRing' | 'mackieScribble' | 'mackieTimecode' | 'mackieMeter' | 'ccMeter' | 'sysex';

export interface RectJson { x: number; y: number; w: number; h: number; rotation?: number }

export type DecorationKind = 'text' | 'image';

/** Something printed on the device that is not a control, drawn under the controls. */
export interface DecorationJson {
  kind: DecorationKind;
  rect: RectJson;
  text?: string;
  /** #RRGGBB */
  color?: string;
  /** A picture embedded as a data:image/…;base64, URL. */
  image?: string;
  /** A text's height in layout units; without one it fills its rectangle's height. */
  size?: number;
  align?: 'start' | 'center' | 'end';
}

export const DECORATIONS: { value: DecorationKind; label: string }[] = [
  { value: 'text', label: 'Text' }, { value: 'image', label: 'Picture' },
];

/** A picture's data URL as the backend accepts it (MidiTemplateValidator): embedded, never a link. */
export const PICTURE_URL = /^data:image\/(?:png|jpeg|webp|svg\+xml);base64,[A-Za-z0-9+/]+={0,2}$/;
/** The longest picture data URL a template takes (MidiTemplateValidator.MAX_IMAGE_LENGTH). */
export const MAX_PICTURE_LENGTH = 96 * 1024;

/** The picture to draw, or null when `url` is not an embedded picture. */
export function pictureUrl(url: string | undefined | null): string | null {
  return url && url.length <= MAX_PICTURE_LENGTH && PICTURE_URL.test(url) ? url : null;
}

export interface OutputJson {
  recipe: Recipe;
  channel?: number; number?: number; on?: number; off?: number; blink?: number;
  deviceId?: number; line?: number; offset?: number; width?: number; pattern?: string;
  /** How a display writes a time in its text; spaces around it give it a fixed place among 7-segment digits. */
  timeFormat?: string;
}

export interface ControlJson {
  id: string;
  kind: ControlKind;
  label?: string;
  input?: InputBinding;
  /** What pressing a knob, encoder or wheel sends: its press actions run, as a PCPanel knob's do. */
  push?: InputBinding;
  /** A knob, encoder or wheel that can be pressed, also without a `push` that says what it sends. */
  pressable?: boolean;
  outputs: OutputJson[];
  rect: RectJson;
  /** An icon the device's picture shows instead of the label. */
  icon?: string;
  /** The picture shows the control's shape only, without its name or icon. */
  hideLabel?: boolean;
  /** How many LEDs the picture draws in a knob's, encoder's or wheel's ring (11 without it). */
  ringLeds?: number;
  /** The control's own color as it looks unlit, a display's background (#RRGGBB). */
  buttonColor?: string;
  /** The color its light shows when lit, a display's text (#RRGGBB). */
  lightColor?: string;
  /** A display's colors in the light theme (#RRGGBB). */
  inLight?: { background?: string; text?: string };
  /** A meter's LEDs (8 without it). */
  segments?: number;
  /** The id of the control whose level a meter shows by default. */
  follows?: string;
  /**
   * The function a button puts the device's controls in: `normal`, or its own id, which makes a second function named after it
   * (Master, Layer B). The device switches by itself; the button sends nothing the app acts on.
   */
  switchesTo?: string;
  /** The function the control works in, `normal` or the id of the button that makes one; without it, in every function. */
  worksIn?: string;
}

/** The function a device is in when none of its buttons has switched it. */
export const NORMAL_FUNCTION = 'normal';

/**
 * The template's functions, normal first, named as the device names them: normal after a button that switches to it
 * (Layer A), each other after the button that makes it. Normal alone when no button makes one.
 */
export function templateFunctions(template: TemplateJson): { id: string; name: string }[] {
  const made = template.controls.filter(c => c.switchesTo === c.id);
  const back = template.controls.find(c => c.switchesTo === NORMAL_FUNCTION);
  return [
    { id: NORMAL_FUNCTION, name: (made.length && back?.label) || 'Normal' },
    ...made.map(c => ({ id: c.id, name: c.label || c.id })),
  ];
}

export const KINDS: { value: ControlKind; label: string }[] = [
  { value: 'fader', label: 'Fader' }, { value: 'knob', label: 'Knob' }, { value: 'encoder', label: 'Encoder' },
  { value: 'wheel', label: 'Jog wheel' }, { value: 'button', label: 'Button' }, { value: 'touch', label: 'Touch sensor' },
  { value: 'pad', label: 'Pad' }, { value: 'display', label: 'Text display' }, { value: 'segmentDisplay', label: 'Number display' },
  { value: 'led', label: 'Light' }, { value: 'meter', label: 'Meter' },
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

export type OutputField = 'channel' | 'number' | 'on' | 'off' | 'blink' | 'deviceId' | 'line' | 'offset' | 'width' | 'pattern' | 'timeFormat';
export const TEXT_FIELDS: ReadonlySet<OutputField> = new Set(['pattern', 'timeFormat']);

/** The outputs offered, by what they do; each lists the fields it takes. */
export const RECIPES: { value: Recipe; label: string; fields: OutputField[]; advanced?: boolean }[] = [
  { value: 'sameAsInput', label: 'Moves with the level', fields: [] },
  { value: 'noteLed', label: 'Light: on, off or blinking', fields: ['channel', 'number', 'on', 'off', 'blink'] },
  { value: 'ccValue', label: 'Level as a control change', fields: ['channel', 'number'] },
  { value: 'mackieRing', label: 'LED ring (Mackie)', fields: ['number'] },
  { value: 'mackieScribble', label: 'Text display (Mackie)', fields: ['line', 'offset', 'width', 'deviceId', 'timeFormat'] },
  { value: 'mackieTimecode', label: 'Timecode display (Mackie)', fields: ['width', 'timeFormat'] },
  { value: 'mackieMeter', label: 'Meter (Mackie)', fields: ['channel', 'number'] },
  { value: 'ccMeter', label: 'Meter lit one LED at a time (control change)', fields: ['channel', 'number'] },
  { value: 'sysex', label: 'Custom SysEx', fields: ['pattern', 'timeFormat'], advanced: true },
];

/** A Mackie time display: its last three digits are frames. */
export const MACKIE_TIME = 'HHmmss   ';

export const FIELD_LABELS: Record<OutputField, string> = {
  channel: 'Channel', number: 'Number', on: 'On value', off: 'Off value', blink: 'Blink value',
  deviceId: 'SysEx device id', line: 'Line', offset: 'Start', width: 'Characters', pattern: 'Pattern', timeFormat: 'Time as',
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
  return { formatVersion: 1, id: 'my-device', name: 'My device', controls: [], layout: { width: LEARN_WIDTH, height: LEARN_HEIGHT } };
}

// ── learned controls: four to a row at the next free spot, as TemplateLearning.java places them ──
const LEARN_WIDTH = 200;
const LEARN_HEIGHT = 113;
const PER_ROW = 4;
const CELL_LEFT = 12;
const CELL = 44;
const CELL_TOP = 17.5;
const ROW = 48;
const CELL_HEIGHT = 36;
const CELL_BOTTOM = 11.5;

function cellRect(slot: number): RectJson {
  return { x: CELL_LEFT + CELL * (slot % PER_ROW), y: CELL_TOP + ROW * Math.floor(slot / PER_ROW), w: CELL, h: CELL_HEIGHT };
}

/** The shape of a learned control of `kind` in cell `slot`: a button its name inside, the others with their name below. */
function learnedRect(slot: number, kind: ControlKind): RectJson {
  const cell = cellRect(slot);
  const cx = cell.x + CELL / 2;
  if (kind === 'button' || kind === 'touch' || kind === 'pad') return { x: cx - 17, y: cell.y, w: 34, h: 17 };
  if (kind === 'fader') return { x: cx - 5, y: cell.y, w: 10, h: 34 };
  return { x: cx - 8.5, y: cell.y, w: 17, h: 17 };
}

/** `rect` with its width and height swapped around the same center, within a canvas of `width` × `height`. */
export function turned(rect: RectJson, width: number, height: number): RectJson {
  const w = Math.min(rect.h, width), h = Math.min(rect.w === rect.h ? rect.w / 2 : rect.w, height); // a square one has no direction to turn
  const within = (v: number, max: number) => Math.max(0, Math.min(v, max));
  return { ...rect, x: within(rect.x + (rect.w - w) / 2, width - w), y: within(rect.y + (rect.h - h) / 2, height - h), w, h };
}

function rectsOverlap(a: RectJson, b: RectJson): boolean {
  return a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h;
}

/** A control's name as the device sends it: CC 7, Note 36, Pitch bend; with its channel when that is not the first. */
export function learnedLabel(binding: InputBinding): string {
  const name = binding.type === 'note' ? `Note ${binding.number}` : binding.type === 'pitchBend' ? 'Pitch bend'
    : binding.type === 'programChange' ? `Program ${binding.number}` : `CC ${binding.number}`;
  return binding.channel === 0 ? name : `${name} ch ${binding.channel + 1}`;
}

function learnedIdBase(binding: InputBinding): string {
  const base = binding.type === 'note' ? `note-${binding.number}` : binding.type === 'pitchBend' ? 'pitch-bend'
    : binding.type === 'programChange' ? `program-${binding.number}` : `cc-${binding.number}`;
  return binding.channel === 0 ? base : `${base}-ch${binding.channel + 1}`;
}

/** Adds a control for a learned `binding` of `kind` to `t` at the next free spot, the canvas growing a row when needed; its id. */
export function addLearned(t: TemplateJson, kind: ControlKind, binding: InputBinding): string {
  let slot = 0;
  const shapes = [...t.controls.map(c => c.rect), ...(t.layout.decorations ?? []).map(d => d.rect)];
  while (shapes.some(r => rectsOverlap(cellRect(slot), r))) slot++;
  const base = learnedIdBase(binding);
  let id = base;
  for (let i = 2; t.controls.some(c => c.id === id); i++) id = `${base}-${i}`;
  t.controls.push({ id, kind, label: learnedLabel(binding), input: { ...binding }, outputs: [], rect: learnedRect(slot, kind) });
  const rows = Math.floor(slot / PER_ROW) + 1;
  t.layout.height = Math.max(t.layout.height, LEARN_HEIGHT, CELL_TOP + ROW * (rows - 1) + CELL_HEIGHT + CELL_BOTTOM);
  return id;
}

/** The shape of a learned control redrawn for `kind` in the cell it sits in; a shape placed by hand stays as it is. */
export function relearnedRect(rect: RectJson, kind: ControlKind): RectJson {
  for (let slot = 0; cellRect(slot).y <= rect.y + rect.h; slot++) {
    for (const k of ['button', 'fader', 'knob'] as ControlKind[]) {
      const r = learnedRect(slot, k);
      if (r.x === rect.x && r.y === rect.y && r.w === rect.w && r.h === rect.h) return learnedRect(slot, kind);
    }
  }
  return rect;
}

export function outputOnly(kind: ControlKind): boolean {
  return kind === 'display' || kind === 'segmentDisplay' || kind === 'led' || kind === 'meter';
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
    case 'meter': return { w: u * 0.4, h: u * 3 };
    case 'knob': case 'encoder': return { w: u * 1.6, h: u * 1.6 };
    default: return { w: u * 1.4, h: u };
  }
}

/** Whether a control shows a level, as MidiTemplateCodec.showsLevel decides: on a knob, encoder or wheel, an LED ring. */
/** Whether the control has a light it shows on, off or blinking, as MidiTemplateCodec.showsLight decides. */
export function showsLight(c: ControlJson): boolean {
  return c.outputs.some(o => o.recipe === 'noteLed' || (o.recipe === 'ccValue' && o.on != null));
}

export interface ScreenColors { background: string; text: string }

/** What a display has without colors of its own, per theme: its background and its text. */
const SCREEN_COLORS: Partial<Record<ControlKind, { dark: ScreenColors; light: ScreenColors }>> = {
  display: { dark: { background: '#0A1A12', text: '#B9F5D0' }, light: { background: '#D3E8DB', text: '#174D30' } },
  segmentDisplay: { dark: { background: '#160C08', text: '#FF5A3D' }, light: { background: '#F6E4DE', text: '#B8290F' } },
};

/** The colors of a display in each theme; null for another kind. A display with colors of its own but none for the light
 *  theme keeps its own there. */
export function screenColors(c: Pick<ControlJson, 'buttonColor' | 'lightColor' | 'inLight'> & { kind: string }): { dark: ScreenColors; light: ScreenColors } | null {
  const own = SCREEN_COLORS[c.kind as ControlKind];
  if (!own) return null;
  const pick = (background: string | undefined, text: string | undefined, or: ScreenColors) =>
    ({ background: hex(background) ?? or.background, text: hex(text) ?? or.text });
  const dark = pick(c.buttonColor, c.lightColor, own.dark);
  const light = c.inLight ? pick(c.inLight.background, c.inLight.text, own.light) : c.buttonColor || c.lightColor ? dark : own.light;
  return { dark, light };
}

export function sameColors(a: ScreenColors, b: ScreenColors): boolean {
  return a.background.toUpperCase() === b.background.toUpperCase() && a.text.toUpperCase() === b.text.toUpperCase();
}

function hex(color: string | undefined): string | undefined {
  return color && /^#[0-9a-f]{6}$/i.test(color) ? color : undefined;
}

export function showsLevel(c: ControlJson): boolean {
  const analog = c.kind === 'fader' || c.kind === 'knob' || c.kind === 'encoder' || c.kind === 'wheel';
  return c.outputs.some(o => o.recipe === 'mackieRing'
    || (analog && (o.recipe === 'sameAsInput' || o.recipe === 'sysex' || (o.recipe === 'ccValue' && o.on == null))));
}

/**
 * The digits of a display with where `timeFormat` puts a time among them, left to right: H, m, s, what stands between them,
 * or nothing. Null for an output that isn't 7-segment digits.
 */
export function timePlaces(o: OutputJson): string[] | null {
  const width = o.recipe === 'mackieTimecode' ? o.width ?? 10 : o.recipe === 'sysex' ? Number(o.pattern?.match(/\{segments:(\d+)}/)?.[1] ?? 0) : 0;
  if (!width) return null;
  const cells: string[] = [];
  for (const c of o.timeFormat ?? '') {
    if (c === '.' && cells.length) cells[cells.length - 1] += '.'; // a point goes with the digit before it
    else cells.push(c.trim());
  }
  return [...Array<string>(Math.max(0, width - cells.length)).fill(''), ...cells].slice(-width);
}
