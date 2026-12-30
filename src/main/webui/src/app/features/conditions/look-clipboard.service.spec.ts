import { CopiedLook, NotificationAlert } from '../../models/generated/backend.types';
import { PastePlace, pastedLines } from './look-clipboard.service';

const line = (part: Partial<NotificationAlert>): NotificationAlert =>
  ({ id: 'old', trigger: 'CONDITION', color: '#00FF00', effect: 'PULSE', blink: false, disabled: false, stopAfterSeconds: 0, ...part });
const LOOK: CopiedLook = {
  kind: 'color', lines: [line({ condition: 'media.playing' }), line({ trigger: 'NOTIFICATION', app: 'slack' }), line({ trigger: 'MUTED', source: 'app:spotify', color: '#123456' })],
};
const place = (part: Partial<PastePlace>): PastePlace => ({ kind: 'color', own: true, notificationsOnly: false, ...part });

describe('pasting conditions and notifications', () => {
  it('gives the same kind of control every line, as one of its own', () => {
    const lines = pastedLines(LOOK, place({}));
    expect(lines.map(a => a.color)).toEqual(['#00FF00', '#00FF00', '#123456']);
    expect(lines.every(a => a.id && a.id !== 'old')).toBeTrue();
    expect(new Set(lines.map(a => a.id)).size).toBe(3);
  });

  it('keeps only what a line is about on another kind', () => {
    const lines = pastedLines(LOOK, place({ kind: 'onoff' }));
    expect(lines.map(a => a.condition ?? a.app)).toEqual(['media.playing', 'slack']);
    expect(lines.map(a => a.effect)).toEqual(['STEADY', 'BLINK']);
  });

  it('leaves what only a profile has out of the lines of every profile', () => {
    expect(pastedLines(LOOK, place({ own: false })).map(a => a.trigger)).toEqual(['CONDITION', 'NOTIFICATION']);
  });

  it('takes notifications only over a light for the whole panel', () => {
    expect(pastedLines(LOOK, place({ notificationsOnly: true })).map(a => a.trigger)).toEqual(['NOTIFICATION']);
  });
});
