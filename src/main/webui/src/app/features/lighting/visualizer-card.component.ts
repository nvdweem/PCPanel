import { afterRenderEffect, ChangeDetectionStrategy, Component, computed, ElementRef, inject, input, output, signal, viewChild } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { toSignal } from '@angular/core/rxjs-interop';
import { catchError, of, switchMap, timer } from 'rxjs';
import { ColorPickerComponent, IconComponent, IconName, SegmentedComponent, SegmentOption, SelectComponent, SelectOption } from '../../ui';
import { IntegrationDataService } from '../commands/integration-data.service';
import { LightsMode, VisualizerConfig, VisualizerSource, VisualizerStyle as Style, VisualizerWhen as When } from '../../models/generated/backend.types';
import { DeviceRendererComponent } from '../../devices/visual/device-renderer.component';
import { visualizable } from '../../devices/visual/template-device.component';
import { DeviceStateService } from '../../services/device-state.service';
import { DeviceCapabilitiesService } from '../../services/device-capabilities.service';

interface VisualizerStatus {
  available: boolean;
  reason?: string | null;
  defaultOutput?: string | null;
  defaultInput?: string | null;
  /** The source it is capturing right now. */
  listening?: VisualizerSource | null;
}
interface Preset { name: string; style: Style; low?: string; high?: string; }

const DEFAULT_LOW = '#2040FF';
const DEFAULT_HIGH = '#FF2D95';
/** How often the card asks which source it hears. */
const STATUS_POLL_MS = 2000;

/** A source as one string, for the add menu and for comparing. */
export function sourceKey(s: VisualizerSource): string {
  switch (s.kind) {
    case 'OUTPUT': return `out:${s.device ?? ''}`;
    case 'INPUT': return `in:${s.device ?? ''}`;
    case 'APP': return `app:${s.app ?? ''}`;
    default: return 'any';
  }
}

/** The source a {@link sourceKey} names. */
export function sourceOf(key: string): VisualizerSource {
  const value = key.slice(key.indexOf(':') + 1);
  if (key.startsWith('out:')) return value ? { kind: 'OUTPUT', device: value } : { kind: 'OUTPUT' };
  if (key.startsWith('in:')) return value ? { kind: 'INPUT', device: value } : { kind: 'INPUT' };
  if (key.startsWith('app:')) return { kind: 'APP', app: value };
  return { kind: 'ANY_APP' };
}

/** The visualizer's presets: they set the style and colors, nothing else. */
export const VISUALIZER_PRESETS: Preset[] = [
  { name: 'Party', style: 'RAINBOW' },
  { name: 'Neon Club', style: 'TWO_COLORS', low: '#6A00FF', high: '#00FFF0' },
  { name: 'Bonfire', style: 'TWO_COLORS', low: '#FF1A00', high: '#FFD000' },
  { name: 'Synthwave', style: 'TWO_COLORS', low: '#FF00C8', high: '#FFB000' },
  { name: 'Toxic', style: 'TWO_COLORS', low: '#00FF40', high: '#EAFF00' },
  { name: 'Heartbeat', style: 'PULSE', high: '#FF1A3C' },
  { name: 'Deep Sea', style: 'PULSE', high: '#1A8CFF' },
  { name: 'Strobe', style: 'PULSE', high: '#FFFFFF' },
];

/**
 * The music visualizer popup: when it shows, what it listens to, on which lights, and how it looks.
 * Edits the profile's {@link VisualizerConfig}; the page saves it with the rest of the lighting.
 */
@Component({
  selector: 'pc-visualizer-card',
  standalone: true,
  imports: [ColorPickerComponent, IconComponent, SegmentedComponent, SelectComponent, DeviceRendererComponent],
  template: `
    <div class="block">
      <span class="micro-label">MUSIC VISUALIZER</span>
      @if (status(); as st) {
        @if (!st.available) {
          <span class="hint warn">{{ st.reason || 'The music visualizer is not available here.' }}</span>
        }
      }
      <pc-segmented [options]="whenOptions" [value]="cfg().when" (valueChange)="setWhen($any($event))"
                    [disabled]="status()?.available === false"></pc-segmented>

      @if (cfg().when !== 'OFF') {
        <span class="lbl">Listens to</span>
        <div class="sources">
          @for (src of cfg().sources; track sourceKey(src); let i = $index, first = $first, last = $last) {
            <div class="src" [class.on]="isListening(src)">
              @if (appIcon(src); as icon) {
                <img class="ico" [src]="icon" alt="">
              } @else {
                <pc-icon class="kind" [name]="kindIcon(src)" [size]="15"></pc-icon>
              }
              <span class="name">{{ sourceLabel(src) }}</span>
              @if (isListening(src)) { <span class="listening">listening</span> }
              <button class="pc-icon-btn sm" title="Move up" [disabled]="first" (click)="move(i, -1)"><pc-icon name="chevron-up" [size]="13"></pc-icon></button>
              <button class="pc-icon-btn sm" title="Move down" [disabled]="last" (click)="move(i, 1)"><pc-icon name="chevron-down" [size]="13"></pc-icon></button>
              <button class="pc-icon-btn sm" title="Remove" (click)="remove(i)"><pc-icon name="x" [size]="13"></pc-icon></button>
            </div>
          }
          @for (k of [addRound()]; track k) {
            <pc-select [options]="addOptions()" placeholder="Add a source" [block]="true" [panelWidth]="320"
                       (openChange)="$event && refreshLists()" (valueChange)="add($any($event))"></pc-select>
          }
        </div>
        <span class="hint">It listens to the first one that has sound.</span>

        @if (!template()) {
        <span class="lbl">Presets</span>
        <div class="presets">
          @for (p of presets; track p.name) {
            <button class="preset" [class.active]="isPreset(p)" (click)="applyPreset(p)" [title]="p.name">
              <span class="swatch" [style.background]="presetSwatch(p)"></span>
              <span class="name">{{ p.name }}</span>
            </button>
          }
        </div>

        <span class="lbl">Style</span>
        <pc-segmented [options]="styleOptions" [value]="cfg().style" (valueChange)="patch({ style: $any($event) })"></pc-segmented>
        @if (cfg().style === 'TWO_COLORS') {
          <pc-color-picker label="Quiet" [value]="cfg().lowColor || defaultLow" (valueChange)="patch({ lowColor: $event })"></pc-color-picker>
        }
        @if (cfg().style !== 'RAINBOW') {
          <pc-color-picker [label]="cfg().style === 'PULSE' ? 'Color' : 'Loud'" [value]="cfg().highColor || defaultHigh" (valueChange)="patch({ highColor: $event })"></pc-color-picker>
        }

        }

        <span class="lbl">Lights</span>
        @if (template() || perControl()) {
          <pc-segmented [options]="modeOptions()" [value]="mode()" (valueChange)="setMode($any($event))"></pc-segmented>
          <!-- The device as Home draws it, scaled as a whole to the popup's width. -->
          <div class="pick" #pick>
            <pc-device-renderer #drawing [serial]="serial()" [showLabels]="true" [flat]="true" [style.zoom]="fit()"
                                [width]="pickWidth" [picks]="shownPicks()" (toggle)="toggle($event)"></pc-device-renderer>
          </div>
          @if (mode() === 'PICKED') {
            <div class="pick-all">
              <button class="pc-btn ghost small" [disabled]="allShown()" (click)="pickAll()">Select all</button>
              <button class="pc-btn ghost small" [disabled]="!shownPicks().size" (click)="pickNone()">Deselect all</button>
            </div>
          }
          @if (!template()) { <span class="hint">Click a control to toggle it.</span> }
        } @else {
          <span class="hint">All of them while it shows. To keep some lights as they are, switch the mode to Per-control.</span>
        }
        @if (!template()) { <span class="hint">Nothing is recorded or saved.</span> }
      }
    </div>
  `,
  styles: [`
    .block { display: flex; flex-direction: column; gap: 10px; }
    .micro-label { color: var(--text-3); }
    .lbl { font-size: 13px; color: var(--text-2); margin-top: 4px; }
    .hint { font-size: 11.5px; color: var(--text-2); line-height: 1.45; }
    .hint.warn { color: var(--warn-text); }
    .pick-all { display: flex; justify-content: center; gap: 6px; }
    .pick-all .small { height: 28px; padding: 0 10px; font-size: 12px; }
    .pick { display: flex; justify-content: center; overflow: hidden; padding: 12px 0; }
    .chip-rows { display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 6px; }
    .chips { display: flex; flex-wrap: nowrap; gap: 6px; }
    .pc-chip.toggle { min-width: 48px; justify-content: center; cursor: pointer; border: 1px solid var(--line); background: var(--input); color: var(--text-2); font: inherit; font-size: 12px; }
    .pc-chip.toggle.on { background: var(--accent-tint); border-color: var(--accent-border-2); color: var(--accent-text); }
    .sources { display: flex; flex-direction: column; gap: 6px; }
    .src {
      display: flex; align-items: center; gap: 8px; padding: 4px 4px 4px 10px; border-radius: 8px;
      background: var(--panel); border: 1px solid var(--line); font-size: 12.5px; color: var(--text-soft);
    }
    .src.on { border-color: var(--accent-border-2); }
    .src .ico { width: 16px; height: 16px; object-fit: contain; flex: none; }
    .src .kind { color: var(--text-3); flex: none; }
    .src .name { flex: 1; min-width: 0; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .src .listening { font-family: var(--font-mono); font-size: 9.5px; color: var(--accent-text); letter-spacing: .04em; }
    .presets { display: grid; grid-template-columns: 1fr 1fr; gap: 6px; }
    .preset {
      display: flex; align-items: center; gap: 8px; padding: 7px 9px; border-radius: 8px; cursor: pointer; text-align: left;
      background: var(--panel); border: 1px solid var(--line); color: var(--text-soft); font-size: 12px;
    }
    .preset:hover { border-color: var(--line-2); }
    .preset.active { background: var(--accent-tint); border-color: var(--accent-border-2); color: var(--accent-text); }
    .preset .swatch { width: 16px; height: 16px; border-radius: 4px; flex: none; box-shadow: inset 0 0 0 1px var(--veil-3); }
    .preset .name { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class VisualizerCardComponent {
  readonly integrations = inject(IntegrationDataService);
  private readonly http = inject(HttpClient);

  readonly config = input<VisualizerConfig | undefined>(undefined);
  readonly knobCount = input<number>(0);
  readonly sliderCount = input<number>(0);
  readonly hasLabels = input<boolean>(false);
  readonly hasLogo = input<boolean>(false);
  /** Whether the profile's lighting is per control, so single lights can be left out. */
  readonly perControl = input<boolean>(false);
  /** A template device: it shows on lights, rings and meters of their own colors, so there is no style to pick. */
  readonly template = input<boolean>(false);
  /** The device, drawn to pick its lights on. */
  readonly serial = input<string>('');
  readonly configChange = output<VisualizerConfig>();

  readonly presets = VISUALIZER_PRESETS;
  readonly defaultLow = DEFAULT_LOW;
  readonly defaultHigh = DEFAULT_HIGH;
  /** Bumped after each pick, so the add menu starts empty again. */
  readonly addRound = signal(0);

  readonly status = toSignal(
    timer(0, STATUS_POLL_MS).pipe(switchMap(() => this.http.get<VisualizerStatus>('/api/visualizer/status').pipe(catchError(() => of(null))))),
    { initialValue: null });

  readonly whenOptions: SegmentOption<When>[] = [
    { value: 'OFF', label: 'Off' },
    { value: 'PLAYING', label: 'While playing' },
    { value: 'ALWAYS', label: 'Always' },
  ];
  readonly styleOptions: SegmentOption<Style>[] = [
    { value: 'RAINBOW', label: 'Rainbow' },
    { value: 'TWO_COLORS', label: 'Two colors' },
    { value: 'PULSE', label: 'Pulse' },
  ];

  readonly cfg = computed<VisualizerConfig>(() => {
    const c = this.config();
    return {
      when: c?.when ?? 'OFF',
      sources: c?.sources ?? [{ kind: 'OUTPUT' }],
      lights: c?.lights ?? [],
      lightsMode: c?.lightsMode,
      style: c?.style ?? 'RAINBOW',
      lowColor: c?.lowColor ?? DEFAULT_LOW,
      highColor: c?.highColor ?? DEFAULT_HIGH,
    };
  });

  /** How wide a template device is drawn in the popup. */
  readonly pickWidth = 388;
  private readonly pickBox = viewChild<ElementRef<HTMLElement>>('pick');
  private readonly drawing = viewChild('drawing', { read: ElementRef<HTMLElement> });
  /** The zoom that fits the drawing, laid out at its own size, into the popup. */
  readonly fit = signal(1);
  private readonly fitter = afterRenderEffect(() => {
    const box = this.pickBox()?.nativeElement;
    const el = this.drawing()?.nativeElement;
    this.shownPicks();
    if (!box || !el) return;
    const natural = el.offsetWidth; // offsetWidth ignores the element's own zoom
    if (natural > 0) this.fit.set(Math.min(1, box.clientWidth / natural));
  });
  private readonly snap = inject(DeviceStateService).snapshotFor(this.serial);
  private readonly caps = inject(DeviceCapabilitiesService).forSerial(this.serial);

  /** Every light it can show on, as the picks name them: a PCPanel's knobs, slider labels, sliders and logo, a template
   *  device's lights, LED rings and meters. */
  readonly lightKeys = computed<string[]>(() => {
    if (this.template()) {
      const d = this.caps.descriptor();
      const lights = new Set((d?.lightOutputs ?? []).map(o => o.index));
      const rings = new Set((d?.analogOutputs ?? []).map(o => o.index));
      return (d?.layout?.items ?? []).filter(it => visualizable(it.kind, rings.has(it.index), lights.has(it.index))).map(it => 'control:' + it.index);
    }
    const range = (n: number) => Array.from({ length: n }, (_, i) => i);
    return [
      ...range(this.knobCount()).map(i => `knob:${i}`),
      ...(this.hasLabels() ? range(this.sliderCount()).map(i => `label:${i}`) : []),
      ...range(this.sliderCount()).map(i => `slider:${i}`),
      ...(this.hasLogo() ? ['logo'] : []),
    ];
  });

  readonly modeOptions = computed<SegmentOption<LightsMode>[]>(() => this.template()
    ? [{ value: 'ALL', label: 'All' }, { value: 'UNASSIGNED', label: 'Unassigned' }, { value: 'PICKED', label: 'Picked' }]
    : [{ value: 'ALL', label: 'All' }, { value: 'PICKED', label: 'Picked' }]);

  /** Which lights it shows on; a save without the choice: the picked ones if any, else all (a template device: the unassigned). */
  readonly mode = computed<LightsMode>(() => {
    const c = this.cfg();
    return c.lightsMode ?? (c.lights.length ? 'PICKED' : this.template() ? 'UNASSIGNED' : 'ALL');
  });

  /** The lights it shows on in the chosen mode: all, those that follow nothing (as the device reports), or the picked. */
  readonly shownPicks = computed<ReadonlySet<string>>(() => {
    switch (this.mode()) {
      case 'PICKED': return new Set(this.cfg().lights);
      case 'UNASSIGNED': {
        const following = new Set((this.snap()?.outputFollowing ?? []).map(i => 'control:' + i));
        return new Set(this.lightKeys().filter(k => !following.has(k)));
      }
      default: return new Set(this.lightKeys());
    }
  });

  readonly allShown = computed(() => this.lightKeys().every(k => this.shownPicks().has(k)));

  /** Picked starts from what the previous mode showed when nothing was picked yet. */
  setMode(mode: LightsMode): void {
    const lights = mode === 'PICKED' && !this.cfg().lights.length ? [...this.shownPicks()] : this.cfg().lights;
    this.patch({ lightsMode: mode, lights });
  }

  /** A click toggles one light, starting from what the current mode shows. */
  toggle(key: string): void {
    const picks = new Set(this.shownPicks());
    if (picks.has(key)) picks.delete(key);
    else picks.add(key);
    this.patch({ lightsMode: 'PICKED', lights: this.lightKeys().filter(k => picks.has(k)) });
  }

  /** Picks every light, to click away the ones to leave out. */
  pickAll(): void { this.patch({ lightsMode: 'PICKED', lights: this.lightKeys() }); }

  /** Picks no light, to click only the wanted ones. */
  pickNone(): void { this.patch({ lightsMode: 'PICKED', lights: [] }); }

  patch(part: Partial<VisualizerConfig>): void {
    this.configChange.emit({ ...this.cfg(), ...part });
  }

  setWhen(when: When): void { this.patch({ when }); }

  readonly sourceKey = sourceKey;

  /** The add menu: outputs, inputs, running apps, and whatever plays loudest; what is already listed is grayed. */
  readonly addOptions = computed<SelectOption[]>(() => {
    const taken = new Set(this.cfg().sources.map(sourceKey));
    const st = this.status();
    const opt = (value: string, label: string, group?: string, icon?: string | null): SelectOption =>
      ({ value, label, group, icon, disabled: taken.has(value) });
    return [
      opt('out:', withName('Default output', st?.defaultOutput), 'Outputs'),
      ...(this.integrations.outputDevices.value() ?? []).map(d => opt(`out:${d.id}`, d.name, 'Outputs')),
      opt('in:', withName('Default input', st?.defaultInput), 'Inputs'),
      ...(this.integrations.inputDevices.value() ?? []).map(d => opt(`in:${d.id}`, d.name, 'Inputs')),
      ...this.integrations.processItems().map(p => opt(`app:${p.key}`, p.label, 'Apps', p.icon)),
      opt('any', 'Whatever plays loudest'),
    ];
  });

  refreshLists(): void {
    this.integrations.refreshProcesses();
    this.integrations.outputDevices.reload();
    this.integrations.inputDevices.reload();
  }

  add(key: string): void {
    if (key) this.patch({ sources: [...this.cfg().sources, sourceOf(key)] });
    this.addRound.update(n => n + 1);
  }

  move(i: number, by: number): void {
    const sources = [...this.cfg().sources];
    const j = i + by;
    if (j < 0 || j >= sources.length) return;
    [sources[i], sources[j]] = [sources[j], sources[i]];
    this.patch({ sources });
  }

  remove(i: number): void { this.patch({ sources: this.cfg().sources.filter((_, k) => k !== i) }); }

  sourceLabel(s: VisualizerSource): string {
    const st = this.status();
    switch (s.kind) {
      case 'OUTPUT':
        return s.device ? deviceName(this.integrations.outputDevices.value(), s.device) : withName('Default output', st?.defaultOutput);
      case 'INPUT':
        return s.device ? deviceName(this.integrations.inputDevices.value(), s.device) : withName('Default input', st?.defaultInput);
      case 'APP':
        return s.app ?? '';
      default:
        return 'Whatever plays loudest';
    }
  }

  appIcon(s: VisualizerSource): string | null {
    return s.kind === 'APP' ? this.integrations.processItems().find(p => p.key === s.app)?.icon ?? null : null;
  }

  kindIcon(s: VisualizerSource): IconName {
    switch (s.kind) {
      case 'OUTPUT': return 'volume';
      case 'INPUT': return 'mic';
      case 'APP': return 'window';
      default: return 'wave';
    }
  }

  isListening(s: VisualizerSource): boolean {
    const l = this.status()?.listening;
    return !!l && sourceKey(l) === sourceKey(s);
  }

  isPreset(p: Preset): boolean {
    const c = this.cfg();
    if (c.style !== p.style) return false;
    if (p.style === 'RAINBOW') return true;
    const same = (a?: string, b?: string) => (a ?? '').toUpperCase() === (b ?? '').toUpperCase();
    return same(c.highColor, p.high) && (p.style === 'PULSE' || same(c.lowColor, p.low));
  }

  /** A preset changes only the look; switching it on when it was off, as picking one means wanting to see it. */
  applyPreset(p: Preset): void {
    const c = this.cfg();
    this.patch({
      style: p.style,
      lowColor: p.low ?? c.lowColor,
      highColor: p.high ?? c.highColor,
      when: c.when === 'OFF' ? 'PLAYING' : c.when,
    });
  }

  presetSwatch(p: Preset): string {
    if (p.style === 'RAINBOW') return 'linear-gradient(90deg, #FF0000, #FFD000, #00FF40, #00A0FF, #A000FF)';
    if (p.style === 'PULSE') return p.high ?? DEFAULT_HIGH;
    return `linear-gradient(90deg, ${p.low}, ${p.high})`;
  }
}

function withName(label: string, name?: string | null): string {
  return name ? `${label} (${name})` : label;
}

function deviceName(devices: { id: string; name: string }[] | undefined, id: string): string {
  return devices?.find(d => d.id === id)?.name ?? id;
}
