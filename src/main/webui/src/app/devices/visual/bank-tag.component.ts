import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { banksText, controlBanks } from '../../services/banks';
import { DeviceStateService } from '../../services/device-state.service';
import { IconComponent } from '../../ui/icon/icon.component';

/** The bank a control with banks runs now and how many more it has, on one line; its tooltip names them all. */
@Component({
  selector: 'pc-bank-tag',
  standalone: true,
  imports: [IconComponent],
  template: `
    @if (banks(); as b) {
      <span class="tag" [class.instead]="!!b.insteadOf" [style.font-size.px]="size()" [title]="text()"><pc-icon name="layers" [size]="size()"></pc-icon><span class="txt">{{ b.names[b.active] }}</span>@if (b.names.length > 1) {<span class="more">+{{ b.names.length - 1 }}</span>}</span>
    }
  `,
  styles: [`
    :host { display: contents; }
    .tag { display: inline-flex; align-items: center; gap: 3px; max-width: var(--bank-tag-width, 90px); min-width: 0; font-weight: 600; color: var(--accent-text); }
    /* It runs its first bank because it lacks the active one. */
    .tag.instead { color: var(--text-3); font-weight: 400; }
    .more { flex: none; font-weight: 400; color: var(--text-3); }
    .txt { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; min-width: 0; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class BankTagComponent {
  readonly serial = input.required<string>();
  readonly index = input.required<number>();
  readonly size = input<number>(9);
  private readonly snap = inject(DeviceStateService).snapshotFor(this.serial);
  protected readonly banks = computed(() => controlBanks(this.snap(), this.index()));
  protected readonly text = computed(() => this.banks() ? banksText(this.banks()!) : '');
}
