import { Args, ArgSpec, conditionOf, LEVEL_ROWS, readCondition, readValue, runsOverLines, SHOW_ROWS, startOf, valueOf, WHEN_ROWS } from './value-rows';

const chosen = (specs: ArgSpec[]): Args => Object.fromEntries(specs.map((s, i) => [s.id, s.number ? String(i + 3) : `it's ${i}`]));

describe('conditions of the list', () => {
  for (const row of WHEN_ROWS.filter(r => !r.trigger && r.form.kind !== 'own')) {
    it(`reads back ${row.key} as it was chosen`, () => {
      const start = startOf(row);
      const value = row.form.kind === 'oneOf' || row.form.kind === 'compare' ? (row.form.kind === 'oneOf' && row.form.from === 'deck-states' ? '2' : 'Evening') : start.value;
      const states = row.form.kind === 'state' ? row.form.states.map((_, i) => i) : [undefined];
      for (const state of states) {
        const written = conditionOf({ ...start, state, args: chosen(row.args), value });
        const read = readCondition(written);
        expect(read && conditionOf(read)).withContext(written).toBe(written);
        expect(read?.args).withContext(written).toEqual(chosen(row.args));
      }
    });

    it(`keeps ${row.key} while it is being filled in`, () => {
      const written = conditionOf(startOf(row));
      const read = readCondition(written);
      expect(read && conditionOf(read)).withContext(written).toBe(written);
    });
  }

  it('leaves anything else to the text', () => {
    expect(readCondition('muted && obs.streaming')).toBeNull();
    expect(readCondition('')).toBeNull();
  });
});

describe('values of the list', () => {
  for (const [name, rows] of [['text', SHOW_ROWS], ['level', LEVEL_ROWS]] as const) {
    it(`reads back every ${name}`, () => {
      for (const row of rows) {
        const args = chosen(row.args);
        const read = readValue(valueOf(row, args), rows);
        expect(read && valueOf(read.row, read.args)).withContext(row.key).toBe(valueOf(row, args));
      }
    });
  }

  it('knows an if that runs over lines', () => {
    expect(runsOverLines('{{#if muted}}a\nb{{/if}}')).toBeTrue();
    expect(runsOverLines('{{#if muted}}a{{/if}}\nb')).toBeFalse();
  });
});

describe('a condition about several apps', () => {
  const row = WHEN_ROWS.find(r => r.key === 'apps.running')!;
  const both = { app: "slack\nit's" };
  for (const [choice, text] of [
    [{ any: false }, "apps.running.get('slack') && apps.running.get('it\\'s')"],
    [{ any: true }, "apps.running.get('slack') || apps.running.get('it\\'s')"],
    [{ not: true, any: false }, "!apps.running.get('slack') && !apps.running.get('it\\'s')"],
    [{ not: true, any: true }, "!apps.running.get('slack') || !apps.running.get('it\\'s')"],
  ] as const) {
    it(`is read back: ${text}`, () => {
      expect(conditionOf({ ...startOf(row), ...choice, args: both })).toBe(text);
      const read = readCondition(text);
      expect(read?.args).toEqual(both);
      expect(read && conditionOf(read)).toBe(text);
    });
  }

  it('stays text when the parts differ', () => {
    expect(readCondition("apps.running.get('a') && !apps.running.get('b')")).toBeNull();
    expect(readCondition("apps.running.get('a') && apps.running.get('b') || apps.running.get('c')")).toBeNull();
    expect(readCondition('obs.streaming && obs.recording')).toBeNull();
  });
});
