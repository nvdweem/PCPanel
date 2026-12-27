import { APP_ITSELF, ShowRow, Args, readable, readCondition, readLine, readValue, LEVEL_ROWS, WhenChoice, WhenRow, withoutSigns, runsOverLines } from './value-rows';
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

/**
 * A written condition as a title. One of several parts reads as a sentence, "Bank is Music and Desk lamp is off", in which
 * a part no row stands for is given as it is written. `self` is what the control goes by.
 */
export function describeCondition(condition: string | undefined, names: ValueOptionsService, serial: string, self = 'This control'): string {
  const text = readable(withoutSigns(condition ?? '').trim());
  if (!text) return 'Own condition';
  return describePart(text, names, serial, self) ?? sentence(text, names, serial, self);
}

/** What the control's own actions control is muted. */
export const OWN_MUTED = /^(!?)\s*(?:\w+\.target\.)?muted$/;

/** One comparison or state as "subject — what of it"; null for anything else. */
function describePart(text: string, names: ValueOptionsService, serial: string, self: string): string | null {
  if (text === 'true') return 'Always';
  if (text === 'false') return 'Never';
  const own = OWN_MUTED.exec(text);
  if (own) return `${self} — Is ${own[1] ? 'not ' : ''}muted`;
  const c = readCondition(text);
  if (c) return describeChoice(c, names, serial);
  const differs = split(text, '!=');
  if (differs.length === 2) {
    const same = readCondition(differs.join(' == '));
    if (same) return describeChoice(same, names, serial).replace(' — Is ', ' — Is not ');
  }
  const app = readValue(text.replace(/^!\s*/, ''), [APP_ITSELF]);
  return app ? `${subjectOf(app.row, app.args, names, serial)} — Has ${text.startsWith('!') ? 'no ' : ''}sound` : null;
}

function sentence(text: string, names: ValueOptionsService, serial: string, self: string, inner = false): string {
  for (const [sign, word] of [['||', 'or'], ['&&', 'and']]) {
    const parts = split(text, sign);
    if (parts.length < 2) continue;
    const said: string[] = [];
    const seen = new Set<string>();
    let subject = '';
    for (const part of parts.map(p => sentence(p, names, serial, self, true))) {
      if (seen.has(part.toLowerCase())) continue;
      seen.add(part.toLowerCase());
      // "Focused app is Spotify or Firefox"
      const about = /^(.+? is )(?!not )/.exec(part)?.[1] ?? '';
      said.push(sign === '||' && about && about === subject ? part.slice(about.length) : part);
      subject = about;
    }
    const all = said.map((s, i) => i ? s.replace(/^(Focused app|Default (?:output|microphone)|This control|Selected member) /, m => lower(m)) : s).join(` ${word} `);
    return inner && said.length > 1 ? `(${all})` : all;
  }
  const bare = text.trim();
  const bracketed = /^(!?)\s*\((.*)\)$/s.exec(bare);
  if (bracketed && closes(bracketed[2])) return bracketed[1] ? `not (${sentence(bracketed[2], names, serial, self)})` : sentence(bracketed[2], names, serial, self, inner);
  const part = describePart(bare, names, serial, self);
  if (!part) return bare;
  const [subject, ...rest] = part.split(' — ');
  return rest.length ? `${subject} ${lower(rest.join(' — '))}` : lower(part);
}

/** `text` cut at each `sign` that stands outside quotes and brackets. */
function split(text: string, sign: string): string[] {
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

/** Whether the brackets in `text` match by themselves, so that ones around it belong together. */
function closes(text: string): boolean {
  let depth = 0;
  for (const ch of text.replace(/'(?:[^'\\]|\\.)*'/g, '')) {
    if (ch === '(') depth++;
    if (ch === ')' && --depth < 0) return false;
  }
  return depth === 0;
}

/** Every line of a display's text in short: "Bank / “Muted”", "Bank / Desk lamp level"; a value no row stands for as it is written. */
export function describeText(text: string, names: ValueOptionsService, serial: string): string {
  if (/\{\{\s*#/.test(text) || runsOverLines(text)) return 'Own text';
  return text.split('\n').map(line => line.trim()).filter(Boolean).map(line => {
    if (!line.includes('{{')) return `“${line}”`;
    return line.replace(/(\{\{[^{}]*}})\s*%/g, '$1').replace(/\{\{[^{}]*}}/g, tag => {
      const found = readLine(tag);
      if (!found) return withoutSigns(tag);
      const { row, args } = found;
      if (!row.property) return subjectOf(row, args, names, serial);
      return row.subject === 'This control' ? row.property : `${subjectOf(row, args, names, serial)} ${lower(row.property)}`;
    });
  }).join(' / ');
}

export function describeShow(row: ShowRow, args: Args, names: ValueOptionsService, serial: string): string {
  const subject = subjectOf(row, args, names, serial);
  return row.property ? `${subject} — ${row.property}` : subject;
}

/** A level for a title: "Default output, volume"; null for one no row stands for. */
export function describeLevel(written: string, names: ValueOptionsService, serial: string): string | null {
  const found = readValue(withoutSigns(written), LEVEL_ROWS);
  if (!found) return null;
  const subject = subjectOf(found.row, found.args, names, serial);
  return found.row.property ? `${subject}, ${lower(found.row.property)}` : subject;
}

function unit(u: string): string { return u ? ` ${u}` : ''; }
export function lower(text: string): string { return /^[A-Z][A-Z]/.test(text) ? text : text.charAt(0).toLowerCase() + text.slice(1); }
