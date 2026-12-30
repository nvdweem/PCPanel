import { Autosave, withEdits } from './autosave';

describe('Autosave', () => {
  let log: string[];
  let dirty: boolean;
  let value: string;
  let autosave: Autosave;

  function change(setting: string, to: string): void {
    autosave.edit(setting);
    value = to;
    dirty = true;
  }

  beforeEach(() => {
    jasmine.clock().install();
    log = [];
    dirty = false;
    value = '';
    autosave = new Autosave({
      dirty: () => dirty,
      save: async () => { log.push(`save ${value}`); dirty = false; return true; },
      checkpoint: () => { log.push('checkpoint'); },
    });
  });
  afterEach(() => jasmine.clock().uninstall());

  it('saves a dragged setting once it rests', () => {
    change('width', '1');
    jasmine.clock().tick(300);
    change('width', '2');
    jasmine.clock().tick(300);
    expect(log).toEqual([]);
    jasmine.clock().tick(200);
    expect(log).toEqual(['save 2']);
  });

  it('saves what is typed only when the field is left', () => {
    change('address', 'h');
    autosave.typed();
    jasmine.clock().tick(5000);
    change('address', 'host');
    autosave.typed();
    jasmine.clock().tick(5000);
    expect(log).toEqual([]);
    autosave.typingDone();
    expect(log).toEqual(['save host']);
  });

  it('keeps the steps of one setting together and starts an undo step for the next, saving the first by itself', async () => {
    change('width', '1');
    jasmine.clock().tick(500);
    await autosave.flush();
    change('width', '2');
    change('color', 'red');
    await autosave.flush();
    expect(log).toEqual(['save 1', 'save 2', 'checkpoint', 'save red']);
  });

  it('tells when saving failed and tries again', async () => {
    let works = false;
    autosave = new Autosave({ dirty: () => dirty, save: async () => { dirty = !works; return works; }, checkpoint: () => undefined });
    change('path', 'x');
    expect(await autosave.flush()).toBeFalse();
    works = true;
    expect(await autosave.flush()).toBeTrue();
  });

  it('forgets edits when the page was replaced', () => {
    change('width', '1');
    autosave.reset();
    jasmine.clock().tick(1000);
    expect(log).toEqual([]);
  });
});

describe('withEdits', () => {
  it('keeps an edit on top of what changed elsewhere', () => {
    const before = { width: 1, color: 'red', apps: ['a'] };
    expect(withEdits({ width: 1, color: 'blue', apps: ['a', 'b'] }, before, { ...before, width: 2 })).toEqual({ width: 2, color: 'blue', apps: ['a', 'b'] });
  });
});
