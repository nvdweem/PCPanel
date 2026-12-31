import { TestBed } from '@angular/core/testing';
import { RunListComponent } from './run-list.component';

describe('RunListComponent', () => {
  it('shows every entry in full', () => {
    const long = `runs echo ${'a'.repeat(5000)} ; rm -rf ~`;
    const fixture = TestBed.createComponent(RunListComponent);
    fixture.componentRef.setInput('lines', [long, 'opens notepad']);
    fixture.detectChanges();

    const entries = [...fixture.nativeElement.querySelectorAll('li')].map((li: HTMLElement) => li.textContent?.trim());

    expect(entries).toEqual([long, 'opens notepad']);
  });

  function shown(lines: string[]): { read: boolean[]; list: HTMLElement; settle: () => Promise<void> } {
    const fixture = TestBed.createComponent(RunListComponent);
    document.body.appendChild(fixture.nativeElement);
    const read: boolean[] = [];
    fixture.componentInstance.read.subscribe(r => read.push(r));
    fixture.componentRef.setInput('lines', lines);
    const settle = async () => { fixture.detectChanges(); await fixture.whenStable(); fixture.detectChanges(); };
    return { read, list: fixture.nativeElement.querySelector('ul'), settle };
  }

  it('counts a list that fits as read', async () => {
    const { read, settle } = shown(['opens notepad']);
    await settle();

    expect(read).toEqual([true]);
  });

  it('counts a long list as read only once it was scrolled to its end', async () => {
    const { read, list, settle } = shown(Array.from({ length: 400 }, (_, i) => `runs step ${i}`));
    await settle();
    expect(read).toEqual([]);

    list.scrollTop = list.scrollHeight / 2;
    list.dispatchEvent(new Event('scroll'));
    expect(read).toEqual([]);

    list.scrollTop = list.scrollHeight;
    list.dispatchEvent(new Event('scroll'));
    expect(read).toEqual([true]);
  });
});
