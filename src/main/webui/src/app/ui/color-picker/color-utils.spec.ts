import { parseHex, rgbToHex } from './color-utils';

describe('parseHex', () => {
  it('reads hex colors, with and without alpha', () => {
    expect(parseHex('#ffc47680').rgb).toEqual({ r: 255, g: 196, b: 118 });
    expect(parseHex('#ffc47680').a).toBeCloseTo(0.5, 2);
    expect(parseHex('fff')).toEqual({ rgb: { r: 255, g: 255, b: 255 }, a: 1 });
  });

  it('reads rgb and rgba, as saved colors are written', () => {
    expect(parseHex('rgb(0, 148, 197)')).toEqual({ rgb: { r: 0, g: 148, b: 197 }, a: 1 });
    expect(parseHex('rgba(21, 23, 28, 0.94)')).toEqual({ rgb: { r: 21, g: 23, b: 28 }, a: 0.94 });
    expect(rgbToHex(parseHex('rgba(255, 255, 255, 0.5)').rgb, 0.5)).toBe('#ffffff80');
  });
});
