import { ChangeDetectionStrategy, Component, computed, inject, input, output } from '@angular/core';
import { DeviceCapabilitiesService } from '../../services/device-capabilities.service';
import { PcDeviceComponent } from './pc-device.component';
import { GenericDeviceComponent } from './generic-device.component';
import { TemplateDeviceComponent } from './template-device.component';
import { ControlClick } from './control-click';

/**
 * Dispatcher used wherever a device is rendered (Home stage, lighting preview,
 * Advanced view). Renders {@link PcDeviceComponent} (the bespoke PCPanel layout)
 * when the device's descriptor is a PCPanel one, else the generic
 * {@link GenericDeviceComponent} grid. Forwards the {@link ControlClick} contract
 * so callers are renderer-agnostic.
 */
@Component({
  selector: 'pc-device-renderer',
  standalone: true,
  imports: [PcDeviceComponent, GenericDeviceComponent, TemplateDeviceComponent],
  template: `
    @if (isPcPanel()) {
      <pc-device [serial]="serial()" [showLabels]="showLabels()" [showChips]="showChips()" [flat]="flat()"
                 [selectedKind]="selectedKind()" [selectedIndex]="selectedIndex()"
                 [picks]="picks()" (toggle)="toggle.emit($event)"
                 (controlClick)="controlClick.emit($event)"></pc-device>
    } @else if (hasLayout()) {
      <pc-template-device [serial]="serial()" [showLabels]="showLabels()" [flat]="flat()" [faderHeight]="faderHeight()"
                          [selectedKind]="selectedKind()" [selectedIndex]="selectedIndex()"
                          [showDots]="showChips()" [highlightIndex]="highlightIndex()" (hover)="hover.emit($event)"
                          [picks]="picks()" (toggle)="toggle.emit($event)" [width]="width()" [using]="using()"
                          (controlClick)="controlClick.emit($event)"></pc-template-device>
    } @else {
      <pc-generic-device [serial]="serial()" [showLabels]="showLabels()" [flat]="flat()"
                         [knobSize]="knobSize()" [faderHeight]="faderHeight()"
                         (controlClick)="controlClick.emit($event)"></pc-generic-device>
    }
  `,
  // Exactly as large as the drawing: as inline content it would get a text line's room below it, which grows with the zoom.
  styles: [`:host { display: inline-flex; vertical-align: top; }`],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DeviceRendererComponent {
  private readonly capsService = inject(DeviceCapabilitiesService);

  readonly serial = input.required<string>();
  readonly showLabels = input<boolean>(true);
  readonly showChips = input<boolean>(false);
  /** A template device's control to outline, by index. */
  readonly highlightIndex = input<number | null>(null);
  /** The template device control under the pointer, by index, or null. */
  readonly hover = output<number | null>();
  readonly flat = input<boolean>(false);
  readonly knobSize = input<number>(56);
  readonly faderHeight = input<number>(128);
  readonly selectedKind = input<ControlClick['kind'] | null>(null);
  readonly selectedIndex = input<number>(-1);

  readonly controlClick = output<ControlClick>();
  /** Picking the music visualizer's lights: the ones it uses; a click toggles one ({@link toggle}). Null is the usual drawing. */
  readonly picks = input<ReadonlySet<string> | null>(null);
  readonly toggle = output<string>();
  /** A template device's width in pixels; null sizes it by {@link faderHeight}. */
  readonly width = input<number | null>(null);

  /** A virtual device used with the mouse, instead of its controls being opened. */
  readonly using = input<boolean>(false);

  private readonly caps = this.capsService.forSerial(this.serial);
  readonly isPcPanel = this.caps.isPcPanel;
  readonly hasLayout = computed(() => !!this.caps.descriptor()?.layout);
}
