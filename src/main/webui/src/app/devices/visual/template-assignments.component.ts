import { ChangeDetectionStrategy, Component, computed, inject, input, output } from '@angular/core';
import { DeviceStateService } from '../../services/device-state.service';
import { DeviceCapabilitiesService } from '../../services/device-capabilities.service';
import { DeviceLayout } from '../../models/generated/backend.types';
import { AssignmentChipsService, ChipVM } from './assignment-chips.service';
import { BanksVM, banksText, controlBanks } from '../../services/banks';
import { IconComponent } from '../../ui/icon/icon.component';
import { ControlClick, ControlKind } from './control-click';
import { DeviceFunctionService, shownIn } from './device-functions';

interface RowVM { index: number; kind: ControlKind; label: string; chips: ChipVM[]; banks: BanksVM | null; }

/**
 * The actions of a template device's controls as a list beside its drawing, where a chip under every one of its many
 * small controls would not fit. Each control with actions is one row, in the drawing's reading order; hovering a row
 * marks its control in the drawing (`hover`), and clicking it opens the control.
 */
@Component({
  selector: 'pc-template-assignments',
  standalone: true,
  imports: [IconComponent],
  template: `
    <div class="list" role="list" aria-label="Actions on this device">
      @for (r of rows(); track r.index) {
        <button type="button" class="row" role="listitem" [class.hl]="r.index === highlight()"
                (mouseenter)="hover.emit(r.index)" (mouseleave)="hover.emit(null)" (focus)="hover.emit(r.index)" (blur)="hover.emit(null)"
                (click)="open(r, $event)">
          <span class="head">
            <span class="name">{{ r.label }}</span>
            @if (r.banks; as b) {
              <span class="banks" [title]="banksText(b)">
                <pc-icon name="layers" [size]="11"></pc-icon>
                @for (n of b.names; track $index) { <span class="bank" [class.on]="$index === b.active">{{ n }}</span> }
              </span>
            }
          </span>
          <span class="chips">
            @for (c of r.chips; track $index) {
              <span class="chip" [class.base]="c.baseLayer" [attr.title]="c.baseLayer ? c.label + ' · from base layer' : c.label">
                @if (c.tag) { <span class="chip-tag">{{ c.tag }}</span> }
                @if (c.icon) { <img class="chip-ico" [src]="c.icon" alt=""> }
                <span class="chip-txt">{{ c.label }}</span>
              </span>
            }
          </span>
        </button>
      } @empty {
        <div class="empty">Click a control on the device to give it actions.</div>
      }
    </div>
  `,
  styles: [`
    :host { display: block; position: relative; }
    .list { position: absolute; inset: 0; overflow: hidden auto; display: flex; flex-direction: column; gap: 4px; padding-right: 4px; }
    .row {
      display: flex; flex-direction: column; align-items: flex-start; gap: 5px; width: 100%; text-align: left; cursor: pointer;
      padding: 8px 10px; border-radius: 8px; border: 1px solid transparent; background: none; color: inherit; font: inherit;
    }
    .row:hover, .row.hl { border-color: var(--accent-border-2, var(--accent)); background: var(--accent-tint); }
    .row:focus-visible { outline: 2px solid var(--accent); outline-offset: 1px; }
    .name { font-size: 12.5px; font-weight: 600; color: var(--text-1); }
    .head { display: flex; flex-wrap: wrap; align-items: center; gap: 2px 10px; max-width: 100%; }
    .banks { display: inline-flex; flex-wrap: wrap; align-items: center; gap: 2px 7px; min-width: 0; font-size: 11px; color: var(--text-3); }
    /* The bank that runs now, whose actions the row lists. */
    .bank.on { color: var(--accent-text); font-weight: 600; }
    .chips { display: flex; flex-wrap: wrap; gap: 4px; max-width: 100%; }
    .chip {
      display: inline-flex; align-items: center; gap: 4px; max-width: 100%; min-width: 0; box-sizing: border-box;
      font-family: var(--font-ui); font-size: 11px; color: var(--text-soft); background: var(--raised);
      border: 1px solid var(--raised-line); padding: 2px 8px; border-radius: var(--r-pill);
    }
    .chip.base { border-style: dashed; border-color: var(--line-2); background: transparent; opacity: 0.8; }
    .chip.base .chip-txt { font-style: italic; color: var(--text-3); }
    .chip-tag { font-family: var(--font-mono); font-size: 9px; font-weight: 600; letter-spacing: 0.03em; color: var(--accent); flex: none; }
    .chip-ico { width: 13px; height: 13px; border-radius: 3px; object-fit: contain; flex: none; }
    .chip-txt { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .empty { font-size: 12.5px; color: var(--text-3); padding: 8px 10px; line-height: 1.5; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TemplateAssignmentsComponent {
  private readonly state = inject(DeviceStateService);
  private readonly capsService = inject(DeviceCapabilitiesService);
  private readonly chips = inject(AssignmentChipsService);

  readonly serial = input.required<string>();
  /** The control marked in the drawing, whose row is marked too. */
  readonly highlight = input<number | null>(null);
  readonly hover = output<number | null>();
  readonly controlClick = output<ControlClick>();

  private readonly snap = this.state.snapshotFor(this.serial);
  private readonly caps = this.capsService.forSerial(this.serial);
  private readonly layout = computed(() => this.caps.descriptor()?.layout ?? null);
  /** The function the drawing shows: the list shows the same controls (Master fader in place of Fader). */
  private readonly shown = inject(DeviceFunctionService).shownFor(this.serial);

  readonly rows = computed<RowVM[]>(() => {
    const layout = this.layout();
    const s = this.snap();
    if (!layout) return [];
    const shown = this.shown();
    return readingOrder(layout.items.filter(it => shownIn(it, shown))).flatMap(it => {
      const kind = actionKind(it.kind);
      if (!kind) return [];
      const chips = this.chips.controlChips(s, it.index, kind === 'button');
      const banks = controlBanks(s, it.index);
      return chips.length || banks ? [{ index: it.index, kind, label: it.label, chips, banks }] : [];
    });
  });

  protected readonly banksText = banksText;

  open(r: RowVM, event: Event): void {
    this.controlClick.emit({ kind: r.kind, index: r.index, contextClicked: false, event });
  }
}

/** The kind of control page a layout item opens, when it can have actions. */
function actionKind(kind: string): ControlKind | null {
  switch (kind) {
    case 'fader': return 'slider';
    case 'knob': case 'encoder': case 'wheel': return 'dial';
    case 'button': case 'touch': case 'pad': return 'button';
    default: return null;
  }
}

/**
 * The items as the drawing reads: rows from top to bottom, each from left to right. Rows line up on their bottom edges, so
 * a tall control (a fader) comes after the rows beside it, with the row it ends in. An item joins a row when its bottom
 * lies within half the smaller of its own and the row's shortest height of the row's bottom.
 */
export function readingOrder<T extends DeviceLayout['items'][number]>(items: readonly T[]): T[] {
  const bottom = (it: T) => it.y + it.h;
  const sorted = [...items].sort((a, b) => bottom(a) - bottom(b) || a.x - b.x);
  const rows: { bottom: number; shortest: number; items: T[] }[] = [];
  for (const it of sorted) {
    const row = rows.at(-1);
    if (row && bottom(it) - row.bottom <= Math.min(row.shortest, it.h) / 2) {
      row.items.push(it);
      row.shortest = Math.min(row.shortest, it.h);
    } else {
      rows.push({ bottom: bottom(it), shortest: it.h, items: [it] });
    }
  }
  return rows.flatMap(r => r.items.sort((a, b) => a.x - b.x));
}
