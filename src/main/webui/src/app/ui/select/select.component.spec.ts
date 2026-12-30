import { TestBed } from '@angular/core/testing';
import { SelectComponent } from './select.component';

describe('SelectComponent', () => {
  function open() {
    const fixture = TestBed.createComponent(SelectComponent<string>);
    fixture.componentRef.setInput('options', ['a', 'b', 'c'].map(v => ({ value: v, label: v })));
    fixture.componentRef.setInput('value', 'b');
    const picked: string[] = [];
    fixture.componentInstance.valueChange.subscribe(v => picked.push(v));
    fixture.detectChanges();
    const trigger: HTMLElement = fixture.nativeElement.querySelector('.trigger');
    trigger.click();
    fixture.detectChanges();
    const rows = () => [...document.querySelectorAll<HTMLElement>('.pc-select-panel .opt')];
    const lit = () => rows().filter(r => r.classList.contains('active')).map(r => r.innerText.trim());
    const key = (k: string) => { trigger.dispatchEvent(new KeyboardEvent('keydown', { key: k, keyCode: { ArrowDown: 40, ArrowUp: 38 }[k] ?? 0 } as KeyboardEventInit)); fixture.detectChanges(); };
    return { fixture, rows, lit, key, picked };
  }

  it('lights only the row the pointer is on, and checks the chosen one', () => {
    const { fixture, rows, lit } = open();
    expect(lit()).toEqual([]);
    expect(rows().map(r => !!r.querySelector('.check pc-icon'))).toEqual([false, true, false]);
    rows()[0].dispatchEvent(new MouseEvent('mousemove'));
    fixture.detectChanges();
    expect(lit()).toEqual(['a']);
    document.querySelector('.pc-select-panel .opts')!.dispatchEvent(new MouseEvent('mouseleave'));
    fixture.detectChanges();
    expect(lit()).toEqual([]);
  });

  it('goes on from the chosen row with the arrows', () => {
    const { lit, key, picked } = open();
    key('ArrowDown');
    expect(lit()).toEqual(['c']);
    key('Enter');
    expect(picked).toEqual(['c']);
  });

  it('closes on Enter without a row lit', () => {
    const { fixture, key, picked } = open();
    key('Enter');
    expect(fixture.componentInstance.open()).toBe(false);
    expect(picked).toEqual([]);
  });
});
