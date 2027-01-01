import { turned } from './template-model';

describe('turned', () => {
  it('turns a rectangle around its center', () => {
    expect(turned({ x: 40, y: 20, w: 10, h: 50 }, 200, 100)).toEqual({ x: 20, y: 40, w: 50, h: 10 });
  });

  it('stays on the canvas', () => {
    expect(turned({ x: 0, y: 0, w: 10, h: 50 }, 200, 100)).toEqual({ x: 0, y: 20, w: 50, h: 10 });
    expect(turned({ x: 190, y: 0, w: 10, h: 100 }, 200, 100)).toEqual({ x: 100, y: 45, w: 100, h: 10 });
  });

  it('gives a square one a direction', () => {
    expect(turned({ x: 10, y: 10, w: 20, h: 20 }, 100, 100)).toEqual({ x: 10, y: 15, w: 20, h: 10 });
  });
});
