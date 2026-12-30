import { computed, DestroyRef, effect, inject, Injectable, signal, untracked } from '@angular/core';
import { Router } from '@angular/router';
import { HistoryService } from '../../services/history.service';
import { DeviceStateService } from '../../services/device-state.service';
import { DeviceService } from '../../services/device.service';
import { DeviceCapabilitiesService } from '../../services/device-capabilities.service';
import { sameValue, SentValues } from '../../services/sent-values';
import { SettingsService } from '../../services/settings.service';
import { SelectOption, ToastService } from '../../ui';
import { LINEAR_ID } from '../curves/curve.util';
import type { CopiedColor } from '../conditions/look-clipboard.service';
import { followingLabel, labelFollows, lightOf, normalizeLogo, SENSOR_LIGHT_DEFAULT } from './lighting-util';
import {
  LightingConfig, LightingMode, SingleKnobLightingConfig, SingleLogoLightingConfig,
  SingleSliderLabelLightingConfig, SingleSliderLightingConfig, SINGLE_LOGO_MODE, VisualizerConfig,
} from '../../models/generated/backend.types';

const KNOB_DEFAULT: SingleKnobLightingConfig = { mode: 'NONE', color1: '#FFB020', color2: '#000000' };
const SLIDER_DEFAULT: SingleSliderLightingConfig = { mode: 'NONE', color1: '#FFB020', color2: '#000000', muteOverrideColor: '', muteOverrideDeviceOrFollow: '' };
const SLIDER_LABEL_DEFAULT: SingleSliderLabelLightingConfig = { mode: 'STATIC', color: '#FFB020', muteOverrideColor: '', muteOverrideDeviceOrFollow: '' };
// brightness/speed/hue are signed bytes (-128..127, read unsigned). -1 = full brightness.
const LOGO_DEFAULT: SingleLogoLightingConfig = { mode: 'NONE', color: '#FFB020', brightness: -1, hue: 0, speed: 32 };
const BLACK = '#000000';
export const EDIT_CURVES = '__edit-curves__';
const isBlackHex = (c: string | undefined): boolean => !c || /^#?0{3,8}$/i.test(c.trim());

/** The kinds of control with a color. */
export type LightKind = 'dial' | 'slider' | 'logo';

export interface ModeChip { value: LightingMode; label: string; swatch: 'solid' | 'rainbow' | 'wave' | 'breath' | 'custom'; span2?: boolean; }

export const MODE_CHIPS: ModeChip[] = [
  { value: 'ALL_COLOR', label: 'Solid', swatch: 'solid' },
  { value: 'ALL_RAINBOW', label: 'Rainbow', swatch: 'rainbow' },
  { value: 'ALL_WAVE', label: 'Wave', swatch: 'wave' },
  { value: 'ALL_BREATH', label: 'Breath', swatch: 'breath' },
  { value: 'CUSTOM', label: 'Per-control / custom', swatch: 'custom', span2: true },
];

// UI modes — "As in the base layer" is NONE, which the backend fills in from the base layer; "Off" is STATIC black, so the
// light really is off; "Follow slider" mirrors the slider's color into its label.
export const BASE = 'base';
const AS_IN_BASE: SelectOption = { value: BASE, label: 'As in the base layer', tag: 'DEFAULT' };
export const KNOB_MODES: SelectOption[] = [
  AS_IN_BASE, { value: 'off', label: 'Off' }, { value: 'static', label: 'Static color' }, { value: 'gradient', label: 'Volume gradient' },
  { value: 'level', label: 'Audio level' }, { value: 'sensor', label: 'Sensor' },
];
export const SLIDER_MODES: SelectOption[] = [
  AS_IN_BASE, { value: 'off', label: 'Off' }, { value: 'static', label: 'Static color' }, { value: 'static-gradient', label: 'Static gradient' },
  { value: 'gradient', label: 'Volume gradient' }, { value: 'level', label: 'Audio level' }, { value: 'sensor', label: 'Sensor' },
];
export const LABEL_MODES: SelectOption[] = [
  { value: 'off', label: 'Off' }, { value: 'follow', label: 'Follow slider' }, { value: 'static', label: 'Static color' },
  { value: 'sensor', label: 'Sensor' },
];
export const LOGO_MODES: SelectOption[] = [
  AS_IN_BASE, { value: 'off', label: 'Off' }, { value: 'static', label: 'Static color' }, { value: 'rainbow', label: 'Rainbow' },
  { value: 'breath', label: 'Breath' }, { value: 'level', label: 'Audio level' }, { value: 'sensor', label: 'Sensor' },
];

/**
 * The editable lighting of one device, shared by everything on a page that edits it: the LIGHTING and music
 * visualizer popups, the mode parameters and the per-control colors. Provided per page, so one page has one copy and
 * one debounced save. Seeded from the snapshot per device and profile, and again after an undo or redo; lighting set
 * somewhere else (an agent, another window) replaces what is here, unless an edit made here is about to be saved.
 */
@Injectable()
export class LightingEditor {
  private readonly history = inject(HistoryService);
  private readonly state = inject(DeviceStateService);
  private readonly deviceService = inject(DeviceService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly settings = inject(SettingsService);

  /** The device being edited; the page sets it. */
  readonly serial = signal<string | null>(null);
  readonly snapshot = this.state.snapshotFor(this.serial);
  readonly caps = inject(DeviceCapabilitiesService).forSerial(this.serial);

  readonly config = signal<LightingConfig | null>(null);
  private loadedKey = '';
  private saveTimer?: ReturnType<typeof setTimeout>;
  /** The lighting as the snapshot last showed it, and what was saved here that has yet to come back. */
  private seen?: LightingConfig;
  private readonly sent = new SentValues<LightingConfig>();

  constructor() {
    inject(DestroyRef).onDestroy(this.history.registerPending(() => this.saveNow()));
    inject(DestroyRef).onDestroy(() => {
      if (this.saveTimer) { clearTimeout(this.saveTimer); this.flush(); }
    });
    effect(() => {
      const s = this.snapshot();
      if (!s) { this.config.set(null); this.loadedKey = ''; return; }
      // Lighting is per profile, so switching profiles reloads it.
      const key = `${s.serial}:${s.currentProfile}:${this.history.applied()}`;
      if (key === this.loadedKey) {
        if (sameValue(s.lightingConfig, this.seen)) return;
        this.seen = s.lightingConfig;
        if (!this.sent.cameBack(s.lightingConfig) && !this.saveTimer) this.config.set(clone(s.lightingConfig));
        return;
      }
      this.loadedKey = key;
      this.seen = s.lightingConfig;
      this.sent.clear();
      if (this.saveTimer) { clearTimeout(this.saveTimer); this.saveTimer = undefined; }
      untracked(() => {
        const cfg = clone(s.lightingConfig);
        // A non-Mini device left in the unsupported vertical-rainbow state shows white: force horizontal, and push
        // the fix once if it is live.
        if (cfg && !this.isMini() && cfg.rainbowVertical !== 0) {
          this.config.set({ ...cfg, rainbowVertical: 0 });
          if (cfg.lightingMode === 'ALL_RAINBOW') this.flush();
          return;
        }
        this.config.set(cfg);
      });
    });
  }

  // ── device topology ──────────────────────────────────────────────────────────
  readonly isPro = this.caps.isProLayout;
  readonly hasLogo = this.caps.hasLogo;
  readonly hasGlobalLighting = this.caps.hasGlobalLighting;
  /** Vertical rainbow is a PCPanel Mini-only hardware feature (Pro/RGB show white if mode 2 is sent). */
  readonly isMini = computed(() => this.caps.descriptor()?.deviceKindId === 'PCPANEL_MINI');
  readonly knobCount = this.caps.knobCount;
  readonly sliderCount = this.caps.sliderCount;

  readonly mode = computed<LightingMode>(() => this.config()?.lightingMode ?? 'ALL_COLOR');
  readonly isCustom = computed(() => this.mode() === 'CUSTOM');
  readonly modeChip = computed(() => MODE_CHIPS.find(c => c.value === this.mode()) ?? MODE_CHIPS[0]);
  /** Whether the music visualizer shows at all (it takes the lights over in any mode). */
  /** A template device whose lights, rings or meters can show the music: it has the visualizer and no lighting modes. */
  readonly visualizerOnly = computed(() => {
    const d = this.caps.descriptor();
    return !this.hasGlobalLighting() && !!d?.layout
      && (d.lightOutputs.length > 0 || d.analogOutputs.length > 0 || d.layout.items.some(i => i.kind === 'meter'));
  });
  readonly hasVisualizer = computed(() => this.hasGlobalLighting() || this.visualizerOnly());
  readonly visualizerOn = computed(() => (this.config()?.visualizer?.when ?? 'OFF') !== 'OFF');

  // ── generic patch ─────────────────────────────────────────────────────────────
  private patch(part: Partial<LightingConfig>): void {
    const cur = this.config();
    if (!cur) return;
    this.config.set({ ...cur, ...part });
    this.save();
  }

  set<K extends keyof LightingConfig>(key: K, value: LightingConfig[K]): void {
    this.patch({ [key]: value } as Partial<LightingConfig>);
  }

  setVisualizer(v: VisualizerConfig): void { this.set('visualizer', v); }

  setMode(value: LightingMode): void {
    const cur = this.config();
    const serial = this.serial();
    if (!cur || !serial || cur.lightingMode === value) return;
    const next = { ...cur, lightingMode: value };
    this.config.set(next);
    if (this.saveTimer) { clearTimeout(this.saveTimer); this.saveTimer = undefined; }
    // Clear every LED first so colors from the previous mode don't linger (CUSTOM 'off' entries don't re-send a
    // color), then apply the new mode.
    const black: LightingConfig = { ...cur, lightingMode: 'ALL_COLOR', allColor: BLACK };
    const normalized = this.normalize(next);
    this.sent.add(black, this.seen);
    this.sent.add(normalized, this.seen);
    const applyNew = () => this.deviceService.setLighting(serial, normalized)
      .subscribe({ error: () => this.toast.show('Could not save lighting', { kind: 'error' }) });
    this.deviceService.setLighting(serial, black).subscribe({ next: applyNew, error: applyNew });
  }

  /** Animation hue/speed/brightness/phase are signed bytes (-128..127) shown unsigned 0..255. */
  u8(v: number | undefined): number { return (((v ?? 0) % 256) + 256) % 256; }
  setByte<K extends keyof LightingConfig>(key: K, unsigned: number): void {
    const u = Math.max(0, Math.min(255, Math.round(unsigned)));
    this.set(key, (u > 127 ? u - 256 : u) as LightingConfig[K]);
  }
  flagOn(v: number | undefined): boolean { return v === 1; }
  setFlag<K extends keyof LightingConfig>(key: K, on: boolean): void {
    this.set(key, (on ? 1 : 0) as LightingConfig[K]);
  }
  readonly orientation = computed(() => (this.config()?.rainbowVertical === 1 ? 'v' : 'h'));
  setOrientation(v: string | undefined): void { this.set('rainbowVertical', v === 'v' ? 1 : 0); }

  // ── audio level response ──────────────────────────────────────────────────────
  readonly linearId = LINEAR_ID;
  /** Whether any light of this device follows an audio level, so its response curve matters. */
  readonly usesAudioLevel = computed(() => {
    const c = this.config();
    return !!c && ((c.knobConfigs ?? []).some(k => k?.mode === 'AUDIO_LEVEL') || (c.sliderConfigs ?? []).some(s => s?.mode === 'AUDIO_LEVEL')
      || c.logoConfig?.mode === 'AUDIO_LEVEL');
  });
  readonly curveOptions = computed<SelectOption<string>[]>(() => [
    ...(this.settings.current()?.curves ?? []).map(curve => ({ value: curve.id, label: curve.name || curve.id })),
    { value: EDIT_CURVES, label: 'Edit curves…' },
  ]);
  setAudioLevelCurve(id: string): void {
    if (id === EDIT_CURVES) {
      this.router.navigate(['/settings/curves']);
      return;
    }
    this.patch({ audioLevelCurve: id === LINEAR_ID ? '' : id });
  }

  /** The profile shown is the base layer: a control without a color of its own is off. */
  readonly isBaseLayer = computed(() => {
    const s = this.snapshot();
    return !!s?.baseLayerSnapshot && s.baseLayerSnapshot.name === s.currentProfile;
  });
  /** The modes of a control in the profile shown: only another profile can leave its color to the base layer. */
  modes(all: SelectOption[]): SelectOption[] { return this.isBaseLayer() ? all.filter(o => o.value !== BASE) : all; }
  private readonly unset = computed(() => this.isBaseLayer() ? 'off' : BASE);

  // ── knobs ──────────────────────────────────────────────────────────────────────
  private padKnobs(len: number): SingleKnobLightingConfig[] {
    const arr = [...(this.config()?.knobConfigs ?? [])];
    while (arr.length < len) arr.push({ ...KNOB_DEFAULT });
    return arr;
  }
  knobAt(i: number): SingleKnobLightingConfig { return this.config()?.knobConfigs?.[i] ?? KNOB_DEFAULT; }
  knobUiMode(i: number): string {
    const c = this.knobAt(i);
    if (c.mode === 'NONE') return this.unset();
    if (c.mode === 'STATIC' && isBlackHex(c.color1)) return 'off';
    return c.mode === 'VOLUME_GRADIENT' ? 'gradient' : c.mode === 'AUDIO_LEVEL' ? 'level' : c.mode === 'SENSOR' ? 'sensor' : 'static';
  }
  setKnobUiMode(i: number, ui: string): void {
    const arr = this.padKnobs(i + 1); const cur = arr[i];
    if (ui === BASE) arr[i] = { ...cur, mode: 'NONE' };
    else if (ui === 'off') arr[i] = { ...cur, mode: 'STATIC', color1: BLACK, color2: BLACK };
    else if (ui === 'gradient') arr[i] = { ...cur, mode: 'VOLUME_GRADIENT', color1: isBlackHex(cur.color1) ? '#FFB020' : cur.color1, color2: isBlackHex(cur.color2) ? '#3B6BFF' : cur.color2 };
    else if (ui === 'level') arr[i] = { ...cur, mode: 'AUDIO_LEVEL', color1: isBlackHex(cur.color1) ? '#FFB020' : cur.color1, color2: BLACK };
    else if (ui === 'sensor') arr[i] = { ...cur, mode: 'SENSOR', sensor: cur.sensor ?? { ...SENSOR_LIGHT_DEFAULT } };
    else arr[i] = { ...cur, mode: 'STATIC', color1: isBlackHex(cur.color1) ? '#FFB020' : cur.color1 };
    this.patch({ knobConfigs: arr });
  }
  setKnob<K extends keyof SingleKnobLightingConfig>(i: number, key: K, value: SingleKnobLightingConfig[K]): void {
    const arr = this.padKnobs(i + 1);
    arr[i] = { ...arr[i], [key]: value };
    this.patch({ knobConfigs: arr });
  }

  // ── sliders (by position among the sliders) ─────────────────────────────────────
  private padSliders(len: number): SingleSliderLightingConfig[] {
    const arr = [...(this.config()?.sliderConfigs ?? [])];
    while (arr.length < len) arr.push({ ...SLIDER_DEFAULT });
    return arr;
  }
  sliderAt(j: number): SingleSliderLightingConfig { return this.config()?.sliderConfigs?.[j] ?? SLIDER_DEFAULT; }
  /** The color a "follow" label mirrors: the slider's color, or black when the slider is off. */
  private followColor(slider: SingleSliderLightingConfig | undefined): string {
    if (!slider || slider.mode === 'NONE' || (slider.mode === 'STATIC' && isBlackHex(slider.color1))) return BLACK;
    return slider.color1 || '#FFB020';
  }
  sliderUiMode(j: number): string {
    const c = this.sliderAt(j);
    if (c.mode === 'NONE') return this.unset();
    if (c.mode === 'STATIC' && isBlackHex(c.color1)) return 'off';
    return c.mode === 'STATIC_GRADIENT' ? 'static-gradient' : c.mode === 'VOLUME_GRADIENT' ? 'gradient' : c.mode === 'AUDIO_LEVEL' ? 'level' : c.mode === 'SENSOR' ? 'sensor' : 'static';
  }
  setSliderUiMode(j: number, ui: string): void {
    const arr = this.padSliders(j + 1); const cur = arr[j];
    const c1 = isBlackHex(cur.color1) ? '#FFB020' : cur.color1;
    const c2 = isBlackHex(cur.color2) ? '#3B6BFF' : cur.color2;
    if (ui === BASE) arr[j] = { ...cur, mode: 'NONE' };
    else if (ui === 'off') arr[j] = { ...cur, mode: 'STATIC', color1: BLACK, color2: BLACK };
    else if (ui === 'static-gradient') arr[j] = { ...cur, mode: 'STATIC_GRADIENT', color1: c1, color2: c2 };
    else if (ui === 'gradient') arr[j] = { ...cur, mode: 'VOLUME_GRADIENT', color1: c1, color2: c2 };
    else if (ui === 'level') arr[j] = { ...cur, mode: 'AUDIO_LEVEL', color1: c1, color2: BLACK };
    else if (ui === 'sensor') arr[j] = { ...cur, mode: 'SENSOR', sensor: cur.sensor ?? { ...SENSOR_LIGHT_DEFAULT } };
    else arr[j] = { ...cur, mode: 'STATIC', color1: c1 };
    this.patch(this.withFollowingLabel({ sliderConfigs: arr }, j, cur, arr[j]));
  }
  setSlider<K extends keyof SingleSliderLightingConfig>(j: number, key: K, value: SingleSliderLightingConfig[K]): void {
    const arr = this.padSliders(j + 1);
    const old = arr[j];
    arr[j] = { ...arr[j], [key]: value };
    this.patch(this.withFollowingLabel({ sliderConfigs: arr }, j, old, arr[j]));
  }

  /** `label` following a slider: without a color of its own while the slider has none, else a copy of what it shows. */
  private copyOf(label: SingleSliderLabelLightingConfig, slider: SingleSliderLightingConfig): SingleSliderLabelLightingConfig {
    return slider.mode === 'NONE' ? { ...label, mode: 'NONE', followSlider: true } : followingLabel(label, slider, this.followColor(slider));
  }

  /** A persisted label that follows its slider keeps following when the slider changes. Labels with no persisted
   *  config already follow live through {@link sliderLabelAt}. */
  private withFollowingLabel(part: Partial<LightingConfig>, j: number, old: SingleSliderLightingConfig, next: SingleSliderLightingConfig): Partial<LightingConfig> {
    const labels = this.config()?.sliderLabelConfigs;
    const lbl = labels?.[j];
    if (lbl && (lbl.mode === 'NONE' || labelFollows(lbl, old))) {
      const lArr = [...labels!];
      lArr[j] = this.copyOf(lbl, next);
      part.sliderLabelConfigs = lArr;
    }
    return part;
  }

  // ── slider labels ──────────────────────────────────────────────────────────────
  private padSliderLabels(len: number): SingleSliderLabelLightingConfig[] {
    const arr = [...(this.config()?.sliderLabelConfigs ?? [])];
    // New labels default to "follow": STATIC mirroring their slider's color (black if the slider is off), or NONE like it.
    while (arr.length < len) arr.push(this.followLabel({ ...SLIDER_LABEL_DEFAULT }, arr.length));
    return arr;
  }
  private followLabel(cur: SingleSliderLabelLightingConfig, j: number): SingleSliderLabelLightingConfig {
    return this.copyOf(cur, this.sliderAt(j));
  }
  sliderLabelAt(j: number): SingleSliderLabelLightingConfig {
    const c = this.config()?.sliderLabelConfigs?.[j];
    // Unset or NONE follows the slider: the editors only ever write STATIC or SENSOR.
    if (!c || c.mode === 'NONE') return this.followLabel({ ...SLIDER_LABEL_DEFAULT }, j);
    return c;
  }
  sliderLabelUiMode(j: number): string {
    const c = this.config()?.sliderLabelConfigs?.[j];
    if (!c || c.mode === 'NONE' || c.followSlider === true) return 'follow';
    if (c.mode === 'STATIC' && isBlackHex(c.color)) return 'off';
    if (labelFollows(c, this.sliderAt(j))) return 'follow';
    return c.mode === 'SENSOR' ? 'sensor' : 'static';
  }
  setSliderLabelUiMode(j: number, ui: string): void {
    const arr = this.padSliderLabels(j + 1); const cur = arr[j];
    if (ui === 'off') arr[j] = { ...cur, mode: 'STATIC', color: BLACK, followSlider: false };
    else if (ui === 'follow') arr[j] = this.followLabel(cur, j);
    else if (ui === 'sensor') arr[j] = { ...cur, mode: 'SENSOR', sensor: cur.sensor ?? { ...SENSOR_LIGHT_DEFAULT }, followSlider: false };
    else arr[j] = { ...cur, mode: 'STATIC', color: isBlackHex(cur.color) ? '#FFB020' : cur.color, followSlider: false };
    this.patch({ sliderLabelConfigs: arr });
  }
  setSliderLabel<K extends keyof SingleSliderLabelLightingConfig>(j: number, key: K, value: SingleSliderLabelLightingConfig[K]): void {
    const arr = this.padSliderLabels(j + 1);
    // A label's own color or sensor is shown only while it does not follow its slider; setting one keeps it its own.
    const own = key === 'color' || key === 'sensor' ? { followSlider: false } : {};
    arr[j] = { ...arr[j], [key]: value, ...own };
    this.patch({ sliderLabelConfigs: arr });
  }

  // ── logo ──────────────────────────────────────────────────────────────────────
  readonly logo = computed<SingleLogoLightingConfig>(() => this.config()?.logoConfig ?? LOGO_DEFAULT);
  logoUiMode(): string {
    const l = this.logo();
    if (l.mode === 'NONE') return this.unset();
    return l.mode === 'AUDIO_LEVEL' ? 'level' : l.mode === 'STATIC' && isBlackHex(l.color) ? 'off' : l.mode.toLowerCase();
  }
  setLogoUiMode(ui: string): void {
    const cur = this.config()?.logoConfig ?? LOGO_DEFAULT;
    if (ui === BASE || ui === 'off') {
      this.patch({ logoConfig: ui === BASE ? { ...cur, mode: 'NONE' } : { ...cur, mode: 'STATIC', color: BLACK } });
      return;
    }
    const mode = (ui === 'level' ? 'AUDIO_LEVEL' : ui.toUpperCase()) as SINGLE_LOGO_MODE;
    // Animated modes need a lit brightness and speed (signed byte -1 = full).
    const next: SingleLogoLightingConfig = { ...cur, mode, color: isBlackHex(cur.color) ? '#FFB020' : cur.color, brightness: cur.brightness || -1,
      speed: cur.speed || 32, sensor: mode === 'SENSOR' ? cur.sensor ?? { ...SENSOR_LIGHT_DEFAULT } : cur.sensor };
    this.patch({ logoConfig: next });
  }
  setLogo<K extends keyof SingleLogoLightingConfig>(key: K, value: SingleLogoLightingConfig[K]): void {
    const cur = this.config()?.logoConfig ?? LOGO_DEFAULT;
    this.patch({ logoConfig: { ...cur, [key]: value } });
  }

  // ── copying a control's color ───────────────────────────────────────────────────
  /** The color of a control by itself; `i` counts among the controls of its kind. */
  copyColor(kind: LightKind, i: number): CopiedColor {
    if (kind === 'logo') return { logo: this.logo() };
    if (kind === 'dial') return { knob: this.knobAt(i) };
    return { slider: this.sliderAt(i), sliderLabel: { ...this.sliderLabelAt(i), followSlider: this.sliderLabelUiMode(i) === 'follow' } };
  }

  /** Gives a control a copied color, in the nearest way its kind of control shows it. */
  pasteColor(kind: LightKind, i: number, color: CopiedColor): void {
    const light = lightOf(color);
    if (!light) return;
    if (kind === 'logo') {
      const cur = this.logo();
      const mode: SINGLE_LOGO_MODE = light.mode === 'VOLUME_GRADIENT' || light.mode === 'STATIC_GRADIENT' ? 'STATIC' : light.mode;
      this.patch({ logoConfig: color.logo ?? { ...cur, mode, color: light.color1, audioLevelSource: light.audioLevelSource, sensor: light.sensor, brightness: cur.brightness || -1 } });
    } else if (kind === 'dial') {
      const arr = this.padKnobs(i + 1);
      arr[i] = { ...arr[i], ...light, mode: light.mode === 'STATIC_GRADIENT' ? 'STATIC' : light.mode };
      this.patch({ knobConfigs: arr });
    } else {
      const arr = this.padSliders(i + 1);
      const old = arr[i];
      arr[i] = { ...old, ...light };
      const part = this.withFollowingLabel({ sliderConfigs: arr }, i, old, arr[i]);
      const label = color.sliderLabel;
      if (label && this.isPro()) {
        const labels = part.sliderLabelConfigs ?? this.padSliderLabels(i + 1);
        labels[i] = label.followSlider ? this.copyOf(label, arr[i]) : label;
        part.sliderLabelConfigs = labels;
      }
      this.patch(part);
    }
  }

  // ── persistence ─────────────────────────────────────────────────────────────────
  private save(): void {
    if (this.saveTimer) clearTimeout(this.saveTimer);
    this.saveTimer = setTimeout(() => this.flush(), 350);
  }

  /** Saves a pending edit at once (before an undo or redo); resolves whether there was one. */
  private saveNow(): Promise<boolean> {
    if (!this.saveTimer) return Promise.resolve(false);
    clearTimeout(this.saveTimer);
    return new Promise(resolve => this.flush(() => resolve(true), () => resolve(false)));
  }

  private flush(then?: () => void, failed?: () => void): void {
    this.saveTimer = undefined;
    const cfg = this.config();
    const serial = this.serial();
    if (!cfg || !serial) { failed?.(); return; }
    const normalized = this.normalize(cfg);
    this.sent.add(normalized, this.seen);
    this.deviceService.setLighting(serial, normalized)
      .subscribe({ next: () => then?.(), error: () => { this.toast.show('Could not save lighting', { kind: 'error' }); failed?.(); } });
  }

  /** Save-time normalizations: logo defaults, Mini-only vertical rainbow, following labels. */
  private normalize(cfg: LightingConfig): LightingConfig {
    let out = normalizeLogo(cfg);
    // Vertical rainbow is Mini-only; never emit mode 2 for Pro/RGB (it whites out the LEDs).
    if (!this.isMini()) out = { ...out, rainbowVertical: 0 };
    return this.withDefaultFollowingLabels(out);
  }

  /**
   * Slider labels default to following their slider: an unset or NONE label (Pro, CUSTOM mode) is persisted as STATIC
   * in its slider's color, so the panel follows too, not just the editor. While the slider has no color of its own both
   * come from the base layer.
   */
  private withDefaultFollowingLabels(cfg: LightingConfig): LightingConfig {
    if (!this.isPro() || cfg.lightingMode !== 'CUSTOM') return cfg;
    const sliders = cfg.sliderConfigs ?? [];
    const labels = [...(cfg.sliderLabelConfigs ?? [])];
    let changed = false;
    for (let i = 0; i < this.caps.sliderCount(); i++) {
      if ((!labels[i] || labels[i].mode === 'NONE') && sliders[i] && sliders[i].mode !== 'NONE') {
        labels[i] = followingLabel({ ...SLIDER_LABEL_DEFAULT }, sliders[i], this.followColor(sliders[i]));
        changed = true;
      }
    }
    return changed ? { ...cfg, sliderLabelConfigs: labels } : cfg;
  }
}

function clone<T>(v: T): T {
  return JSON.parse(JSON.stringify(v));
}
