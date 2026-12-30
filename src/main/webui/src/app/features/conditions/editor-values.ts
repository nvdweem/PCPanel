import type { IconName } from '../../ui';
import { ROW_GROUPS, searchRows } from '../commands/command-rows';
import { ArgSpec, NOTIFICATION_SHOWS, readValue, SHOW_ROWS, ShowRow, WHEN_ROWS } from './value-rows';
import { lower } from './describe-value';

/** Something "Insert value" can write. */
export interface EditorValue {
  key: string;
  group: string;
  title: string;
  property: string;
  icon: IconName;
  /** What will be written, with what is still to be chosen as <app>. */
  code: string;
  kind: 'value' | 'word' | 'function' | 'snippet';
  /** The value to fill in; `args` is what it needs. */
  row?: ShowRow;
  insert: string;
  notOnMac?: boolean;
}
export interface EditorGroup { id: string; label: string; icon: IconName; values: EditorValue[]; }

export const LOGIC = 'logic';
export const CALCULATE = 'calculate';
const LABELS: Record<string, string> = { pcpanel: 'This control and device', network: 'MQTT', apps: 'Apps, time and sensors' };

const shown = (expr: string): string => expr.replace(/\{(\w+)}/g, '<$1>');
const chosen = (subject: string, args: ArgSpec[]): string => !args.length || /^(Another|A) /.test(subject) ? subject
  : `${subject}${args[1]?.id === 'mix' ? ' in a mix' : ''} you choose`;

function valueOf(row: Pick<ShowRow, 'key' | 'group' | 'name' | 'description' | 'icon' | 'subject' | 'args' | 'notOnMac' | 'words'>, expr: string, property: string): EditorValue {
  return {
    key: `${row.key}|${expr}`, group: row.group, title: chosen(row.subject, row.args), property: property ? lower(property) : '', icon: row.icon, code: shown(expr), kind: 'value',
    insert: expr, notOnMac: row.notOnMac, row: { ...row, subject: row.subject, property, expr },
  };
}

/** Every value of the lists a control's settings choose from, once each: what can be shown, and what can be so. */
const VALUES: EditorValue[] = (() => {
  const all = SHOW_ROWS.map(r => valueOf(r, r.expr, r.property));
  for (const r of WHEN_ROWS) {
    const form = r.form;
    if (form.kind === 'state') all.push(...form.states.map(s => valueOf(r, s.expr, s.is)));
    else if (form.kind === 'number' || form.kind === 'oneOf' || form.kind === 'compare') all.push(valueOf(r, form.expr, r.property ?? r.name.replace(/ is( in state)?$/, '')));
  }
  all.push(
    { key: 'value', group: 'pcpanel', title: 'Value', property: '', icon: 'gauge', code: 'value', insert: 'value', kind: 'value' },
    { key: 'raw', group: 'pcpanel', title: 'This control', property: 'position, 0–255', icon: 'gauge', code: 'raw', insert: 'raw', kind: 'value' },
    { key: 'muted', group: 'pcpanel', title: 'This control', property: 'muted', icon: 'volume-x', code: 'muted', insert: 'muted', kind: 'value' },
    { key: 'control.label', group: 'pcpanel', title: 'This control', property: 'place on the device', icon: 'sliders', code: 'control.label', insert: 'control.label', kind: 'value' },
    { key: 'time.hour', group: 'apps', title: 'Time', property: 'hour', icon: 'clock', code: 'time.hour', insert: 'time.hour', kind: 'value' },
    { key: 'time.minute', group: 'apps', title: 'Time', property: 'minute', icon: 'clock', code: 'time.minute', insert: 'time.minute', kind: 'value' },
    { key: 'time.second', group: 'apps', title: 'Time', property: 'second', icon: 'clock', code: 'time.second', insert: 'time.second', kind: 'value' },
    { key: 'time.pattern', group: 'apps', title: 'Time and date', property: 'your own format', icon: 'clock', code: "time.pattern.get('HH:mm:ss')", insert: "time.pattern.get('HH:mm:ss')", kind: 'value' },
    { key: 'bank.control', group: 'pcpanel', title: 'This control', property: 'bank', icon: 'layers', code: 'bank.control', insert: 'bank.control', kind: 'value' },
  );
  const seen = new Set<string>();
  return all.filter(v => !seen.has(v.insert) && !!seen.add(v.insert));
})();

const WORDS: EditorValue[] = [
  { key: 'and', group: LOGIC, title: 'And', property: 'both are so', icon: 'plus', code: '&&', insert: '&&', kind: 'word' },
  { key: 'or', group: LOGIC, title: 'Or', property: 'one of them is so', icon: 'split', code: '||', insert: '||', kind: 'word' },
  { key: 'not', group: LOGIC, title: 'Not', property: 'the opposite', icon: 'x', code: '!', insert: '!', kind: 'word' },
];
const SNIPPETS: EditorValue[] = [
  { key: 'if', group: LOGIC, title: 'If', property: 'a text only when something is so', icon: 'split', code: '{{#if …}}…{{/if}}', insert: '{{#if \u0000}}{{/if}}', kind: 'snippet' },
  { key: 'else', group: LOGIC, title: 'If, else', property: 'one text or another', icon: 'split', code: '{{#if …}}…{{#else}}…{{/if}}', insert: '{{#if \u0000}}{{#else}}{{/if}}', kind: 'snippet' },
];

/** The groups of "Insert value", for a text with {{#if}} as well; `functions` as the app names them. */
export function editorGroups(text: boolean, notification: boolean, functions: { name: string; insert: string; description?: string }[], lists: (group: string) => boolean, mac: boolean): EditorGroup[] {
  const values = VALUES.filter(v => lists(v.group) && !(v.notOnMac && mac) && (notification || !NOTIFICATION_SHOWS.has(v.key.split('|')[0])));
  const groups: EditorGroup[] = [...ROW_GROUPS].sort((a, b) => +(b.id === 'pcpanel') - +(a.id === 'pcpanel'))
    .map(g => ({ id: g.id, label: LABELS[g.id] ?? g.label, icon: g.icon ?? 'plug', values: values.filter(v => v.group === g.id) }));
  const logic = text ? [...SNIPPETS, ...WORDS] : WORDS;
  groups.push({ id: LOGIC, label: text ? 'If, and, or, not' : 'And, or, not', icon: 'split', values: logic });
  groups.push({ id: CALCULATE, label: 'Calculate and change text', icon: 'sliders-horizontal', values: functions.map(f => functionValue(f)) });
  return groups.filter(g => g.values.length);
}

/** The values of every group that match the words typed, as the list of actions searches its rows. */
export function findValues(groups: EditorGroup[], query: string): EditorValue[] {
  const rows = groups.flatMap(g => g.values.map(value => ({
    key: value.key, group: value.group, name: `${value.title} ${value.property}`, description: value.row?.description, words: `${g.label} ${value.row?.words ?? ''} ${value.insert}`, value,
  })));
  return searchRows(rows, query).map(r => r.value);
}

export function functionValue(f: { name: string; insert: string; description?: string }): EditorValue {
  return { key: `fn.${f.name}`, group: CALCULATE, title: f.name.replace('math:', ''), property: f.description ? lower(f.description) : '', icon: 'sliders-horizontal', code: f.insert, insert: f.insert,
    kind: f.name.startsWith('math:') ? 'value' : 'function' };
}

const NAMESPACE_ICONS: Record<string, IconName> = {
  core: 'sliders', audio: 'volume', media: 'circle-play', obs: 'clapperboard', wl: 'audio-lines', vm: 'sliders', discord: 'headphones', ha: 'house', sonar: 'volume', streamDeck: 'grid',
  mqtt: 'message-square', bank: 'layers', time: 'clock', panel: 'sliders', sensor: 'thermometer', apps: 'window', notification: 'bell',
};

/** The integration a namespace belongs to; the others are the app's own. */
const INTEGRATIONS: Record<string, string> = { obs: 'obs', wl: 'wavelink', vm: 'voicemeeter', discord: 'discord', ha: 'homeassistant', sonar: 'sonar', streamDeck: 'streamdeck' };
export function integrationOf(namespace: string): string { return INTEGRATIONS[namespace] ?? namespace; }

/** The icon of a value found by searching: that of the list's row it is, else its source's. */
export function iconOf(expression: string, group: string): IconName {
  const row = readValue(expression, SHOW_ROWS)?.row ?? readValue(expression, VALUES.flatMap(v => v.row ? [v.row] : []))?.row;
  return row?.icon ?? NAMESPACE_ICONS[group] ?? 'quote';
}

/** "And", "or" and "not" while they are typed. */
export function wordsFor(typed: string): EditorValue[] {
  const word = typed.toLowerCase();
  return word ? WORDS.filter(w => w.key.startsWith(word)) : [];
}
