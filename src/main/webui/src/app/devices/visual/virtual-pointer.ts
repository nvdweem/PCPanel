/** How far the mouse goes for a knob's whole range, in pixels on the screen. */
export const KNOB_TRAVEL = 160;
/** How far the mouse goes for one step of an encoder or wheel. */
export const STEP_TRAVEL = 8;
/** One notch of the scroll wheel on a fader or knob: 2 % of 255. */
export const SCROLL_STEP = 5;
/** Moving less than this is still a click. */
export const CLICK_SLOP = 4;
/** The scroll distance of a notch; a touchpad sends many smaller ones, which add up to it. */
const NOTCH = 40;
/** What a browser reports for one notch of a mouse wheel; quick notches come as one event. */
const WHEEL_NOTCH = 120;

export interface Drag { x: number; y: number }

/** How far `drag` goes upwards along a control turned `rotation` degrees clockwise. */
export function along(drag: Drag, rotation: number): number {
  const r = rotation * Math.PI / 180;
  return drag.x * Math.sin(r) - drag.y * Math.cos(r);
}

/** Where a control that stood at `start` (0–255) stands after `drag`; `travel` pixels are its whole range. */
export function dragValue(start: number, drag: Drag, travel: number, rotation = 0): number {
  return Math.max(0, Math.min(255, Math.round(start + along(drag, rotation) / Math.max(travel, 1) * 255)));
}

/** The steps an encoder or wheel has turned after `drag`: upwards or to the right is up. */
export function dragSteps(drag: Drag): number {
  return Math.trunc((drag.x - drag.y) / STEP_TRAVEL) + 0;
}

/** How many times larger than laid out a `w` × `h` box, turned `rotation` degrees, is on the screen, by its bounding box's width. */
export function shownScale(boundingWidth: number, w: number, h: number, rotation: number): number {
  const r = rotation * Math.PI / 180;
  return boundingWidth / Math.max(Math.abs(w * Math.cos(r)) + Math.abs(h * Math.sin(r)), 0.01);
}

/** Turns scroll events into notches, up positive. */
export class Notches {
  private rest = 0;

  of(event: Pick<WheelEvent, 'deltaY' | 'deltaMode'>): number {
    const pixels = -event.deltaY * (event.deltaMode === 0 ? 1 : NOTCH);
    if (Math.abs(pixels) >= NOTCH) {
      this.rest = 0;
      return Math.sign(pixels) * Math.max(1, Math.round(Math.abs(pixels) / WHEEL_NOTCH));
    }
    this.rest = Math.sign(this.rest) === -Math.sign(pixels) ? pixels : this.rest + pixels;
    if (Math.abs(this.rest) < NOTCH) return 0;
    const notch = Math.sign(this.rest);
    this.rest = 0;
    return notch;
  }
}
