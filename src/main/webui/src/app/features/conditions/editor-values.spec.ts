import { editorGroups, findValues } from './editor-values';

const groups = editorGroups(true, false, [{ name: 'round', insert: 'round(0)', description: 'Rounded to so many digits' }], () => true, false);
const found = (query: string) => findValues(groups, query).map(v => v.insert);

describe('searching in Insert value', () => {
  it('finds a value by the words of its name, in any order', () => {
    expect(found('default output vol')[0]).toBe('audio.defaultOutput.volume');
    expect(found('volume default output')).toContain('audio.defaultOutput.volume');
  });

  it('finds one by what is written', () => {
    expect(found('defaultInput')).toContain('audio.defaultInput.name');
  });

  it('finds what still needs choosing, joining words and functions', () => {
    expect(findValues(groups, 'app you choose').some(v => !!v.row?.args.length)).toBe(true);
    expect(found('or')).toContain('||');
    expect(found('round')).toContain('round(0)');
  });

  it('finds the parts of the time', () => {
    expect(found('time')).toEqual(jasmine.arrayContaining(['time.clock', 'time.clockWithSeconds', 'time.hour', 'time.second', "time.pattern.get('HH:mm:ss')"]));
  });

  it('finds nothing without words or a match', () => {
    expect(found(' ')).toEqual([]);
    expect(found('zzqqxx')).toEqual([]);
  });
});
