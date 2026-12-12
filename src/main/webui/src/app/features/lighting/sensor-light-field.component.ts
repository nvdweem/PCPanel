import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, input, output, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Sensor, SensorLightConfig } from '../../models/generated/backend.types';
import { ColorPickerComponent, SelectComponent, SelectOption } from '../../ui';
import { PlatformService } from '../../services/platform.service';

/** A new sensor light: a 0–100 scale (loads are percentages) from green through yellow to red. */
export const SENSOR_LIGHT_DEFAULT: SensorLightConfig = { sensor: '', min: 0, max: 100, low: '#00FF00', mid: '#FFFF00', high: '#FF0000' };

const REFRESH_MS = 2000;

/** A reading with its unit, rounded for display. */
export function formatReading(s: Sensor): string {
  const digits = Math.abs(s.value) >= 100 || s.unit === 'RPM' ? 0 : 1;
  return `${s.value.toFixed(digits)}${s.unit ? (s.unit === '%' ? '%' : ' ' + s.unit) : ''}`;
}

/**
 * Edits a "Sensor" light: which hardware reading it shows, the range it spans and its low, middle and high colours.
 * The sensor list (with live values) refreshes while the field is shown.
 */
@Component({
  selector: 'pc-sensor-light-field',
  standalone: true,
  imports: [SelectComponent, ColorPickerComponent],
  template: `
    <div class="sl">
      <div class="lbl">Sensor</div>
      <pc-select [options]="options()" [value]="cfg().sensor ?? ''" [block]="true" [searchable]="true" placeholder="Pick a sensor"
                 (valueChange)="set('sensor', $any($event) ?? '')"></pc-select>
      @if (current(); as s) {
        <div class="now mono">Now {{ format(s) }}</div>
      }
      @if (platform.os() === 'windows') {
        <div class="hint">More sensors (temperatures, fans): run HWiNFO with <em>Shared Memory Support</em> switched on in its settings.</div>
      }
      <div class="range">
        <label class="fld"><span class="lbl">Low at</span>
          <input class="pc-input mono" type="number" [value]="cfg().min" (input)="setNumber('min', $event)"></label>
        <label class="fld"><span class="lbl">High at</span>
          <input class="pc-input mono" type="number" [value]="cfg().max" (input)="setNumber('max', $event)"></label>
      </div>
      <pc-color-picker label="Low color" [value]="cfg().low" (valueChange)="set('low', $event)"></pc-color-picker>
      <pc-color-picker label="Middle color" [value]="cfg().mid" (valueChange)="set('mid', $event)"></pc-color-picker>
      <pc-color-picker label="High color" [value]="cfg().high" (valueChange)="set('high', $event)"></pc-color-picker>
    </div>
  `,
  styles: [`
    .sl { display: flex; flex-direction: column; gap: 6px; }
    .lbl { font-size: 11.5px; color: var(--text-2); }
    .now { font-size: 11px; color: var(--text-3); }
    .hint { font-size: 11px; line-height: 1.4; color: var(--text-3); }
    .range { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; }
    .fld { display: flex; flex-direction: column; gap: 4px; }
    .fld input { width: 100%; box-sizing: border-box; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SensorLightFieldComponent {
  private readonly http = inject(HttpClient);
  readonly platform = inject(PlatformService);

  readonly value = input<SensorLightConfig | null | undefined>();
  readonly valueChange = output<SensorLightConfig>();

  private readonly sensors = signal<Sensor[]>([]);
  readonly cfg = computed<SensorLightConfig>(() => ({ ...SENSOR_LIGHT_DEFAULT, ...(this.value() ?? {}) }));
  readonly current = computed(() => this.sensors().find(s => s.id === this.cfg().sensor));
  readonly options = computed<SelectOption<string>[]>(() => {
    const list = this.sensors();
    const chosen = this.cfg().sensor;
    const opts: SelectOption<string>[] = list.map(s => ({ value: s.id, label: s.name, hint: formatReading(s), group: s.group }));
    // Keep the chosen sensor selectable while its source isn't reading (HWiNFO closed).
    if (chosen && !list.some(s => s.id === chosen)) opts.unshift({ value: chosen, label: chosen });
    return opts;
  });

  readonly format = formatReading;

  constructor() {
    this.refresh();
    const timer = setInterval(() => this.refresh(), REFRESH_MS);
    inject(DestroyRef).onDestroy(() => clearInterval(timer));
  }

  private refresh(): void {
    this.http.get<Sensor[]>('/api/sensors').subscribe({ next: list => this.sensors.set(list), error: () => {} });
  }

  set<K extends keyof SensorLightConfig>(key: K, value: SensorLightConfig[K]): void {
    this.valueChange.emit({ ...this.cfg(), [key]: value });
  }

  setNumber(key: 'min' | 'max', event: Event): void {
    const raw = (event.target as HTMLInputElement).value;
    if (raw === '' || isNaN(+raw)) return;
    this.set(key, +raw);
  }
}
