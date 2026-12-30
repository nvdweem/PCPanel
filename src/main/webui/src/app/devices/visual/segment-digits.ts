/** A digit's width in the drawing's units, its decimal point included, and its height. */
export const DIGIT_WIDTH = 72;
export const DIGIT_HEIGHT = 100;

/** The bars of a 7-segment digit as [x, y, across], bit 0 (a, the top one) to bit 6 (g, the middle one). */
const BARS: [number, number, boolean][] = [[12, 8, true], [54, 12, false], [54, 52, false], [12, 88, true], [8, 52, false], [8, 12, false], [12, 48, true]];

function bar([x, y, across]: [number, number, boolean], left: number): string {
  // a bar 36 long and 8 thick, pointed at both ends
  return across
    ? `M${left + x + 4} ${y}h32l4 4l-4 4h-32l-4 -4z`
    : `M${left + x} ${y + 4}l4 -4l4 4v28l-4 4l-4 -4z`;
}

/** The SVG paths of the lit and the unlit segments of a row of digits, each in a cell `cell` wide; bit 7 of a digit is its decimal point, and bit 8 a colon in its place. */
export function digitPaths(digits: readonly number[], cell = DIGIT_WIDTH): { lit: string; unlit: string } {
  let lit = '';
  let unlit = '';
  digits.forEach((digit, i) => {
    const left = i * cell + (cell - DIGIT_WIDTH) / 2;
    if (digit & 0x100) {
      lit += `M${left + 32} 28h8v8h-8zM${left + 32} 64h8v8h-8z`;
      return;
    }
    BARS.forEach((b, bit) => {
      if (digit & (1 << bit)) lit += bar(b, left);
      else unlit += bar(b, left);
    });
    if (digit & 0x80) lit += `M${left + 64} 88h8v8h-8z`;
  });
  return { lit, unlit };
}
