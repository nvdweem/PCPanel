import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { HistoryService } from '../../services/history.service';
import { DeviceStateService } from '../../services/device-state.service';
import { DeviceService } from '../../services/device.service';
import {
  LightingConfig, SingleKnobLightingConfig, SingleSliderLabelLightingConfig, SingleSliderLightingConfig,
} from '../../models/generated/backend.types';
import { ColorPickerComponent, SelectComponent, SelectOption, ToastService } from '../../ui';
import { LightTargetComponent } from './light-target.component';
import { MuteOverrideFieldComponent } from './mute-override-field.component';
import { SENSOR_LIGHT_DEFAULT, SensorLightFieldComponent } from './sensor-light-field.component';
import { followingLabel, labelFollows, normalizeLogo } from './lighting-util';
import { DeviceCapabilitiesService } from '../../services/device-capabilities.service';

const BLACK = '#000000';
const isBlackHex = (c: string | undefined): boolean => !c || /^#?0{3,8}$/i.test(c.trim());
const KNOB_DEFAULT: SingleKnobLightingConfig = { mode: 'STATIC', color1: '#FFB020', color2: '#000000' };
const SLIDER_DEFAULT: SingleSliderLightingConfig = { mode: 'STATIC', color1: '#FFB020', color2: '#000000', muteOverrideColor: '', muteOverrideDeviceOrFollow: '' };
const LABEL_DEFAULT: SingleSliderLabelLightingConfig = { mode: 'STATIC', color: '#FFB020', muteOverrideColor: '', muteOverrideDeviceOrFollow: '' };

/**
 * Per-control lighting editor for a SINGLE control (knob, or slider + its label),
 * shown in the action-assignment rail when the device is in CUSTOM lighting mode.
 * Owns a debounced save of the whole LightingConfig (only one instance is mounted
 * at a time, so there's no cross-instance race). "Off" writes STATIC black so the
 * LED actually turns off on the device; the slider label can "follow" its slider.
 */
@Component({
  selector: 'pc-control-lighting',
  standalone: true,
  imports: [SelectComponent, ColorPickerComponent, MuteOverrideFieldComponent, LightTargetComponent, SensorLightFieldComponent],
  template: `
    @if (config(); as cfg) {
      <div class="cl">
        @if (!isSlider()) {
          <!-- Knob -->
          <div class="row">
            <pc-select [options]="knobModes" [value]="knobUi()" [block]="true" (valueChange)="setKnobUi($any($event))"></pc-select>
          </div>
          @if (knobUi() === 'sensor') {
            <pc-sensor-light-field [value]="knob().sensor" (valueChange)="setKnob('sensor', $event)"></pc-sensor-light-field>
          } @else if (knobUi() !== 'off') {
            <pc-color-picker label="Color" [value]="knob().color1" (valueChange)="setKnob('color1', $event)"></pc-color-picker>
          }
          @if (knobUi() !== 'off') {
            @if (knobUi() === 'gradient' || knobUi() === 'level') {
              <pc-color-picker [label]="knobUi() === 'level' ? 'Quiet color' : 'Color 2'" [value]="knob().color2" (valueChange)="setKnob('color2', $event)"></pc-color-picker>
            }
            @if (knobUi() === 'level') {
              <pc-light-target label="Level of" followLabel="What this control controls (else default speakers)"
                               [value]="knob().audioLevelSource" (valueChange)="setKnob('audioLevelSource', $event)"></pc-light-target>
            }
            <pc-mute-override-field [color]="knob().muteOverrideColor" (colorChange)="setKnob('muteOverrideColor', $event)"
                                    [target]="knob().muteOverrideDeviceOrFollow" (targetChange)="setKnob('muteOverrideDeviceOrFollow', $event)"></pc-mute-override-field>
          }
        } @else {
          <!-- Slider -->
          <div class="grp-label">SLIDER</div>
          <div class="row">
            <pc-select [options]="sliderModes" [value]="sliderUi()" [block]="true" (valueChange)="setSliderUi($any($event))"></pc-select>
          </div>
          @if (sliderUi() === 'sensor') {
            <pc-sensor-light-field [value]="slider().sensor" (valueChange)="setSlider('sensor', $event)"></pc-sensor-light-field>
          } @else if (sliderUi() !== 'off') {
            <pc-color-picker label="Color" [value]="slider().color1" (valueChange)="setSlider('color1', $event)"></pc-color-picker>
          }
          @if (sliderUi() !== 'off') {
            @if (sliderUi() === 'static-gradient' || sliderUi() === 'gradient' || sliderUi() === 'level') {
              <pc-color-picker [label]="sliderUi() === 'level' ? 'Quiet color' : 'Color 2'" [value]="slider().color2" (valueChange)="setSlider('color2', $event)"></pc-color-picker>
            }
            @if (sliderUi() === 'level') {
              <pc-light-target label="Level of" followLabel="What this control controls (else default speakers)"
                               [value]="slider().audioLevelSource" (valueChange)="setSlider('audioLevelSource', $event)"></pc-light-target>
            }
            <pc-mute-override-field [color]="slider().muteOverrideColor" (colorChange)="setSlider('muteOverrideColor', $event)"
                                    [target]="slider().muteOverrideDeviceOrFollow" (targetChange)="setSlider('muteOverrideDeviceOrFollow', $event)"></pc-mute-override-field>
          }
          <div class="grp-label">LABEL</div>
          <div class="row">
            <pc-select [options]="labelModes" [value]="labelUi()" [block]="true" (valueChange)="setLabelUi($any($event))"></pc-select>
          </div>
          @if (labelUi() === 'static') {
            <pc-color-picker label="Color" [value]="label().color" (valueChange)="setLabel('color', $event)"></pc-color-picker>
          }
          @if (labelUi() === 'sensor') {
            <pc-sensor-light-field [value]="label().sensor" (valueChange)="setLabel('sensor', $event)"></pc-sensor-light-field>
          }
          @if (labelUi() !== 'off') {
            <pc-mute-override-field [color]="label().muteOverrideColor" (colorChange)="setLabel('muteOverrideColor', $event)"
                                    [target]="label().muteOverrideDeviceOrFollow" (targetChange)="setLabel('muteOverrideDeviceOrFollow', $event)"></pc-mute-override-field>
          }
        }
      </div>
    }
  `,
  styles: [`
    .cl { display: flex; flex-direction: column; gap: 8px; }
    .row { display: flex; }
    .grp-label { font-family: var(--font-mono); font-size: 9px; letter-spacing: .12em; color: var(--text-3); margin-top: 4px; }
    .cline { display: flex; align-items: center; justify-content: space-between; background: #121419; border: 1px solid var(--line); border-radius: var(--r-sm); padding: 6px 10px; }
    .lbl { font-size: 11.5px; color: var(--text-2); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ControlLightingComponent {
  private readonly history = inject(HistoryService);
  private readonly state = inject(DeviceStateService);
  private readonly deviceService = inject(DeviceService);
  private readonly toast = inject(ToastService);
  private readonly capsService = inject(DeviceCapabilitiesService);

  readonly serial = input.required<string>();
  readonly index = input.required<number>();      // analog index
  readonly isSlider = input<boolean>(false);

  private readonly snap = this.state.snapshotFor(this.serial);
  private readonly caps = this.capsService.forSerial(this.serial);
  /** Position of this slider among the device's sliders (Pro idx 5 → 0). */
  private readonly sliderIdx = computed(() => this.caps.sliderNumber(this.index()));

  readonly config = signal<LightingConfig | null>(null);
  private loadedKey = '';
  private timer?: ReturnType<typeof setTimeout>;

  readonly knobModes: SelectOption[] = [
    { value: 'off', label: 'Off' }, { value: 'static', label: 'Static color' }, { value: 'gradient', label: 'Volume gradient' },
    { value: 'level', label: 'Audio level' }, { value: 'sensor', label: 'Sensor' },
  ];
  readonly sliderModes: SelectOption[] = [
    { value: 'off', label: 'Off' }, { value: 'static', label: 'Static color' },
    { value: 'static-gradient', label: 'Static gradient' }, { value: 'gradient', label: 'Volume gradient' },
    { value: 'level', label: 'Audio level' }, { value: 'sensor', label: 'Sensor' },
  ];
  readonly labelModes: SelectOption[] = [
    { value: 'off', label: 'Off' }, { value: 'follow', label: 'Follow slider' }, { value: 'static', label: 'Static color' },
    { value: 'sensor', label: 'Sensor' },
  ];

  constructor() {
    inject(DestroyRef).onDestroy(this.history.registerPending(() => this.saveNow()));
    effect(() => {
      const s = this.snap();
      const key = `${this.serial()}:${this.index()}:${this.history.applied()}`;
      if (!s || key === this.loadedKey) return;
      this.loadedKey = key;
      if (this.timer) clearTimeout(this.timer);
      untracked(() => this.config.set(JSON.parse(JSON.stringify(s.lightingConfig))));
    });
  }

  private patch(part: Partial<LightingConfig>): void {
    const cur = this.config();
    if (!cur) return;
    this.config.set({ ...cur, ...part });
    if (this.timer) clearTimeout(this.timer);
    this.timer = setTimeout(() => this.flush(), 350);
  }

  /** Saves a pending edit at once (before an undo or redo); resolves whether there was one. */
  private saveNow(): Promise<boolean> {
    if (!this.timer) return Promise.resolve(false);
    clearTimeout(this.timer);
    return new Promise(resolve => this.flush(() => resolve(true), () => resolve(false)));
  }

  private flush(then?: () => void, failed?: () => void): void {
    this.timer = undefined;
    const cfg = this.config();
    if (!cfg) { failed?.(); return; }
    this.deviceService.setLighting(this.serial(), normalizeLogo(cfg))
      .subscribe({ next: () => then?.(), error: () => { this.toast.show('Could not save lighting', { kind: 'error' }); failed?.(); } });
  }

  // ── knob ──────────────────────────────────────────────────────────────────
  private padKnobs(len: number): SingleKnobLightingConfig[] {
    const arr = [...(this.config()?.knobConfigs ?? [])];
    while (arr.length < len) arr.push({ ...KNOB_DEFAULT });
    return arr;
  }
  knob(): SingleKnobLightingConfig { return this.config()?.knobConfigs?.[this.index()] ?? KNOB_DEFAULT; }
  knobUi(): string { const c = this.knob(); if (c.mode === 'NONE' || (c.mode === 'STATIC' && isBlackHex(c.color1))) return 'off'; return c.mode === 'VOLUME_GRADIENT' ? 'gradient' : c.mode === 'AUDIO_LEVEL' ? 'level' : c.mode === 'SENSOR' ? 'sensor' : 'static'; }
  setKnobUi(ui: string): void {
    const arr = this.padKnobs(this.index() + 1); const cur = arr[this.index()];
    if (ui === 'off') arr[this.index()] = { ...cur, mode: 'STATIC', color1: BLACK, color2: BLACK };
    else if (ui === 'gradient') arr[this.index()] = { ...cur, mode: 'VOLUME_GRADIENT', color1: isBlackHex(cur.color1) ? '#FFB020' : cur.color1, color2: isBlackHex(cur.color2) ? '#3B6BFF' : cur.color2 };
    else if (ui === 'level') arr[this.index()] = { ...cur, mode: 'AUDIO_LEVEL', color1: isBlackHex(cur.color1) ? '#FFB020' : cur.color1, color2: BLACK };
    else if (ui === 'sensor') arr[this.index()] = { ...cur, mode: 'SENSOR', sensor: cur.sensor ?? { ...SENSOR_LIGHT_DEFAULT } };
    else arr[this.index()] = { ...cur, mode: 'STATIC', color1: isBlackHex(cur.color1) ? '#FFB020' : cur.color1 };
    this.patch({ knobConfigs: arr });
  }
  setKnob<K extends keyof SingleKnobLightingConfig>(key: K, value: SingleKnobLightingConfig[K]): void {
    const arr = this.padKnobs(this.index() + 1);
    arr[this.index()] = { ...arr[this.index()], [key]: value };
    this.patch({ knobConfigs: arr });
  }

  // ── slider ────────────────────────────────────────────────────────────────
  private padSliders(len: number): SingleSliderLightingConfig[] {
    const arr = [...(this.config()?.sliderConfigs ?? [])];
    while (arr.length < len) arr.push({ ...SLIDER_DEFAULT });
    return arr;
  }
  slider(): SingleSliderLightingConfig { return this.config()?.sliderConfigs?.[this.sliderIdx()] ?? SLIDER_DEFAULT; }
  sliderUi(): string { const c = this.slider(); if (c.mode === 'NONE' || (c.mode === 'STATIC' && isBlackHex(c.color1))) return 'off'; return c.mode === 'STATIC_GRADIENT' ? 'static-gradient' : c.mode === 'VOLUME_GRADIENT' ? 'gradient' : c.mode === 'AUDIO_LEVEL' ? 'level' : c.mode === 'SENSOR' ? 'sensor' : 'static'; }
  setSliderUi(ui: string): void {
    const j = this.sliderIdx(); const arr = this.padSliders(j + 1); const cur = arr[j];
    const c1 = isBlackHex(cur.color1) ? '#FFB020' : cur.color1; const c2 = isBlackHex(cur.color2) ? '#3B6BFF' : cur.color2;
    if (ui === 'off') arr[j] = { ...cur, mode: 'STATIC', color1: BLACK, color2: BLACK };
    else if (ui === 'static-gradient') arr[j] = { ...cur, mode: 'STATIC_GRADIENT', color1: c1, color2: c2 };
    else if (ui === 'gradient') arr[j] = { ...cur, mode: 'VOLUME_GRADIENT', color1: c1, color2: c2 };
    else if (ui === 'level') arr[j] = { ...cur, mode: 'AUDIO_LEVEL', color1: c1, color2: BLACK };
    else if (ui === 'sensor') arr[j] = { ...cur, mode: 'SENSOR', sensor: cur.sensor ?? { ...SENSOR_LIGHT_DEFAULT } };
    else arr[j] = { ...cur, mode: 'STATIC', color1: c1 };
    this.patch(this.withFollowingLabel({ sliderConfigs: arr }, arr[j]));
  }
  setSlider<K extends keyof SingleSliderLightingConfig>(key: K, value: SingleSliderLightingConfig[K]): void {
    const j = this.sliderIdx(); const arr = this.padSliders(j + 1);
    arr[j] = { ...arr[j], [key]: value };
    this.patch(this.withFollowingLabel({ sliderConfigs: arr }, arr[j]));
  }

  /** A label following the slider (judged before the change) takes over what {@code next} shows. */
  private withFollowingLabel(part: Partial<LightingConfig>, next: SingleSliderLightingConfig): Partial<LightingConfig> {
    if (this.labelUi() !== 'follow') return part;
    const j = this.sliderIdx(); const lArr = this.padLabels(j + 1);
    lArr[j] = followingLabel(lArr[j], next, next.color1 || '#FFB020');
    return { ...part, sliderLabelConfigs: lArr };
  }

  // ── slider label ──────────────────────────────────────────────────────────
  private padLabels(len: number): SingleSliderLabelLightingConfig[] {
    const arr = [...(this.config()?.sliderLabelConfigs ?? [])];
    while (arr.length < len) arr.push(this.followLabel(LABEL_DEFAULT));
    return arr;
  }
  private followLabel(cur: SingleSliderLabelLightingConfig): SingleSliderLabelLightingConfig {
    return followingLabel(cur, this.slider(), this.slider().color1 || '#FFB020');
  }
  label(): SingleSliderLabelLightingConfig { return this.config()?.sliderLabelConfigs?.[this.sliderIdx()] ?? this.followLabel(LABEL_DEFAULT); }
  labelUi(): string {
    const c = this.config()?.sliderLabelConfigs?.[this.sliderIdx()];
    if (!c || c.mode === 'NONE') return this.sliderIdx() < (this.config()?.sliderLabelConfigs?.length ?? 0) ? 'off' : 'follow';
    if (c.mode === 'STATIC' && isBlackHex(c.color)) return 'off';
    if (labelFollows(c, this.slider())) return 'follow';
    return c.mode === 'SENSOR' ? 'sensor' : 'static';
  }
  setLabelUi(ui: string): void {
    const j = this.sliderIdx(); const arr = this.padLabels(j + 1); const cur = arr[j];
    if (ui === 'off') arr[j] = { ...cur, mode: 'STATIC', color: BLACK };
    else if (ui === 'follow') arr[j] = this.followLabel(cur);
    else if (ui === 'sensor') arr[j] = { ...cur, mode: 'SENSOR', sensor: cur.sensor ?? { ...SENSOR_LIGHT_DEFAULT } };
    else arr[j] = { ...cur, mode: 'STATIC', color: isBlackHex(cur.color) ? '#FFB020' : cur.color };
    this.patch({ sliderLabelConfigs: arr });
  }
  setLabel<K extends keyof SingleSliderLabelLightingConfig>(key: K, value: SingleSliderLabelLightingConfig[K]): void {
    const j = this.sliderIdx(); const arr = this.padLabels(j + 1);
    arr[j] = { ...arr[j], [key]: value };
    this.patch({ sliderLabelConfigs: arr });
  }
}
