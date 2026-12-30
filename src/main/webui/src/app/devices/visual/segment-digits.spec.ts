import { digitPaths } from './segment-digits';

const bars = (path: string) => (path.match(/M/g) ?? []).length;

describe('digitPaths', () => {
  it('lights the segments of each digit', () => {
    const one = digitPaths([0x06]);
    expect(bars(one.lit)).toBe(2);
    expect(bars(one.unlit)).toBe(5);
  });

  it('lights the decimal point with its digit', () => {
    expect(bars(digitPaths([0x86]).lit)).toBe(3);
  });
});
