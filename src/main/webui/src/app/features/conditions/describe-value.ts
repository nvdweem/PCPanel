import { ShowRow, Args, readCondition, readValue, SHOW_ROWS, LEVEL_ROWS, WhenChoice, WhenRow, withoutSigns } from './value-rows';
import { ValueOptionsService } from './value-options.service';

const DAYS: Record<string, string> = { mon: 'Mon', tue: 'Tue', wed: 'Wed', thu: 'Thu', fri: 'Fri', sat: 'Sat', sun: 'Sun' };
export const WEEK = Object.entries(DAYS).map(([value, label]) => ({ value, label }));

/** What a chosen row is about: "Spotify", "Music in Stream Mix", else the row's own subject. */
export function subjectOf(row: WhenRow | ShowRow, args: Args, names: ValueOptionsService, serial: string): string {
  const parts = row.args.map(a => names.argLabel(a, args, row.args, serial)).filter(Boolean);
  return parts.length ? parts.join(row.args[1]?.id === 'mix' ? ' in ' : ' ') : row.subject;
}

/** A condition as its card's title: "OBS — Is streaming", "Spotify — Volume above 70 %". */
export function describeChoice(c: WhenChoice, names: ValueOptionsService, serial: string): string {
  const { row } = c;
  const form = row.form;
  const subject = subjectOf(row, c.args, names, serial);
  switch (form.kind) {
    case 'own': return 'Own condition';
    case 'state': {
      if (row.args.some(a => !c.args[a.id])) return row.subject === 'App' ? row.name : row.subject;
      const state = form.states[c.state ?? 0];
      const text = c.not ? state.not : state.is;
      if (row.key === 'apps.on-dial') return `${row.subject} — Is ${c.not ? 'not ' : ''}on ${subject}`;
      return `${subject} — ${/^(Replay|Virtual)/.test(text) ? text : 'Is ' + lower(text)}`;
    }
    case 'number': return `${subject} — ${row.property ? row.property + ' ' : 'Is '}${c.op === '<' ? 'below' : 'above'} ${c.value}${unit(names.unitOf(c))}`;
    case 'oneOf': return c.value ? `${subject} — Is ${names.valueLabel(c, serial)}` : row.args.length ? subject : row.name;
    case 'compare': return c.value ? `${subject} — Is ${c.op === '>' ? 'above ' : c.op === '<' ? 'below ' : ''}${c.value}` : subject;
    case 'time': {
      const [from, to] = (c.value ?? '').split('-');
      return `Time — Between ${from} and ${to}`;
    }
    case 'days': return `Day — Is ${(c.value ?? '').split(',').filter(Boolean).map(d => DAYS[d] ?? d).join(', ')}`;
  }
}

/** A written condition as a title; one the list can't show is "Own condition". */
export function describeCondition(condition: string | undefined, names: ValueOptionsService, serial: string): string {
  const c = readCondition(condition ?? '');
  return c ? describeChoice(c, names, serial) : 'Own condition';
}

export function describeShow(row: ShowRow, args: Args, names: ValueOptionsService, serial: string): string {
  const subject = subjectOf(row, args, names, serial);
  return row.property ? `${subject} — ${row.property}` : subject;
}

/** The first line of a text, or a level, for a title: "Default output, name"; null for a text of one's own. */
export function describeWritten(written: string, level: boolean, names: ValueOptionsService, serial: string): string | null {
  const found = readValue(withoutSigns(level ? written : written.replace(/\s*%\s*$/, '')), level ? LEVEL_ROWS : SHOW_ROWS);
  if (!found) return null;
  const subject = subjectOf(found.row, found.args, names, serial);
  return found.row.property ? `${subject}, ${lower(found.row.property)}` : subject;
}

function unit(u: string): string { return u ? ` ${u}` : ''; }
export function lower(text: string): string { return /^[A-Z][A-Z]/.test(text) ? text : text.charAt(0).toLowerCase() + text.slice(1); }
