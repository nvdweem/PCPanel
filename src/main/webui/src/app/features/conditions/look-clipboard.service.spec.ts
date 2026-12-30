import { CopiedLook, NotificationAlert } from '../../models/generated/backend.types';
import { PastePlace, pastedLook } from './look-clipboard.service';

const line = (part: Partial<NotificationAlert>): NotificationAlert =>
  ({ id: 'old', trigger: 'CONDITION', color: '#00FF00', effect: 'PULSE', blink: false, disabled: false, stopAfterSeconds: 0, ...part });
const LOOK: CopiedLook = {
  kind: 'color', lines: [line({ condition: 'media.playing' }), line({ trigger: 'NOTIFICATION', app: 'slack' }), line({ trigger: 'MUTED', color: '#123456' })],
  knob: { mode: 'STATIC', color1: '#FFFFFF', color2: '#000000' },
};
const place = (part: Partial<PastePlace>): PastePlace => ({ kind: 'color', own: true, notificationsOnly: false, hasMuted: true, ...part });

describe('pasting what a control shows', () => {
  it('gives the same kind of control everything, as lines of their own', () => {
    const p = pastedLook(LOOK, place({}));
    expect(p.lines.map(a => a.color)).toEqual(['#00FF00', '#00FF00']);
    expect(p.lines.every(a => a.id && a.id !== 'old')).toBeTrue();
    expect(p.lines[0].id).not.toBe(p.lines[1].id);
    expect(p.muted?.color).toBe('#123456');
    expect(p.color?.knob?.color1).toBe('#FFFFFF');
  });

  it('keeps only what a line is about on another kind', () => {
    const p = pastedLook(LOOK, place({ kind: 'onoff' }));
    expect(p.lines[0].condition).toBe('media.playing');
    expect(p.lines.map(a => a.effect)).toEqual(['STEADY', 'BLINK']);
    expect(p.color).toBeUndefined();
    expect(p.muted).toBeUndefined();
  });

  it('leaves the profile out of the lines of every profile', () => {
    const p = pastedLook(LOOK, place({ own: false }));
    expect(p.lines.length).toBe(2);
    expect(p.color).toBeUndefined();
    expect(p.muted).toBeUndefined();
  });

  it('takes notifications only over a light for the whole panel', () => {
    const p = pastedLook(LOOK, place({ notificationsOnly: true }));
    expect(p.lines.map(a => a.trigger)).toEqual(['NOTIFICATION']);
    expect(p.color).toBeUndefined();
  });
});
