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
});
