import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { DeviceService } from '../../services/device.service';
import { SegmentedComponent, SegmentOption } from '../../ui';
import { MidiStatusService } from '../midi-device/midi-status.service';

/** Whether a meter of which the device lights one LED at a time shows a bar or one light; nothing for any other meter. The same in every profile. */
@Component({
  selector: 'pc-meter-style',
  standalone: true,
  imports: [SegmentedComponent],
  template: `
    @if (oneLight() !== undefined) {
      <div class="text"><span>Lights</span><small>One light is brighter and shows the average. The same in every profile.</small></div>
      <pc-segmented [options]="options" [value]="oneLight()!" (valueChange)="set($event)"></pc-segmented>
    }
  `,
  styles: [`
    :host { display: flex; align-items: center; justify-content: space-between; gap: 14px; border: 1px solid var(--line); border-radius: var(--r-lg); padding: 14px 18px; }
    :host(.none) { display: none; }
    .text { display: flex; flex-direction: column; gap: 3px; font-size: 12.5px; color: var(--text-2); }
    small { font-size: 11.5px; color: var(--text-3); }
  `],
  host: { '[class.none]': 'oneLight() === undefined' },
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class MeterStyleComponent {
  private readonly devices = inject(DeviceService);
  private readonly status = inject(MidiStatusService);

  readonly serial = input.required<string>();
  /** The meter, as its template names it. */
  readonly controlId = input.required<string>();

  readonly options: SegmentOption<boolean>[] = [{ value: false, label: 'Full bar' }, { value: true, label: 'One light' }];
  readonly oneLight = computed(() => this.status.of(this.serial())?.oneLight[this.controlId()]);

  set(on: boolean): void {
    this.devices.setMeterOneLight(this.serial(), this.controlId(), on).subscribe({ next: () => this.status.refresh(), error: () => this.status.refresh() });
  }
}
