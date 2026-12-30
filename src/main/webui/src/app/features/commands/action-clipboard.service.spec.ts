import { Command, Commands } from '../../models/generated/backend.types';
import { ActionClipboardService } from './action-clipboard.service';
import { COMMANDS } from './command-catalog';

describe('ActionClipboardService', () => {
  const make = (type: string, more = {}) => ({ ...COMMANDS.find(c => c.type === type)!.buildEmpty(), ...more }) as unknown as Command;
  const slot = (...commands: Command[]): Commands => ({ type: 'allAtOnce', commands });
  const only = (kind: 'dial' | 'button') => make(COMMANDS.find(c => c.kinds.length === 1 && c.kinds[0] === kind)!.type);
  const controlOf = (c: Command) => (c as unknown as { control: number }).control;
  let clipboard: ActionClipboardService;
  beforeEach(() => clipboard = new ActionClipboardService());

  it('adds the copied actions after the ones there, apart from the originals', () => {
    const original = make('volume.focus-to-dial', { control: 2 });
    clipboard.copy('a', 'sequential', [original]);
    (original as unknown as { control: number }).control = 5;
    const there = only('button');
    const result = clipboard.pasteInto(slot(there), 'button', 'a');
    expect(result.type).toBe('allAtOnce');
    expect(result.commands[0]).toBe(there);
    expect(controlOf(result.commands[1])).toBe(2);
    expect(clipboard.pasteInto(slot(), 'button', 'a').commands[0]).not.toBe(result.commands[1]);
  });

  it('gives an empty slot the way the actions ran', () => {
    clipboard.copy('a', 'sequential', [only('button'), only('button')]);
    expect(clipboard.pasteInto(slot(), 'button', 'a').type).toBe('sequential');
  });

  it('pastes only what fits the slot', () => {
    clipboard.copy('a', 'allAtOnce', [only('dial'), only('button')]);
    expect(clipboard.count()).toBe(2);
    expect(clipboard.fitting('dial')).toBe(1);
    expect(clipboard.pasteInto(slot(), 'dial', 'a').commands).toEqual([only('dial')]);
  });

  it('forgets a chosen control on another device, in nested actions too', () => {
    const nested = make('volume.focus-to-dial', { control: 2 });
    clipboard.copy('a', 'allAtOnce', [nested, { ...only('button'), commands: slot(nested) } as unknown as Command]);
    const [plain, outer] = clipboard.pasteInto(slot(), 'button', 'b').commands;
    expect(controlOf(plain)).toBe(-1);
    expect(controlOf((outer as unknown as { commands: Commands }).commands.commands[0])).toBe(-1);
  });
});
