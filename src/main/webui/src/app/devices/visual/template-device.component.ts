import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, output, signal } from '@angular/core';
import { Subscription } from 'rxjs';
import { MidiTemplateService } from '../../services/midi-template.service';
import { pictureUrl } from '../../features/template-builder/template-model';
import { DeviceStateService } from '../../services/device-state.service';
import { DeviceCapabilitiesService } from '../../services/device-capabilities.service';
import { PcKnobComponent } from './pc-knob.component';
import { IconComponent, IconName, isIconName } from '../../ui/icon/icon.component';
import { PcFaderComponent } from './pc-fader.component';
import { analogPct } from './device-visual.util';
import { ControlClick, ControlKind } from './control-click';
import { DeviceLayout } from '../../models/generated/backend.types';

/**
 * A layout drawn without a device: the template builder's canvas, so a template looks the same while it is edited.
 * `values` are the controls' raw positions (0–255) by index; `rings` the knobs and encoders that have an LED ring.
 */
export interface TemplatePreview {
  layout: DeviceLayout;
  pictures: (string | null)[];
  rings: number[];
  values?: Record<number, number>;
  /** Lit lights by index: on or blink. */
  lights?: Record<number, string>;
}

/** One layout item, placed in pixels. */
interface ItemVM {
  id: string;
  kind: string;
  index: number;
  label: string;
  /** A knob or encoder with an LED ring around it (a level output of its own). */
  ring: boolean;
  /** How many of the ring's LEDs are lit: what the device was last sent, not the control's position. */
  litLeds: number;
  /** The ring's LEDs: where each sits and how large it is drawn. */
  leds: RingLed[];
  icon: IconName | null;
  hideLabel: boolean;
  /** The control's own color, as it looks unlit; null draws it in the app's gray. */
  buttonColor: string | null;
  /** The color its light shows when lit; null lights it in the accent color. */
  lightColor: string | null;
  /** Whether the device was told to light it: on, blink, or null for off. */
  lit: 'on' | 'blink' | null;
  left: number;
  top: number;
  width: number;
  height: number;
  rotation: number;
  pct: number;
  clickKind: ControlKind | null;
  selected: boolean;
}

/** Something printed on the device around its controls, placed in pixels. */
interface DecorationVM {
  kind: string;
  index: number;
  text: string;
  color: string | null;
  /** The text's font size in pixels. */
  fontSize: number;
  justify: string;
  left: number;
  top: number;
  width: number;
  height: number;
  rotation: number;
}

/** A template device's descriptor kind: `midi-template:<template id>` (TemplateDescriptorFactory.KIND_PREFIX). */
const TEMPLATE_KIND = 'midi-template:';

/** How tall the drawing is, relative to the fader height the other renderers are given. */
const HEIGHT_PER_FADER = 2.4;
/**
 * Pixels per layout unit the drawing is laid out at. The whole drawing is then zoomed to the size it is shown at, so it
 * looks the same at every size: the builder's canvas, Home and the control page show the same picture.
 */
const BASE_SCALE = 3;
/** A ring's LEDs without a count of its own: a Mackie V-Pot ring. */
const RING_LEDS = 11;

interface RingLed { x: number; y: number; r: number }

/** The LEDs a ring of `count` lights for a level (0–255), filled from the left. */
function litLeds(level: number, count: number): number {
  return level <= 0 ? 0 : Math.max(1, Math.round(level * count / 255));
}

/** A ring's LED count: its own (3–32, as the template validator allows), else a V-Pot's. */
function ledCount(count: number | undefined | null): number {
  return count ? Math.max(3, Math.min(32, Math.round(count))) : RING_LEDS;
}

function hexOrNull(color: string | undefined | null): string | null {
  return color && /^#[0-9a-f]{6}$/i.test(color) ? color : null;
}

function lightState(state: string | undefined): 'on' | 'blink' | null {
  return state === 'on' || state === 'blink' ? state : null;
}

const ringCache = new Map<number, RingLed[]>();

/** `count` LEDs on a 270° arc from bottom left to bottom right, smaller when they sit closer together. */
function ringLayout(count: number): RingLed[] {
  let leds = ringCache.get(count);
  if (!leds) {
    const r = Math.min(4.2, 44 * (270 / (count - 1)) * Math.PI / 180 * 0.38);
    leds = Array.from({ length: count }, (_, i) => {
      const angle = (-135 + i * 270 / (count - 1)) * Math.PI / 180;
      return { x: 44 * Math.sin(angle), y: -44 * Math.cos(angle), r };
    });
    ringCache.set(count, leds);
  }
  return leds;
}

/**
 * Draws a device from its template layout: every control where the template puts it, as a fader, knob, wheel, pad,
 * display or light, scaled to fit. Emits the same {@link ControlClick} contract as the other renderers; a display or a
 * light of its own opens as an output.
 */
@Component({
  selector: 'pc-template-device',
  host: { '[class.picking]': 'selectedKind() !== null' },
  standalone: true,
  imports: [NgTemplateOutlet, PcKnobComponent, PcFaderComponent, IconComponent],
  template: `
    @if (layout(); as l) {
      <div class="chassis" [class.flat]="flat()" [class.bare]="bare()" [style.zoom]="zoom()">
        <div class="surface" [style.width.px]="l.width * base" [style.height.px]="l.height * base">
          @for (d of decorations(); track $index) {
            <div [class]="'deco deco-' + d.kind" aria-hidden="true"
                 [style.left.px]="d.left" [style.top.px]="d.top" [style.width.px]="d.width" [style.height.px]="d.height"
                 [style.transform]="d.rotation ? 'rotate(' + d.rotation + 'deg)' : null"
                 [style.color]="d.color" [style.justify-content]="d.justify">
              @if (d.kind === 'text') {
                <span [style.font-size.px]="d.fontSize">{{ d.text }}</span>
              } @else if (d.kind === 'image' && pictures()[d.index]; as src) {
                <img [src]="src" alt="">
              }
            </div>
          }
          @for (it of items(); track it.id) {
            <div class="item" [class]="'item kind-' + it.kind" [class.clickable]="!!it.clickKind" [class.selected]="it.selected" [class.capped]="!!it.buttonColor" [style.--cap]="it.buttonColor"
                 [class.lit]="it.lit === 'on'" [class.blink]="it.lit === 'blink'" [style.--light]="it.lightColor"
                 [style.left.px]="it.left" [style.top.px]="it.top" [style.width.px]="it.width" [style.height.px]="it.height"
                 [style.transform]="it.rotation ? 'rotate(' + it.rotation + 'deg)' : null"
                 [attr.role]="it.clickKind ? 'button' : null" [attr.tabindex]="it.clickKind ? 0 : null"
                 [attr.aria-label]="it.clickKind ? 'Configure ' + it.label : it.label" [title]="it.label"
                 (click)="click(it, false, $event)" (contextmenu)="click(it, true, $event)"
                 (keydown.enter)="click(it, false, $event)">
              @switch (it.kind) {
                @case ('fader') {
                  <pc-fader [value]="it.pct" [width]="it.width" [height]="it.height"></pc-fader>
                }
                @case ('knob') { <ng-container *ngTemplateOutlet="dial; context: { $implicit: it }"></ng-container> }
                @case ('encoder') { <ng-container *ngTemplateOutlet="dial; context: { $implicit: it }"></ng-container> }
                @case ('wheel') { <div class="wheel"><div class="wheel-dimple"></div></div> }
                @case ('display') { <div class="screen mono"></div> }
                @case ('segmentDisplay') { <div class="screen segments mono"></div> }
                @case ('led') { <div class="led"></div> }
                @default {
                  @if (it.hideLabel) {
                  } @else if (it.icon) {
                    <pc-icon class="pad-icon" [name]="it.icon" [size]="iconSize(it)" [strokeWidth]="2"></pc-icon>
                  } @else if (showLabels() && it.height >= 12) {
                    <span class="pad-label" [style.font-size.px]="labelSize(it)">{{ it.label }}</span>
                  }
                }
              }
            </div>
          }
        </div>
      </div>
    }

    <!-- A knob or encoder has no light of its own; one with an LED ring shows the ring's LEDs around it. -->
    <ng-template #dial let-it>
      @if (it.ring) {
        <div class="ringed" [style.width.px]="minSide(it)" [style.height.px]="minSide(it)">
          <svg class="led-ring" viewBox="-50 -50 100 100" aria-hidden="true">
            @for (led of it.leds; track $index) {
              <circle [attr.cx]="led.x" [attr.cy]="led.y" [attr.r]="led.r" [class.lit]="$index < it.litLeds"></circle>
            }
          </svg>
          <pc-knob [value]="it.pct" [size]="minSide(it) * 0.62" [off]="true" [glow]="false"></pc-knob>
        </div>
      } @else {
        <pc-knob [value]="it.pct" [size]="minSide(it)" [off]="true" [glow]="false"></pc-knob>
      }
    </ng-template>
  `,
  styles: [`
    :host { display: inline-block; }
    .chassis {
      background: linear-gradient(180deg, #121419, #0C0D11); border: 1px solid var(--line);
      border-radius: var(--r-chassis); padding: 10px; box-shadow: var(--sh-chassis);
    }
    .chassis.flat { box-shadow: 0 18px 50px rgba(0,0,0,0.5); }
    .chassis.bare { padding: 0; border: none; border-radius: 0; box-shadow: none; background: none; }
    .surface { position: relative; }
    .item { position: absolute; display: flex; align-items: center; justify-content: center; border-radius: 6px; outline: none; }
    .item.clickable { cursor: pointer; }
    .item.clickable:focus-visible { box-shadow: 0 0 0 2px var(--accent-border-2); }
    /* Picking a control (the control page's rail), as on a PCPanel: the selected one is boxed in amber around the whole
       control, the others outlined on hover. */
    /* A control of its own color: its border, a tint, and its name or icon in that color. */
    .item.capped.kind-button, .item.capped.kind-pad {
      border-color: color-mix(in srgb, var(--cap) 50%, var(--raised-line)); background-color: color-mix(in srgb, var(--cap) 14%, var(--raised));
    }
    .item.capped .pad-label, .item.capped .pad-icon { color: color-mix(in srgb, var(--cap) 75%, #fff); }
    /* A lit light glows in its light's color (the accent when it has none), as the device shows it. */
    .item.lit.kind-button, .item.lit.kind-pad, .item.blink.kind-button, .item.blink.kind-pad {
      border-color: var(--light, var(--accent)); background-color: color-mix(in srgb, var(--light, var(--accent)) 30%, var(--raised));
      box-shadow: 0 0 10px color-mix(in srgb, var(--light, var(--accent)) 55%, transparent);
    }
    .item.lit .pad-label, .item.lit .pad-icon, .item.blink .pad-label, .item.blink .pad-icon { color: #fff; }
    .item.lit .led, .item.blink .led { background: var(--light, var(--accent)); box-shadow: 0 0 8px var(--light, var(--accent)); }
    .item.blink { animation: blink 1s steps(1, end) infinite; }
    @keyframes blink { 50% { border-color: var(--raised-line); background-color: var(--raised); box-shadow: none; } }
    .item.selected { outline: 2px solid var(--accent); outline-offset: 3px; box-shadow: 0 0 0 3px var(--accent-tint); background-color: var(--accent-tint); z-index: 1; }
    .item.selected .pad-label, .item.selected .pad-icon { color: var(--accent-text); }
    /* A round control is boxed in a circle, as a button's box follows its rounded corners. */
    .kind-knob, .kind-encoder, .kind-wheel { border-radius: 50%; }
    :host(.picking) .item.clickable:not(.selected):hover { outline: 1px solid var(--line-2); outline-offset: 3px; box-shadow: 0 0 0 3px rgba(255,255,255,0.04); }
    .kind-button, .kind-pad {
      background: var(--raised); border: 1px solid var(--raised-line); overflow: hidden;
    }
    .kind-button:hover, .kind-pad:hover, .kind-touch:hover { border-color: var(--accent-border-2); }
    .kind-touch { background: rgba(255,255,255,0.04); border: 1px solid var(--raised-line); }
    .ringed { position: relative; display: flex; align-items: center; justify-content: center; }
    .led-ring { position: absolute; inset: 0; width: 100%; height: 100%; overflow: visible; }
    .led-ring circle { fill: #2A2E37; }
    .led-ring circle.lit { fill: #FF6A3D; filter: drop-shadow(0 0 2px rgba(255,106,61,0.8)); }
    .pad-icon { color: #8A909B; display: flex; }
    .pad-label {
      font-family: var(--font-mono); font-size: 8.5px; letter-spacing: 0.03em; color: #8A909B;
      white-space: nowrap; overflow: hidden; text-overflow: ellipsis; padding: 0 2px;
    }
    .wheel {
      width: 100%; height: 100%; border-radius: 50%; position: relative;
      background: radial-gradient(circle at 50% 40%, #2A2E37, #15171C 70%); border: 1px solid var(--raised-line);
    }
    .wheel-dimple { position: absolute; width: 14%; height: 14%; left: 63%; top: 18%; border-radius: 50%; background: #0C0D11; }
    .screen { width: 100%; height: 100%; border-radius: 4px; background: #0A1A12; border: 1px solid #1E2A22; }
    .screen.segments { background: #160C08; border-color: #2A1A12; }
    .led { width: 60%; height: 60%; border-radius: 50%; background: #2A2E37; }
    /* What is printed on the device: under the controls, never picked. */
    .deco { position: absolute; pointer-events: none; display: flex; align-items: center; justify-content: center; box-sizing: border-box; }
    .deco-text { color: #8A909B; white-space: nowrap; overflow: hidden; line-height: 1; font-family: var(--font-sans, inherit); letter-spacing: 0.03em; }
    .deco-image img { width: 100%; height: 100%; object-fit: contain; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TemplateDeviceComponent {
  private readonly state = inject(DeviceStateService);
  private readonly capsService = inject(DeviceCapabilitiesService);
  readonly serial = input<string>('');
  /** Draws this layout instead of the device's (the template builder). */
  readonly preview = input<TemplatePreview | null>(null);
  /** The drawing's width in pixels; without one its height follows `faderHeight`. */
  readonly width = input<number | null>(null);
  /** Only the surface: no chassis around it (the builder draws its own frame). */
  readonly bare = input<boolean>(false);
  readonly showLabels = input<boolean>(true);
  readonly flat = input<boolean>(false);
  readonly faderHeight = input<number>(128);
  readonly selectedKind = input<ControlClick['kind'] | null>(null);
  readonly selectedIndex = input<number>(-1);
  readonly controlClick = output<ControlClick>();

  private readonly templates = inject(MidiTemplateService);
  readonly snap = this.state.snapshotFor(this.serial);
  private readonly caps = this.capsService.forSerial(this.serial);
  readonly layout = computed(() => this.preview()?.layout ?? this.caps.descriptor()?.layout ?? null);
  /** The knobs and encoders with a level output: an LED ring. */
  readonly rings = computed(() => new Set(this.preview()?.rings ?? (this.caps.descriptor()?.analogOutputs ?? []).map(o => o.index)));


  readonly base = BASE_SCALE;
  /** How far the drawing, laid out at {@link BASE_SCALE}, is zoomed to the size it is shown at. */
  readonly zoom = computed(() => this.scale() / BASE_SCALE);

  /** Pixels per layout unit the drawing is shown at. */
  readonly scale = computed(() => {
    const l = this.layout();
    const width = this.width();
    if (l && width && l.width > 0) return width / l.width;
    return l && l.height > 0 ? (this.faderHeight() * HEIGHT_PER_FADER) / l.height : 1;
  });

  /** The template's pictures by decoration index: kept in the template, not in the device's layout, which the save holds. */
  private readonly loadedPictures = signal<(string | null)[]>([]);
  readonly pictures = computed(() => this.preview()?.pictures ?? this.loadedPictures());
  private pictureLoad?: Subscription;
  /** The template and its pictures' fingerprints: changes only when a picture does, not with every device snapshot. */
  private readonly pictureKey = computed(() => {
    if (this.preview()) return '';
    const kind = this.caps.descriptor()?.deviceKindId ?? '';
    const pictures = (this.layout()?.decorations ?? []).filter(d => d.kind === 'image').map(d => `${d.index}:${d.picture}`);
    return kind.startsWith(TEMPLATE_KIND) && pictures.length ? `${kind.slice(TEMPLATE_KIND.length)}|${pictures.join(',')}` : '';
  });
  private readonly picturesLoaded = effect(() => {
    const key = this.pictureKey();
    this.pictureLoad?.unsubscribe();
    if (!key) {
      this.loadedPictures.set([]);
      return;
    }
    this.pictureLoad = this.templates.get(key.slice(0, key.indexOf('|'))).subscribe({
      next: t => this.loadedPictures.set((t.layout.decorations ?? []).map(d => d.kind === 'image' ? pictureUrl(d.image) : null)),
      error: () => this.loadedPictures.set([]),
    });
  });

  constructor() {
    inject(DestroyRef).onDestroy(() => this.pictureLoad?.unsubscribe());
  }

  readonly decorations = computed<DecorationVM[]>(() => {
    const l = this.layout();
    const scale = BASE_SCALE;
    return (l?.decorations ?? []).map(d => ({
      kind: d.kind, index: d.index, text: d.text ?? '', color: /^#[0-9A-Fa-f]{6}$/.test(d.color ?? '') ? d.color! : null,
      fontSize: (d.size ? d.size : d.h * 0.8) * scale,
      justify: d.align === 'start' ? 'flex-start' : d.align === 'end' ? 'flex-end' : 'center',
      left: d.x * scale, top: d.y * scale, width: d.w * scale, height: d.h * scale, rotation: d.rotation ?? 0,
    }));
  });

  readonly items = computed<ItemVM[]>(() => {
    const l = this.layout();
    if (!l) return [];
    const s = this.snap();
    const values = this.preview()?.values;
    const lights = this.preview()?.lights ?? s?.outputLights;
    const scale = BASE_SCALE;
    return l.items.map(it => {
      const clickKind = clickKindOf(it.kind);
      return {
        id: it.controlId, kind: it.kind, index: it.index, label: it.label, ring: this.rings().has(it.index), icon: isIconName(it.icon) ? it.icon : null, hideLabel: !!it.hideLabel,
        buttonColor: hexOrNull(it.buttonColor), lightColor: hexOrNull(it.lightColor), lit: lightState(lights?.[it.index]),
        left: it.x * scale, top: it.y * scale, width: it.w * scale, height: it.h * scale, rotation: it.rotation ?? 0,
        pct: analogPct(values ? values[it.index] : s?.analogValues?.[it.index]),
        litLeds: litLeds(s?.outputLevels?.[it.index] ?? 0, ledCount(it.ringLeds)),
        leds: ringLayout(ledCount(it.ringLeds)),
        clickKind,
        selected: !!clickKind && clickKind === this.selectedKind() && it.index === this.selectedIndex(),
      };
    });
  });

  /**
   * A label's font size at the drawing's base scale: as large as fits the button, 6–12 px. A glyph of the mono font is
   * 0.60 em wide plus 0.03 em letter spacing; the rest of 0.66 keeps it clear of rounding, and 8 px is the label's padding
   * and the button's border.
   */
  labelSize(it: ItemVM): number {
    const chars = Math.max(it.label?.length ?? 1, 1);
    return Math.max(6, Math.min(12, it.height * 0.5, (it.width - 8) / (chars * 0.66)));
  }

  /** An icon's size: most of the button's height, kept inside its width. */
  iconSize(it: ItemVM): number {
    return Math.max(8, Math.round(Math.min(it.height * 0.6, it.width * 0.6)));
  }

  minSide(it: ItemVM): number {
    return Math.min(it.width, it.height);
  }

  click(it: ItemVM, contextClicked: boolean, event: Event): void {
    if (!it.clickKind) return;
    if (contextClicked) event.preventDefault();
    this.controlClick.emit({ kind: it.clickKind, index: it.index, contextClicked, event });
  }
}

/** The control-page kind of a layout item, or null for one that only shows something. */
function clickKindOf(kind: string): ControlKind | null {
  switch (kind) {
    case 'fader': return 'slider';
    case 'knob': case 'encoder': case 'wheel': return 'dial';
    case 'button': case 'touch': case 'pad': return 'button';
    case 'display': case 'segmentDisplay': case 'led': return 'output';
    default: return null;
  }
}
