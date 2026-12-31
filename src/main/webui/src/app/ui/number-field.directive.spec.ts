import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { NumberFieldDirective } from './number-field.directive';

@Component({
  imports: [NumberFieldDirective],
  template: `<input type="number" min="40" max="200" [pcNumber]="value()" (pcNumberChange)="changed($event)" [pcNumberOptional]="optional()" (pcNumberCleared)="value.set(null)">`,
})
class HostComponent {
  readonly value = signal<number | null>(100);
  readonly optional = signal(false);
  readonly got: number[] = [];
  changed(n: number): void { this.got.push(n); this.value.set(n); }
}

describe('A number field', () => {
  let fixture: ComponentFixture<HostComponent>;
  let field: HTMLInputElement;

  beforeEach(() => {
    fixture = TestBed.createComponent(HostComponent);
    fixture.detectChanges();
    field = fixture.nativeElement.querySelector('input');
  });

  function type(text: string): void {
    field.value = text;
    field.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  function leave(): void {
    field.dispatchEvent(new Event('change'));
    field.dispatchEvent(new Event('blur'));
    fixture.detectChanges();
  }

  it('lets a number be typed whose first digit is too small', () => {
    type('');
    type('7');
    expect(field.value).toBe('7');
    type('70');
    leave();
    expect(field.value).toBe('70');
    expect(fixture.componentInstance.got).toEqual([70]);
  });

  it('leaves what is typed alone when the value changes meanwhile', () => {
    type('7');
    fixture.componentInstance.value.set(55);
    fixture.detectChanges();
    expect(field.value).toBe('7');
  });

  it('takes the nearest number that fits once it is left', () => {
    type('7');
    leave();
    expect(field.value).toBe('40');
    type('400');
    leave();
    expect(field.value).toBe('200');
    expect(fixture.componentInstance.got).toEqual([40, 200]);
  });

  it('gets its value back when it is left empty', () => {
    type('');
    leave();
    expect(field.value).toBe('100');
    expect(fixture.componentInstance.got).toEqual([]);
  });

  it('stays empty when it may be', () => {
    fixture.componentInstance.optional.set(true);
    type('');
    leave();
    expect(field.value).toBe('');
    expect(fixture.componentInstance.value()).toBeNull();
  });

  it('follows its value', () => {
    fixture.componentInstance.value.set(55);
    fixture.detectChanges();
    expect(field.value).toBe('55');
  });
});
