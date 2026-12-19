import { ChangeDetectionStrategy, Component, computed, inject, input, output } from '@angular/core';
import { DeviceStateService } from '../../services/device-state.service';
import { DeviceCapabilitiesService } from '../../services/device-capabilities.service';
import { PcKnobComponent } from './pc-knob.component';
import { PcFaderComponent } from './pc-fader.component';
import { analogPct } from './device-visual.util';
import { ControlClick, ControlKind } from './control-click';

/** One layout item, placed in pixels. */
interface ItemVM {
  id: string;
  kind: string;
  index: number;
  label: string;
  left: number;
  top: number;
  width: number;
  height: number;
  rotation: number;
  pct: number;
  clickKind: ControlKind | null;
  selected: boolean;
}

/** How tall the drawing is, relative to the fader height the other renderers are given. */
const HEIGHT_PER_FADER = 2.4;

/**
 * Draws a device from its template layout: every control where the template puts it, as a fader, knob, wheel, pad,
 * display or light, scaled to fit. Emits the same {@link ControlClick} contract as the other renderers; a display or a
 * light of its own opens as an output.
 */
@Component({
  selector: 'pc-template-device',
  standalone: true,
  imports: [PcKnobComponent, PcFaderComponent],
  template: `
    @if (layout(); as l) {
      <div class="chassis" [class.flat]="flat()">
        <div class="surface" [style.width.px]="l.width * scale()" [style.height.px]="l.height * scale()">
          @for (it of items(); track it.id) {
            <div class="item" [class]="'item kind-' + it.kind" [class.clickable]="!!it.clickKind" [class.selected]="it.selected"
                 [style.left.px]="it.left" [style.top.px]="it.top" [style.width.px]="it.width" [style.height.px]="it.height"
                 [style.transform]="it.rotation ? 'rotate(' + it.rotation + 'deg)' : null"
                 [attr.role]="it.clickKind ? 'button' : null" [attr.tabindex]="it.clickKind ? 0 : null"
                 [attr.aria-label]="it.clickKind ? 'Configure ' + it.label : it.label" [title]="it.label"
                 (click)="click(it, false, $event)" (contextmenu)="click(it, true, $event)"
                 (keydown.enter)="click(it, false, $event)">
              @switch (it.kind) {
                @case ('fader') {
                  <pc-fader [value]="it.pct" [width]="it.width" [height]="it.height" [selected]="it.selected"></pc-fader>
                }
                @case ('knob') { <pc-knob [value]="it.pct" [size]="minSide(it)" [selected]="it.selected"></pc-knob> }
                @case ('encoder') { <pc-knob [value]="it.pct" [size]="minSide(it)" [selected]="it.selected"></pc-knob> }
                @case ('wheel') { <div class="wheel"><div class="wheel-dimple"></div></div> }
                @case ('display') { <div class="screen mono"></div> }
                @case ('segmentDisplay') { <div class="screen segments mono"></div> }
                @case ('led') { <div class="led"></div> }
                @default {
                  @if (showLabels() && it.height >= 12) { <span class="pad-label">{{ it.label }}</span> }
                }
              }
            </div>
          }
        </div>
      </div>
    }
  `,
  styles: [`
    :host { display: inline-block; }
    .chassis {
      background: linear-gradient(180deg, #121419, #0C0D11); border: 1px solid var(--line);
      border-radius: var(--r-chassis); padding: 20px; box-shadow: var(--sh-chassis);
    }
    .chassis.flat { box-shadow: 0 18px 50px rgba(0,0,0,0.5); }
    .surface { position: relative; }
    .item { position: absolute; display: flex; align-items: center; justify-content: center; border-radius: 6px; outline: none; }
    .item.clickable { cursor: pointer; }
    .item.clickable:focus-visible { box-shadow: 0 0 0 2px var(--accent-border-2); }
    .kind-button, .kind-pad {
      background: var(--raised); border: 1px solid var(--raised-line); overflow: hidden;
    }
    .kind-button:hover, .kind-pad:hover, .kind-touch:hover { border-color: var(--accent-border-2); }
    .kind-button.selected, .kind-pad.selected, .kind-touch.selected { border-color: var(--accent); }
    .kind-touch { background: rgba(255,255,255,0.04); border: 1px solid var(--raised-line); }
    .pad-label {
      font-family: var(--font-mono); font-size: 8.5px; letter-spacing: 0.03em; color: #8A909B;
      white-space: nowrap; overflow: hidden; text-overflow: ellipsis; padding: 0 3px;
    }
    .wheel {
      width: 100%; height: 100%; border-radius: 50%; position: relative;
      background: radial-gradient(circle at 50% 40%, #2A2E37, #15171C 70%); border: 1px solid var(--raised-line);
    }
    .kind-wheel.selected .wheel { border-color: var(--accent); }
    .wheel-dimple { position: absolute; width: 14%; height: 14%; left: 63%; top: 18%; border-radius: 50%; background: #0C0D11; }
    .screen { width: 100%; height: 100%; border-radius: 4px; background: #0A1A12; border: 1px solid #1E2A22; }
    .screen.segments { background: #160C08; border-color: #2A1A12; }
    .led { width: 60%; height: 60%; border-radius: 50%; background: #2A2E37; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TemplateDeviceComponent {
  private readonly state = inject(DeviceStateService);
  private readonly capsService = inject(DeviceCapabilitiesService);
  readonly serial = input.required<string>();
  readonly showLabels = input<boolean>(true);
  readonly flat = input<boolean>(false);
  readonly faderHeight = input<number>(128);
  readonly selectedKind = input<ControlClick['kind'] | null>(null);
  readonly selectedIndex = input<number>(-1);
  readonly controlClick = output<ControlClick>();

  readonly snap = this.state.snapshotFor(this.serial);
  private readonly caps = this.capsService.forSerial(this.serial);
  readonly layout = computed(() => this.caps.descriptor()?.layout ?? null);
  readonly scale = computed(() => {
    const l = this.layout();
    return l && l.height > 0 ? (this.faderHeight() * HEIGHT_PER_FADER) / l.height : 1;
  });

  readonly items = computed<ItemVM[]>(() => {
    const l = this.layout();
    if (!l) return [];
    const s = this.snap();
    const scale = this.scale();
    return l.items.map(it => {
      const clickKind = clickKindOf(it.kind);
      return {
        id: it.controlId, kind: it.kind, index: it.index, label: it.label,
        left: it.x * scale, top: it.y * scale, width: it.w * scale, height: it.h * scale, rotation: it.rotation ?? 0,
        pct: analogPct(s?.analogValues?.[it.index]),
        clickKind,
        selected: !!clickKind && clickKind === this.selectedKind() && it.index === this.selectedIndex(),
      };
    });
  });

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
