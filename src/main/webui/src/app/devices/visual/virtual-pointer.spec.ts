import { dragSteps, dragValue, Notches, shownScale } from './virtual-pointer';

describe('virtual-pointer', () => {
  it('moves a fader by what the mouse moved, from where it stood', () => {
    expect(dragValue(100, { x: 40, y: 0 }, 200)).toBe(100);
    expect(dragValue(0, { x: 0, y: -200 }, 200)).toBe(255);
    expect(dragValue(128, { x: 0, y: 500 }, 200)).toBe(0);
  });

  it('follows a fader that lies on its side', () => {
    expect(dragValue(0, { x: 100, y: 0 }, 200, 90)).toBe(128); // its top points right
    expect(dragValue(255, { x: 100, y: 0 }, 200, -90)).toBe(128); // its top points left
  });

  it('tells how large a turned control is on the screen', () => {
    expect(shownScale(20, 10, 100, 0)).toBeCloseTo(2);
    expect(shownScale(200, 10, 100, 90)).toBeCloseTo(2);
  });

  it('turns an encoder a step per 8 pixels', () => {
    expect(dragSteps({ x: 0, y: -7 })).toBe(0);
    expect(dragSteps({ x: 0, y: -17 })).toBe(2);
    expect(dragSteps({ x: -8, y: 0 })).toBe(-1);
  });

  it('counts a mouse wheel per notch and adds up a touchpad', () => {
    const notches = new Notches();
    expect(notches.of({ deltaY: -100, deltaMode: 0 })).toBe(1);
    expect(notches.of({ deltaY: 3, deltaMode: 1 })).toBe(-1);
    expect(notches.of({ deltaY: -360, deltaMode: 0 })).toBe(3); // three quick notches in one event
    const small = Array.from({ length: 8 }, () => notches.of({ deltaY: -10, deltaMode: 0 }));
    expect(small.filter(n => n === 1).length).toBe(2);
  });
});
