/**
 * What a page saved that has yet to come back over the socket, oldest first: when saves follow each other quickly, one
 * comes back after the next went out.
 */
export class SentValues<T> {
  private values: (T | undefined)[] = [];

  /** Notes a save; one that leaves what is {@code stored} as it is doesn't come back as a change. */
  add(value: T | undefined, stored?: T): void {
    if (sameValue(value, this.values.length ? this.values.at(-1) : stored)) return;
    this.values.push(clone(value));
  }

  /** Whether {@code value} is one of these saves; it and those before it are then done with. */
  cameBack(value: T | undefined): boolean {
    const at = this.values.findIndex(v => sameValue(v, value));
    this.values = this.values.slice(at + 1);
    return at >= 0;
  }

  clear(): void { this.values = []; }
}

/**
 * Whether two saved values are the same, as the backend round-trips them: key order aside, and a missing or null entry,
 * an empty text and false the same as none.
 */
export function sameValue(a: unknown, b: unknown): boolean {
  return JSON.stringify(canonical(a)) === JSON.stringify(canonical(b));
}

function canonical(v: unknown): unknown {
  if (v === null || v === undefined || v === '' || v === false) return undefined;
  if (Array.isArray(v)) return v.map(canonical);
  if (typeof v !== 'object') return v;
  const out: Record<string, unknown> = {};
  for (const key of Object.keys(v as object).sort()) {
    const value = canonical((v as Record<string, unknown>)[key]);
    if (value !== undefined) out[key] = value;
  }
  return out;
}

function clone<T>(v: T | undefined): T | undefined {
  return v === undefined ? undefined : JSON.parse(JSON.stringify(v));
}
