import { ChangeDetectionStrategy, Component, computed, DestroyRef, inject, input, output } from '@angular/core';
import { SegmentedComponent, SegmentOption } from '../../ui/segmented/segmented.component';
import { DeviceCapabilitiesService } from '../../services/device-capabilities.service';
import { DeviceFunctionService } from './device-functions';

/**
 * Normal | Master (or Layer A | Layer B) above the drawing of a device whose template has a second function: which one the
 * drawing shows. Pointing at a name marks its button and the controls it switches. Nothing shows for any other device.
 * A pick is only emitted: Home shows it, the control page opens the control in its place.
 */
@Component({
  selector: 'pc-function-switch',
  standalone: true,
  imports: [SegmentedComponent],
  template: `
    @if (options().length) {
      <pc-segmented [options]="options()" [value]="shown()" (valueChange)="pick.emit($event)"
                    (pointed)="functions.point(serial(), $event)"></pc-segmented>
    }
  `,
  styles: [`:host { display: contents; }`],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class FunctionSwitchComponent {
  protected readonly functions = inject(DeviceFunctionService);
  private readonly caps = inject(DeviceCapabilitiesService);

  readonly serial = input.required<string>();
  readonly pick = output<string>();

  private readonly descriptor = this.caps.forSerial(this.serial).descriptor;
  readonly options = computed<SegmentOption[]>(() =>
    (this.descriptor()?.layout?.functions ?? []).map(f => ({ value: f.id, label: f.name })));
  readonly shown = this.functions.shownFor(this.serial);

  constructor() {
    inject(DestroyRef).onDestroy(() => this.functions.point(this.serial(), null));
  }
}
