import { Command, Commands, LightingConfig } from '../../models/generated/backend.types';
import { IntegrationDataService } from '../../features/commands/integration-data.service';
import { COMMAND_BY_TYPE } from '../../features/commands/command-catalog';
import { commandLabel } from '../../features/commands/command-rows';
import { appRefLabel, appRefName } from '../../features/commands/app-ref';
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

/** A per-control overlay icon as an <img> src when it names an image rather than an app: an inline data-URI,
 *  a web URL or a bundled asset is used as is; a local file (an absolute path such as the v1 file picker
 *  stored, or a file: URL) is rendered by the backend. Undefined for anything else, e.g. a process name. */
export function overlayIconImageSrc(overlay: string | undefined): string | undefined {
  if (!overlay) return undefined;
  if (overlay.startsWith('data:') || overlay.startsWith('http') || overlay.startsWith('/')) return overlay;
  const path = localPathOf(overlay);
  return path ? `/api/icons?path=${encodeURIComponent(path)}&size=64` : undefined;
}

function localPathOf(value: string): string | undefined {
  if (/^[a-z]:[\\/]/i.test(value) || value.startsWith('\\\\')) return value;
  if (!/^file:/i.test(value)) return undefined;
  try {
    const url = new URL(value);
    const path = decodeURIComponent(url.pathname);
    if (url.host) return `\\\\${url.host}${path.replaceAll('/', '\\')}`;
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

/** The first app of an action's app list, as shown to the user. */
function appName(arr: unknown): string | undefined {
  const first = firstName(arr);
  return first ? appRefLabel(first) : first;
}

function firstName(arr: unknown): string | undefined {
  return Array.isArray(arr) && arr.length ? String(arr[0]) : undefined;
}
function mutePrefix(c: Command): string {
  return mutePrefixOf((c as any).muteType);
}
function mutePrefixOf(t: string | undefined): string {
  return t === 'unmute' ? 'Unmute ' : 'Mute ';
}
function httpLabel(c: Command): string {
  const m = (c as any).method;
  return m ? `HTTP ${String(m).toUpperCase()}` : 'HTTP';
}
function obsActionLabel(action: string): string {
  return ({
    START_STREAM: 'Start stream', STOP_STREAM: 'Stop stream', TOGGLE_STREAM: 'Toggle stream',
    START_RECORD: 'Start record', STOP_RECORD: 'Stop record', TOGGLE_RECORD: 'Toggle record',
    TOGGLE_RECORD_PAUSE: 'Toggle record pause', PAUSE_RECORD: 'Pause record', RESUME_RECORD: 'Resume record',
    START_VIRTUAL_CAM: 'Start virtual cam', STOP_VIRTUAL_CAM: 'Stop virtual cam',
    TOGGLE_VIRTUAL_CAM: 'Toggle virtual cam', START_REPLAY_BUFFER: 'Start replay', STOP_REPLAY_BUFFER: 'Stop replay',
    TOGGLE_REPLAY_BUFFER: 'Toggle replay', SAVE_REPLAY_BUFFER: 'Save replay',
  } as Record<string, string>)[action] ?? 'Action';
}

function wlNameOf(data: IntegrationDataService, id: string | undefined): string | undefined {
  if (!id) return undefined;
  const all = [...data.wlChannels(), ...data.wlInputs(), ...data.wlMixes(), ...data.wlOutputs()];
  return all.find(x => x.id === id)?.name || undefined;
}
function deviceNameOf(data: IntegrationDataService, id: string | undefined): string | undefined {
  if (!id) return undefined;
  return (data.audioDevices.value() ?? []).find(d => d.id === id)?.name || undefined;
}
/** Friendly display name for a Discord user targeted by username; the raw username when the live list
 *  isn't loaded (Discord off), so a configured target still names itself. */
function discordNameOf(data: IntegrationDataService, username: string | undefined): string | undefined {
  if (!username) return undefined;
  return (data.discordUsers.value() ?? []).find(u => u.username === username)?.displayName || username;
}

/**
 * Descriptive label for a configured command that names its actual target — e.g. the Wave Link
 * channel, OBS source, audio device or app it acts on ("Music — Wave Link", "Mic — OBS"). Names
 * that are only known to the backend (Wave Link ids, audio-device ids) are resolved through the
 * live {@link IntegrationDataService} lists. Returns '' for commands that have no meaningful target
 * to name, so callers can fall back to a generic label.
 */
export function describeCommand(cmd: Command | undefined, data: IntegrationDataService): string {
  if (!cmd) return '';
  const c = cmd as any;
  // Keyed on the persisted _type id (the short "integration.name" form emitted by @CommandMeta), so it
  // survives the class-name → id rename. Returns '' when there's no target to name; shortLabel then uses
  // the command's catalog label.
  switch (c._type as string) {
    case 'volume.process': { const n = appName(c.processName); return n ? `${n} — Volume` : ''; }
    case 'volume.process-mute': { const n = appName(c.processName); return n ? `${mutePrefix(cmd)}${n}` : ''; }
    case 'volume.device': { const n = deviceNameOf(data, c.deviceId); return n ? `${n} — Volume` : ''; }
    case 'volume.device-mute': { const n = deviceNameOf(data, c.deviceId); return n ? `${mutePrefix(cmd)}${n}` : ''; }
    case 'volume.default-device': { const n = deviceNameOf(data, c.deviceId); return n ? `${n} — Default device` : ''; }
    case 'obs.set-source-volume': return c.sourceName ? `${c.sourceName} — OBS` : '';
    case 'obs.set-scene': return c.scene ? `${c.scene} — OBS` : '';
    case 'obs.mute-source': return c.source ? `${mutePrefixOf(c.type)}${c.source} — OBS` : '';
    case 'obs.action': return c.action ? `${obsActionLabel(c.action)} — OBS` : '';
    case 'output.http-request': return c.url ? `${httpLabel(cmd)} ${c.url}` : '';
    case 'mqtt.publish': return c.topic ? `${c.topic} — MQTT` : '';
    case 'osc.send': return c.address ? `${c.address} — OSC` : '';
    case 'voicemeeter.advanced':
    case 'voicemeeter.advanced-button': return c.fullParam ? `${c.fullParam} — Voicemeeter` : '';
    case 'wavelink.change-level': { const n = wlNameOf(data, c.id1); return n ? `${n} — Wave Link` : ''; }
    case 'wavelink.change-mute': { const n = wlNameOf(data, c.id1); return n ? `${mutePrefix(cmd)}${n} — Wave Link` : ''; }
    case 'wavelink.main-output': { const n = wlNameOf(data, c.id) || c.name; return n ? `${n} — Wave Link` : ''; }
    case 'wavelink.add-focus-to-channel': { const n = wlNameOf(data, c.id) || c.name; return n ? `Add focus → ${n} — Wave Link` : ''; }
    case 'streamdeck.action': return c.actionName ? `${c.actionName} — Stream Deck` : '';
    case 'keyboard.media': {
      // The key as the action's editor names it, and the app it goes to first when one is listed.
      const field = COMMAND_BY_TYPE.get(c._type)?.fields?.find((f: any) => f.key === 'button') as any;
      const key = field?.options?.find((o: any) => o.value === c.button)?.label ?? '';
      const app = appName(c.apps);
      return key && app ? `${key} — ${app}` : key;
    }
    case 'discord.volume': {
      // mic/output are your own; anything else is another member's username (raw when Discord is offline).
      if (!c.target || c.target === 'mic') return 'Mic — Discord';
      if (c.target === 'output') return 'Output — Discord';
      return `${discordNameOf(data, c.target)} — Discord`;
    }
    default: return '';
  }
}

/** The process name a control's first command targets (for app-icon lookup), if any. */
export function processNameOf(cmds: Commands | null | undefined): string | undefined {
  const pn = (cmds?.commands?.[0] as any)?.processName;
  return Array.isArray(pn) && pn.length ? appRefName(String(pn[0])) : undefined;
}

/** Short human label for a control's command list (for chips / labels). When the live integration
 *  data is supplied, the named-target form ("Music — Wave Link") is preferred. */
export function shortLabel(cmds: Commands | null | undefined, data?: IntegrationDataService): string {
  const first = cmds?.commands?.[0];
  if (!first) return '';
  if (data) {
    const described = describeCommand(first, data);
    if (described) return described;
  }
  // No named target — use the command's catalog label ("App volume", "Brightness", "Discord — volume").
  const label = commandLabel(first);
  if (label) return label;
  // Last resort for an unknown id: its final path segment.
  return (first._type?.split('.').pop() ?? '');
}

export type { ColorVisual };
