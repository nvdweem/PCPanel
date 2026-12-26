import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { banksText, controlBanks } from '../../services/banks';
import { DeviceStateService } from '../../services/device-state.service';
import { IconComponent } from '../../ui/icon/icon.component';

/** The bank a control runs now, under a control that has banks; the others are in its tooltip. */
@Component({
  selector: 'pc-bank-tag',
  standalone: true,
  imports: [IconComponent],
  template: `
    @if (banks(); as b) {
      <span class="tag" [title]="text()"><pc-icon name="layers" [size]="9"></pc-icon><span class="txt">{{ b.names[b.active] }}</span></span>
    }
  `,
  styles: [`
    :host { display: contents; }
    .tag { display: inline-flex; align-items: center; gap: 3px; max-width: 90px; font-size: 9px; font-weight: 600; color: var(--accent-text); }
    .txt { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; min-width: 0; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class BankTagComponent {
  readonly serial = input.required<string>();
  readonly index = input.required<number>();
  private readonly snap = inject(DeviceStateService).snapshotFor(this.serial);
  protected readonly banks = computed(() => controlBanks(this.snap(), this.index()));
  protected readonly text = computed(() => this.banks() ? banksText(this.banks()!) : '');
}
