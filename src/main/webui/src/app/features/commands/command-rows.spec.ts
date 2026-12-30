import { COMMAND_ROWS, searchRows } from './command-rows';

const found = (query: string) => searchRows(COMMAND_ROWS.button, query).map(r => r.name);

describe('searching the list of actions', () => {
  it('finds a row by another word for the same, at every letter of it', () => {
    for (const typed of ['app', 'appl', 'appli', 'application', 'applications']) {
      expect(found(typed)).withContext(typed).toContain('End program');
      expect(found(typed)).withContext(typed).toContain('App mute');
    }
    expect(found('silence')).toContain('App mute');
  });

  it('finds a row by a word with a slip or another ending', () => {
    expect(found('aplication')).toContain('End program');
    expect(found('porgram')).toContain('End program');
    expect(found('keystorke')).toContain('Keystroke');
    expect(found('muted')).toContain('App mute');
  });

  it('keeps to what was typed while something has it', () => {
    expect(found('end program')[0]).toBe('End program');
    expect(found('next track')).toEqual(['Next track']);
    expect(found('xqzvw')).toEqual([]);
  });
});
