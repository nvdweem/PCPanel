import { TestBed } from '@angular/core/testing';
import { KeyRecorderComponent } from './key-recorder.component';

describe('KeyRecorderComponent', () => {
  function create(shortcut: boolean) {
    TestBed.configureTestingModule({ imports: [KeyRecorderComponent] });
    const fixture = TestBed.createComponent(KeyRecorderComponent);
    fixture.componentRef.setInput('shortcut', shortcut);
    fixture.detectChanges();
    fixture.componentInstance.start();
    return fixture.componentInstance;
  }
  const key = (kind: string, k: string, held: KeyboardEventInit = {}) => new KeyboardEvent(kind, { key: k, ...held });

  it('records modifiers let go without another key', () => {
    const recorder = create(true);
    recorder.onKey(key('keydown', 'Control', { ctrlKey: true }));
    recorder.onKey(key('keydown', 'Meta', { ctrlKey: true, metaKey: true }));
    recorder.onKey(key('keydown', 'Alt', { ctrlKey: true, metaKey: true, altKey: true }));
    expect(recorder.recording()).toBeTrue();
    recorder.onKeyUp(key('keyup', 'Alt', { ctrlKey: true, metaKey: true }));
    expect(recorder.value()).toBe('Ctrl+Alt+Win');
    expect(recorder.recording()).toBeFalse();
  });

  it('waits for more after one modifier, or a key no shortcut can have', () => {
    const recorder = create(true);
    recorder.onKey(key('keydown', 'Control', { ctrlKey: true }));
    recorder.onKeyUp(key('keyup', 'Control'));
    recorder.onKey(key('keydown', 'Control', { ctrlKey: true }));
    recorder.onKey(key('keydown', 'Alt', { ctrlKey: true, altKey: true }));
    recorder.onKey(key('keydown', 'AudioVolumeUp', { ctrlKey: true, altKey: true }));
    recorder.onKeyUp(key('keyup', 'Alt', { ctrlKey: true }));
    expect(recorder.recording()).toBeTrue();
    expect(recorder.value()).toBe('');
  });

  it('leaves modifiers alone where keys to press are recorded', () => {
    const recorder = create(false);
    recorder.onKey(key('keydown', 'Alt', { ctrlKey: true, altKey: true }));
    recorder.onKeyUp(key('keyup', 'Alt', { ctrlKey: true }));
    expect(recorder.recording()).toBeTrue();
  });
});
