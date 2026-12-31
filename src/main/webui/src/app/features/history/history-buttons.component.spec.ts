import { historyKey } from './history-buttons.component';

describe('historyKey', () => {
  const added: HTMLElement[] = [];
  const add = (tag: string, props: object = {}) => {
    const el = Object.assign(document.createElement(tag), props);
    document.body.append(el);
    added.push(el);
    return el;
  };
  afterEach(() => added.splice(0).forEach(el => el.remove()));

  const press = (key: string, on: HTMLElement = document.body, held: KeyboardEventInit = {}) => {
    let step: string | null = null;
    const listen = (e: Event) => step = historyKey(e as KeyboardEvent);
    window.addEventListener('keydown', listen);
    on.dispatchEvent(new KeyboardEvent('keydown', { key, ctrlKey: true, bubbles: true, ...held }));
    window.removeEventListener('keydown', listen);
    return step as string | null;
  };

  it('undoes and redoes on the page', () => {
    expect(press('z')).toBe('undo');
    expect(press('Z', document.body, { shiftKey: true })).toBe('redo');
    expect(press('y')).toBe('redo');
    expect(press('z', document.body, { ctrlKey: false, metaKey: true })).toBe('undo');
    expect(press('z', add('input', { type: 'range' }))).toBe('undo');
  });

  it('ignores other keys and a held one', () => {
    expect(press('z', document.body, { ctrlKey: false })).toBeNull();
    expect(press('a')).toBeNull();
    expect(press('z', document.body, { altKey: true })).toBeNull();
    expect(press('z', document.body, { repeat: true })).toBeNull();
  });

  it('leaves text fields their own undo', () => {
    expect(press('z', add('input'))).toBeNull();
    expect(press('z', add('textarea'))).toBeNull();
  });

  it('does nothing while a list or popup is open', () => {
    add('div', { className: 'cdk-overlay-backdrop' });
    expect(press('z')).toBeNull();
  });
});
