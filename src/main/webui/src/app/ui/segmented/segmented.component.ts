import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { IconComponent, IconName } from '../icon/icon.component';

export interface SegmentOption<T = string> { value: T; label: string; icon?: IconName; disabled?: boolean; }

/**
 * Inset segmented control (e.g. Basic/Advanced, Log/Linear, Horizontal/Vertical). The `switch` variant fills its row
 * with equal halves, larger, and tints the chosen one amber: a page-level view switch.
 */
@Component({
  selector: 'pc-segmented',
  standalone: true,
  imports: [IconComponent],
  template: `
    <div class="seg" role="tablist" [class.disabled]="disabled()" [class.switch]="variant() === 'switch'">
      @for (opt of options(); track opt.value) {
        <button type="button" role="tab" class="seg-item" [class.active]="opt.value === value()"
                [disabled]="disabled() || opt.disabled" [attr.aria-selected]="opt.value === value()" (click)="select(opt)"
                (mouseenter)="pointed.emit(opt.value)" (mouseleave)="pointed.emit(null)"
                (focus)="pointed.emit(opt.value)" (blur)="pointed.emit(null)">
          @if (opt.icon) {
            <pc-icon [name]="opt.icon" [size]="variant() === 'switch' ? 16 : 13" [strokeWidth]="2"></pc-icon>
          }
          {{ opt.label }}
        </button>
      }
    </div>
  `,
  styles: [`
    .seg {
      display: inline-flex; background: var(--input); border: 1px solid var(--line);
      border-radius: var(--r-md); padding: 3px; gap: 2px;
    }
    .seg-item {
      display: inline-flex; align-items: center; justify-content: center; gap: 6px;
      border: none; background: transparent; color: var(--text-2);
      font-size: 11.5px; padding: 5px 11px; border-radius: var(--r-sm); cursor: pointer;
      font-family: var(--font-ui); transition: background .12s, color .12s; white-space: nowrap;
    }
    .seg-item:hover:not(:disabled) { color: var(--text-1); }
    .seg-item.active { background: var(--line); color: var(--text-1); }
    .seg:not(.disabled) .seg-item:disabled { opacity: .4; cursor: default; }
    .seg.disabled { opacity: .5; pointer-events: none; }
    .seg.switch { display: flex; width: 100%; height: 38px; box-sizing: border-box; }
    .seg.switch .seg-item { flex: 1; gap: 8px; height: 30px; padding: 0 18px; font-size: 14px; font-weight: 600; }
    .seg.switch .seg-item:hover:not(:disabled):not(.active) { background: rgba(255,255,255,0.04); }
    .seg.switch .seg-item.active {
      background: var(--accent-tint); color: var(--accent-text); box-shadow: inset 0 0 0 1px rgba(255,176,32,0.45);
    }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SegmentedComponent<T = string> {
  readonly options = input.required<SegmentOption<T>[]>();
  /** The chosen value. A click is only emitted, so the control always shows what the page holds. */
  readonly value = input<T>();
  readonly valueChange = output<T>();
  /** The option under the pointer or with keyboard focus, null when it leaves. */
  readonly pointed = output<T | null>();
  readonly disabled = input<boolean>(false);
  readonly variant = input<'inset' | 'switch'>('inset');

  select(opt: SegmentOption<T>): void {
    if (this.disabled() || opt.disabled) return;
    this.valueChange.emit(opt.value);
  }
}
