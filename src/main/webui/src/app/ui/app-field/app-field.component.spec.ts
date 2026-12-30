import { TestBed } from '@angular/core/testing';
import { AppFieldComponent } from './app-field.component';

describe('AppFieldComponent', () => {
  const items = [{ key: 'discord', label: 'Discord' }, { key: 'firefox', label: 'Firefox' }, { key: 'steam', label: 'Steam' }];

  async function open(value: string) {
    const fixture = TestBed.createComponent(AppFieldComponent);
    fixture.componentRef.setInput('items', items);
    fixture.componentRef.setInput('value', value);
    const picked: string[] = [];
    fixture.componentInstance.valueChange.subscribe(v => picked.push(v));
    await fixture.whenStable();
    const field: HTMLButtonElement = fixture.nativeElement.querySelector('.trigger');
    field.click();
    await fixture.whenStable();
    const search = document.querySelector<HTMLInputElement>('.cdk-overlay-container .q')!;
    const key = async (name: string) => { search.dispatchEvent(new KeyboardEvent('keydown', { key: name })); await fixture.whenStable(); };
    const type = async (text: string) => { search.value = text; search.dispatchEvent(new Event('input')); await fixture.whenStable(); };
    return { fixture, field, picked, key, type };
  }

  it('shows the app by its name and picks with the keyboard from the chosen one on', async () => {
    const { fixture, field, picked, key } = await open('Firefox');
    expect(field.textContent).toContain('Firefox');
    await key('ArrowDown');
    await key('Enter');
    expect(picked).toEqual(['steam']);
    expect(fixture.componentInstance.open()).toBeFalse();
    expect(field.textContent).toContain('Firefox');
  });

  it('picks the match before the typed text, and the typed text when nothing matches', async () => {
    const first = await open('');
    await first.type('disc');
    await first.key('Enter');
    expect(first.picked).toEqual(['discord']);
    first.fixture.destroy();
    const second = await open('');
    await second.type('my-game');
    await second.key('Enter');
    expect(second.picked).toEqual(['my-game']);
  });
});
