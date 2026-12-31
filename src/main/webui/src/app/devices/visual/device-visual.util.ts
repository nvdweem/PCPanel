import { Commands, LightingConfig } from '../../models/generated/backend.types';
import { IntegrationDataService } from '../../features/commands/integration-data.service';
import { commandTitle } from '../../features/commands/describe-command';
import { appRefName } from '../../features/commands/app-ref';
import {
  ColorVisual, knobRingColor, lightingAnimClass, lightingAnimDuration, lightingBreathMin, resolveColorVisual,
} from '../pcpanel/lighting-animation';

/** Percent (0–100) for an analog value within its source range.
 *  Defaults to the canonical 0–255 domain (PCPanel Mini/Pro), which is what the
 *  WS snapshot already normalizes to; pass a control's sourceMin/sourceMax to
 *  render a device with a different raw range correctly. */
export function analogPct(value: number | undefined, min = 0, max = 255): number {
  const span = max - min;
  if (span <= 0) return 0;
  return Math.max(0, Math.min(100, (((value ?? 0) - min) / span) * 100));
}

/** A per-control overlay icon as an <img> src when it names an image rather than an app: an inline data-URI is
 *  used as is; a file on this computer (an absolute Windows path such as the v1 file picker stored, or a file: URL)
 *  is rendered by the backend. Undefined for anything else, e.g. a process name. A value from a shared setup or an
 *  agent is never used as an address to load. */
export function overlayIconImageSrc(overlay: string | undefined): string | undefined {
  if (!overlay) return undefined;
  if (overlay.startsWith('data:image/')) return overlay;
  const path = localPathOf(overlay);
  return path ? `/api/icons?path=${encodeURIComponent(path)}&size=64` : undefined;
}

function localPathOf(value: string): string | undefined {
  if (/^[a-z]:[\\/]/i.test(value)) return value;
  // four slashes spell a network path as a file: URL
  if (!/^file:/i.test(value) || /^file:[\\/]{4}/i.test(value)) return undefined;
  try {
    const url = new URL(value);
    const path = decodeURIComponent(url.pathname);
    if (url.host || /^[\\/]{2}/.test(path)) return undefined;
    return /^\/[a-z]:/i.test(path) ? path.slice(1) : path;
  } catch {
    return undefined;
  }
}

/** The color a screen shows for a light set to `color`. The panel drives each LED channel in proportion to its
 *  value, so a light set to `#1a0000` glows a clearly visible red, while a screen treats channel values as
 *  sRGB-encoded and draws the same hex as near black. Encoding each channel as sRGB makes the preview show what
 *  the panel shows. Anything other than a `#rrggbb` color (an animation token) is returned unchanged. */
export function ledScreenColor(color: string): string {
  const m = /^#([0-9a-f]{6})$/i.exec(color);
  if (!m) return color;
  const n = parseInt(m[1], 16);
  return '#' + [n >> 16 & 255, n >> 8 & 255, n & 255]
    .map(v => Math.round(srgbEncode(v / 255) * 255).toString(16).padStart(2, '0'))
    .join('');
}

function srgbEncode(linear: number): number {
  return linear <= 0.0031308 ? 12.92 * linear : 1.055 * Math.pow(linear, 1 / 2.4) - 0.055;
}

/** Resolve a backend light color (possibly a $RAINBOW!/$BREATH token) + the device's
 *  global animation context into an SVG/CSS-ready {fill, animClass, ...}. The fallback is a UI color and is
 *  used as is. */
export function controlVisual(color: string | undefined, config: LightingConfig | null | undefined, fallback: string): ColorVisual {
  const fill = color ? ledScreenColor(color) : fallback;
  if (!config) return { fill, animClass: '', animDuration: '0s', breathMin: 0.18 };
  return resolveColorVisual(
    fill,
    lightingAnimClass(config),
    lightingAnimDuration(config),
    lightingBreathMin(config),
  );
}

/** Knob ring color falling back to the config-derived color when the snapshot
 *  has no precomputed dialColors (older Mini/RGB snapshots). */
export function knobColor(dialColors: string[] | undefined, i: number, total: number, config: LightingConfig | null | undefined, fallback: string): string {
  const c = dialColors?.[i];
  if (c) return c;
  return knobRingColor(config, i, total, fallback);
}

/** The process name a control's first command targets (for app-icon lookup), if any. */
export function processNameOf(cmds: Commands | null | undefined): string | undefined {
  const pn = (cmds?.commands?.[0] as any)?.processName;
  return Array.isArray(pn) && pn.length ? appRefName(String(pn[0])) : undefined;
}

/** Short label for a control's command list (for chips): what its first action does. */
export function shortLabel(cmds: Commands | null | undefined, data: IntegrationDataService): string {
  return commandTitle(cmds?.commands?.[0], data);
}

/** Every action of a command list, for its chip's tooltip: one per line, under how they run when there are several. */
export function allLabels(cmds: Commands | null | undefined, data: IntegrationDataService): string {
  const titles = (cmds?.commands ?? []).map(c => commandTitle(c, data));
  if (titles.length < 2) return titles.join('');
  return [cmds?.type === 'sequential' ? 'In sequence:' : 'All at once:', ...titles.map(t => `• ${t}`)].join('\n');
}

export type { ColorVisual };

/** Where a fader is drawn: upright. One that is wider than high lies down, so it is an upright one turned a quarter, its top to the right. */
export function uprightFader(r: { x: number; y: number; w: number; h: number; rotation?: number | null }): { x: number; y: number; w: number; h: number; rotation: number } {
  const rotation = r.rotation ?? 0;
  if (r.w <= r.h) return { x: r.x, y: r.y, w: r.w, h: r.h, rotation };
  return { x: r.x + (r.w - r.h) / 2, y: r.y + (r.h - r.w) / 2, w: r.h, h: r.w, rotation: rotation + 90 };
}
