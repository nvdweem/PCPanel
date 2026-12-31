import { shortcutKey } from './key-combo';

describe('shortcutKey', () => {
  const key = (k: string, code: string) => shortcutKey({ key: k, code });

  it('goes by the key, not by what it types with a modifier', () => {
    expect(key('!', 'Digit1')).toBe('1');
    expect(key('€', 'KeyE')).toBe('E');
    expect(key('Dead', 'KeyN')).toBe('N');
    expect(key('?', 'Slash')).toBe('/');
  });

  it('takes a letter from the layout', () => {
    expect(key('a', 'KeyQ')).toBe('A');
    expect(key('m', 'Semicolon')).toBe('M');
  });

  it('takes named keys', () => {
    expect(key(' ', 'Space')).toBe('Space');
    expect(key('F13', 'F13')).toBe('F13');
    expect(key('ArrowLeft', 'ArrowLeft')).toBe('ArrowLeft');
  });

  it('refuses what a shortcut cannot have', () => {
    expect(key('1', 'Numpad1')).toBeUndefined();
    expect(key('AudioVolumeUp', 'AudioVolumeUp')).toBeUndefined();
  });
});
