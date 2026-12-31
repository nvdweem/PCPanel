import { Directive, ElementRef, booleanAttribute, effect, inject, input, output, untracked } from '@angular/core';

/**
 * The value of an `<input type="number">`, which leaves alone what is being typed: a number outside `min` and `max`, such
 * as the 7 of 70 with a minimum of 40, and an empty field count only once the field is left. It then becomes the nearest
 * number that fits, and an empty field gets its value back, unless it is `pcNumberOptional`.
 */
@Directive({
  selector: 'input[type=number][pcNumber]',
  standalone: true,
  host: { '(input)': 'typed()', '(change)': 'left()', '(blur)': 'left()' },
})
export class NumberFieldDirective {
  readonly pcNumber = input.required<number | null | undefined>();
  readonly pcNumberOptional = input(false, { transform: booleanAttribute });
  readonly pcNumberChange = output<number>();
  /** An optional field was left empty. */
  readonly pcNumberCleared = output<void>();

  private readonly el = inject<ElementRef<HTMLInputElement>>(ElementRef).nativeElement;
  private typing = false;
  /** What was typed last that counted. */
  private sent: number | null = null;

  constructor() {
    effect(() => {
      this.pcNumber();
      if (!this.typing) this.show();
    });
  }

  typed(): void {
    this.typing = true;
    const n = this.number();
    if (n !== null && n === this.fitting(n)) this.send(n);
  }

  left(): void {
    if (!this.typing) return;
    this.typing = false;
    const n = this.number();
    if (n !== null) {
      const fits = this.fitting(n);
      if (fits !== this.sent) {
        this.el.value = String(fits);
        this.send(fits);
        this.sent = null;
        return;
      }
    } else if (this.pcNumberOptional() && !this.el.validity.badInput) {
      this.pcNumberCleared.emit();
      this.sent = null;
      return;
    }
    this.sent = null;
    this.show();
  }

  private send(n: number): void {
    this.sent = n;
    this.pcNumberChange.emit(n);
  }

  private show(): void {
    this.el.value = String(untracked(this.pcNumber) ?? '');
  }

  /** Null while there is no number in the field. */
  private number(): number | null {
    return this.el.value === '' ? null : this.el.valueAsNumber;
  }

  private fitting(n: number): number {
    const { min, max } = this.el;
    if (min !== '' && n < +min) return +min;
    return max !== '' && n > +max ? +max : n;
  }
}
