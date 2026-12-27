/**
 * What the text editor knows about a text without Angular: which part of it is a value, which word the caret is in, and
 * what the text becomes when a value is inserted.
 */
export type EditorMode = 'text' | 'condition' | 'level';

export interface Span { start: number; end: number; }
/** A text and where its caret is. */
export interface Edit { text: string; caret: number; }

/** One stretch of a line in one style. */
export interface Segment { text: string; kind: SegmentKind; wrong: boolean; }
export type SegmentKind = 'plain' | 'sign' | 'value' | 'other';
export interface Line { segments: Segment[]; }

/** A name with its parts: `audio.app.get('x').muted`; the last call may still be open. */
const PATH = /[A-Za-z_]\w*(?::[a-z]+)?(?:\.(?:get|containsKey)\((?:'(?:[^'\\]|\\.)*'?|-?\d*)\)?|\.\w*)*/g;
const WORDS_OF_CONDITIONS = new Set(['and', 'or', 'not', 'true', 'false', 'if', 'else', 'for', 'each', 'in', 'let']);

/** The {{ … }} the position is in, without its signs; null outside one. A tag ends at its signs, else at the end of the line. */
export function tagAt(text: string, at: number): (Span & { closed: boolean }) | null {
  const open = text.lastIndexOf('{{', at - 2);
  if (open < 0 || open + 2 > at) return null;
  const close = text.indexOf('}}', open + 2);
  if (close >= 0 && close < at) return null;
  const next = text.indexOf('{{', open + 2);
  if (close >= 0 && (next < 0 || close < next)) return { start: open + 2, end: close, closed: true };
  const line = text.indexOf('\n', at);
  return { start: open + 2, end: Math.min(line < 0 ? text.length : line, next < 0 ? text.length : next), closed: false };
}

/** Where expressions stand: the tags of a text, or all of a condition or level. */
export function expressions(text: string, mode: EditorMode): Span[] {
  if (mode !== 'text' && !text.includes('{{')) return [{ start: 0, end: text.length }];
  return [...text.matchAll(/\{\{((?:(?!}}|\{\{)[^\n])*)(?:}})?/g)].map(m => ({ start: m.index! + 2, end: m.index! + 2 + m[1].length }));
}

/** The text in lines, each cut where its style changes; `wrong` marks the parts with a mistake. */
export function highlight(text: string, mode: EditorMode, wrong: Span[]): Line[] {
  const kinds: SegmentKind[] = new Array(text.length).fill('plain');
  for (const e of expressions(text, mode)) {
    const signed = text.startsWith('{{', e.start - 2);
    kinds.fill('other', e.start, e.end);
    if (signed) {
      kinds.fill('sign', e.start - 2, e.start);
      if (text.startsWith('}}', e.end)) kinds.fill('sign', e.end, e.end + 2);
    }
    const quoted = [...text.slice(e.start, e.end).matchAll(/'(?:[^'\\]|\\.)*'?/g)].map(m => ({ start: m.index!, end: m.index! + m[0].length }));
    for (const m of text.slice(e.start, e.end).matchAll(PATH)) {
      if (WORDS_OF_CONDITIONS.has(m[0]) || quoted.some(q => q.start < m.index! && m.index! < q.end) || /\w/.test(text[e.start + m.index! - 1] ?? '')) continue;
      kinds.fill('value', e.start + m.index!, e.start + m.index! + m[0].length);
    }
  }
  const lines: Line[] = [];
  let at = 0;
  for (const line of text.split('\n')) {
    const segments: Segment[] = [];
    for (let i = at; i < at + line.length; i++) {
      const isWrong = wrong.some(w => w.start <= i && i < w.end);
      const last = segments.at(-1);
      if (last && last.kind === kinds[i] && last.wrong === isWrong) last.text += text[i];
      else segments.push({ text: text[i], kind: kinds[i], wrong: isWrong });
    }
    lines.push({ segments });
    at += line.length + 1;
  }
  return lines;
}

/** What is being typed at the caret. */
export interface Typing {
  /** What an inserted value takes the place of. */
  word: Span;
  /** What has been typed of it. */
  query: string;
  /** With more than one word before the caret: all of them, "kitchen lamp", to look for first. */
  phrase?: Span & { query: string };
}

/** What the caret is in the middle of, where a value can stand; null in plain text, in quotes and after a space. */
export function typingAt(text: string, caret: number, mode: EditorMode): Typing | null {
  const tag = tagAt(text, caret);
  if (mode === 'text' && !tag) return null;
  const from = tag?.start ?? 0;
  const end = tag?.end ?? text.length;
  const before = text.slice(from, caret);
  for (const m of before.matchAll(PATH)) {
    if (m.index! + m[0].length !== before.length || /[\w']/.test(before[m.index! - 1] ?? '')) continue;
    if (quotesOpen(before.slice(0, m.index!))) return null;
    const word = { start: from + m.index!, end: caret + /^\w*/.exec(text.slice(caret, end))![0].length };
    // the words before it that could be of the same name: not the values and joining words of what stands there
    const words = /(?:[A-Za-z]\w*\s+)+[A-Za-z]\w*$/.exec(before)?.[0] ?? '';
    const start = Math.max(...[...words.matchAll(/\b(?:and|or|not|if|for|each|in|else)\s+/g)].map(j => j.index! + j[0].length), 0);
    const phrase = !start && words && /[\w.')]$/.test(before.slice(0, before.length - words.length)) ? words.slice(start).replace(/^\w+\s+/, '') : words.slice(start);
    return { word, query: m[0], phrase: /\s/.test(phrase) ? { start: caret - phrase.length, end: word.end, query: phrase } : undefined };
  }
  return null;
}

function quotesOpen(text: string): boolean { return (text.replace(/\\./g, '').match(/'/g)?.length ?? 0) % 2 === 1; }

/** Puts a value where `place` is; in a text it always becomes a complete {{ … }}. */
export function insertValue(text: string, place: Span, expression: string, mode: EditorMode): Edit {
  const tag = tagAt(text, place.start);
  const before = text.slice(0, place.start);
  const after = text.slice(place.end);
  if (mode !== 'text' || tag?.closed) {
    const inTag = !!tag?.closed;
    const spaced = inTag && before.endsWith('{{') ? ' ' : /[\w)']$/.test(before) ? ' ' : '';
    const tail = inTag && after.startsWith('}}') || /^[\w(]/.test(after) ? ' ' : '';
    const alone = inTag && mode === 'text' && !text.slice(tag!.start, place.start).trim() && !text.slice(place.end, tag!.end).trim();
    const caret = before.length + spaced.length + expression.length;
    const result = before + spaced + expression + tail + after;
    return { text: result, caret: alone ? result.indexOf('}}', caret) + 2 : caret };
  }
  if (tag) {
    const start = text.slice(tag.start, place.start);
    const inserted = (start ? '' : ' ') + expression + ' }}';
    return { text: before + inserted + after, caret: before.length + inserted.length };
  }
  const inserted = `{{ ${expression} }}`;
  return { text: before + inserted + after, caret: before.length + inserted.length };
}

/** Puts a function after the value before the caret: `percent` becomes `percent.round(0)`, `percent * 2`. */
export function insertFunction(text: string, place: Span, insert: string, mode: EditorMode): Edit {
  // right behind a {{ … }} it is that value's
  const closed = mode === 'text' ? /\s*}}$/.exec(text.slice(0, place.start)) : null;
  const at = closed && !tagAt(text, place.start) ? place.start - closed[0].length : null;
  const span = at === null ? place : { start: at, end: at };
  const head = text.slice(0, span.start).replace(/[.\s]+$/, m => /\n/.test(m) ? m : '');
  const sum = /^[*/+-]/.test(insert);
  if (!/[\w)']$/.test(head) || mode === 'text' && !tagAt(text, span.start)) return insertValue(text, place, `percent${sum ? ' ' : '.'}${insert}`, mode);
  const joined = head + (sum ? ' ' : '.') + insert;
  const rest = text.slice(span.end);
  return { text: joined + rest, caret: joined.length };
}

/** Adds "and", "or" or "not" at the caret, with a space on each side. */
export function insertWord(text: string, place: Span, word: string, mode: EditorMode): Edit {
  if (mode === 'text' && !tagAt(text, place.start)) return insertValue(text, place, word, mode);
  const before = text.slice(0, place.start);
  const joined = before + (/[\s(]$|^$/.test(before) ? '' : ' ') + word + (word === '!' ? '' : ' ');
  return { text: joined + text.slice(place.end).replace(/^ +/, ''), caret: joined.length };
}

/** Writes a condition out at the caret; next to another one both must be so. */
export function insertCondition(text: string, place: Span, condition: string): Edit {
  const before = text.slice(0, place.start);
  const after = text.slice(place.end);
  const joins = (part: string, side: RegExp) => !!part.trim() && !side.test(part.trim());
  const head = before + (joins(before, /(&&|\|\||[!(?:]|\band|\bor|\bnot)$/) ? (/\s$/.test(before) ? '&& ' : ' && ') : /(&&|\|\||[?:]|\band|\bor|\bnot)$/.test(before) ? ' ' : '') + condition;
  return { text: head + (joins(after, /^(&&|\|\||[)?:]|and\b|or\b)/) ? (/^\s/.test(after) ? ' &&' : ' && ') : '') + after, caret: head.length };
}

/** A condition or level as typed or pasted: around one expression the signs say nothing. */
export function leaveOutSigns(text: string, caret: number): Edit {
  if (/\{\{\s*[#/]/.test(text)) return { text, caret }; // {{#if}} and the like stay as they are
  let at = caret;
  const result = text.replace(/\{\{ ?| ?}}/g, (m, start: number) => {
    if (start + m.length <= caret) at -= m.length;
    else if (start < caret) at -= caret - start;
    return '';
  });
  return { text: result, caret: at };
}

/** The steps Ctrl+Z takes back in one field: a word, or something inserted, at a time. */
export class EditSteps {
  private readonly past: Edit[] = [];
  private future: Edit[] = [];
  private typing = false;

  constructor(private now: Edit) {}

  /** Something was typed (`joins`: it goes on where the last typing ended), pasted or inserted. */
  add(next: Edit, typed: boolean): void {
    if (next.text === this.now.text) {
      this.now = next;
      return;
    }
    const grew = next.text.length === this.now.text.length + 1 && next.caret === this.now.caret + 1;
    const added = next.text[next.caret - 1] ?? '';
    const endsWord = /\s/.test(this.now.text[this.now.caret - 1] ?? ' ') && !/\s/.test(added);
    const goesOn = typed && this.typing && grew && !endsWord && added !== '\n';
    if (!goesOn) this.past.push(this.now);
    this.typing = typed && grew;
    this.future = [];
    this.now = next;
  }

  /** The caret went elsewhere: what is typed there is a step of its own. */
  moved(caret: number): void {
    if (caret !== this.now.caret) this.typing = false;
    this.now = { ...this.now, caret };
  }

  undo(): Edit | null { return this.step(this.past, this.future); }
  redo(): Edit | null { return this.step(this.future, this.past); }

  private step(from: Edit[], to: Edit[]): Edit | null {
    const next = from.pop();
    if (!next) return null;
    to.push(this.now);
    this.typing = false;
    return this.now = next;
  }
}
