import type { CopiedColor } from '../conditions/look-clipboard.service';
import { LightingConfig, SensorLightConfig, SingleSliderLabelLightingConfig, SingleSliderLightingConfig } from '../../models/generated/backend.types';

/** A new sensor light: a 0–100 scale (loads are percentages) from green through yellow to red. */
export const SENSOR_LIGHT_DEFAULT: SensorLightConfig = { sensor: '', min: 0, max: 100, low: '#00FF00', mid: '#FFFF00', high: '#FF0000' };

/**
 * Animated logo modes (RAINBOW/BREATH) need a non-zero brightness/speed to light
 * up on the device — these are signed bytes where -1 = full. Older/blank configs
 * may have them at 0; normalize on save so an animated logo is never dark.
 */
export function normalizeLogo(cfg: LightingConfig): LightingConfig {
  const l = cfg.logoConfig;
  if (!l || (l.mode !== 'RAINBOW' && l.mode !== 'BREATH')) return cfg;
  if (l.brightness && l.speed) return cfg;
  return { ...cfg, logoConfig: { ...l, brightness: l.brightness || -1, speed: l.speed || 32 } };
}

function sameSensor(a: SensorLightConfig | undefined, b: SensorLightConfig | undefined): boolean {
  return !!a && !!b && (a.sensor ?? '') === (b.sensor ?? '') && a.min === b.min && a.max === b.max
    && a.low === b.low && a.mid === b.mid && a.high === b.high;
}

/**
 * A slider label "follows" its slider by holding what the slider shows: the same sensor setup when the slider shows a
 * sensor, else the slider's color. The editors keep the copy in step whenever the slider changes. `followSlider` says
 * whether it follows; a label saved before it follows when its copy equals the slider.
 */
export function labelFollows(label: SingleSliderLabelLightingConfig, slider: SingleSliderLightingConfig): boolean {
  if (label.followSlider != null) return label.followSlider;
  if (slider.mode === 'SENSOR') return label.mode === 'SENSOR' && sameSensor(label.sensor, slider.sensor);
  return label.mode === 'STATIC' && label.color === slider.color1;
}

/** {@code label} turned into a copy of what {@code slider} shows; {@code color} is the color a static slider gives it. */
export function followingLabel(label: SingleSliderLabelLightingConfig, slider: SingleSliderLightingConfig, color: string): SingleSliderLabelLightingConfig {
  return slider.mode === 'SENSOR'
    ? { ...label, mode: 'SENSOR', sensor: { ...(slider.sensor ?? SENSOR_LIGHT_DEFAULT) }, followSlider: true }
    : { ...label, mode: 'STATIC', color, followSlider: true };
}

/** A copied color without what only its own kind of control has: a logo's animations are its color. */
export function lightOf(color: CopiedColor): Pick<SingleSliderLightingConfig, 'mode' | 'color1' | 'color2' | 'audioLevelSource' | 'sensor'> | null {
  const { logo } = color;
  if (logo) {
    return { mode: logo.mode === 'RAINBOW' || logo.mode === 'BREATH' ? 'STATIC' : logo.mode, color1: logo.color, color2: '#000000', audioLevelSource: logo.audioLevelSource, sensor: logo.sensor };
  }
  const c = color.slider ?? color.knob;
  return c ? { mode: c.mode, color1: c.color1, color2: c.color2, audioLevelSource: c.audioLevelSource, sensor: c.sensor } : null;
}
