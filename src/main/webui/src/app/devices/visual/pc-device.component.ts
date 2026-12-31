import { ChangeDetectionStrategy, Component, computed, inject, input, output } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { DeviceStateService } from '../../services/device-state.service';
import { DeviceCapabilitiesService } from '../../services/device-capabilities.service';
import { BanksVM, controlBanks, slotCommands } from '../../services/banks';
import { BankTagComponent } from './bank-tag.component';
import { AssignmentChipsService, ChipVM } from './assignment-chips.service';
import { LightingConfig } from '../../models/generated/backend.types';
import { PcKnobComponent } from './pc-knob.component';
import { PcFaderComponent } from './pc-fader.component';
import { PcLogoComponent } from './pc-logo.component';
import { analogPct, controlVisual, knobColor, ledScreenColor } from './device-visual.util';
import { resolveVolGrad } from '../pcpanel/lighting-animation';
import { ControlClick, ControlKind } from './control-click';
import { labelGap, panelDesign, panelRows } from '../designs/panel-design';

export type { ControlClick, ControlKind } from './control-click';

interface KnobVM { index: number; label: string; pct: number; color: string; off: boolean; selected: boolean; chips: ChipVM[]; banks: BanksVM | null; anim: string; dur: string; bmin: number; }
interface FaderVM { index: number; position: number; label: string; pct: number; colors: string[]; labelColor: string; off: boolean; selected: boolean; chips: ChipVM[]; banks: BanksVM | null; anim: string; dur: string; bmin: number; }

/** Whether a screen color (already through `ledScreenColor`) is dark enough to draw the control as unlit. */
function nearBlack(hex: string): boolean {
  const m = /^#?([0-9a-f]{6})$/i.exec(hex || '');
  if (!m) return false;
  const n = parseInt(m[1], 16);
  return (0.299 * (n >> 16 & 255) + 0.587 * (n >> 8 & 255) + 0.114 * (n & 255)) < 8;
}

/**
 * The on-screen device — the focal point of the editor. Renders the live
 * snapshot (knob positions, LED colors, animation) on the model's design and
 * emits a {@link ControlClick} when a control is clicked or right-clicked.
 */
@Component({
  selector: 'pc-device',
  host: { '[class.picking]': 'selectedKind() !== null || picks() !== null', '[class.picking-lights]': 'picks() !== null', '[style.--knob-size.px]': 'knobSize()' },
  standalone: true,
  imports: [BankTagComponent, NgTemplateOutlet, PcKnobComponent, PcFaderComponent, PcLogoComponent],
  template: `
    @if (snap(); as s) {
      <div class="chassis" [class.flat]="flat()" [style.width.px]="design().layout.width" [style.padding-bottom.px]="placed().below">
        @for (row of placed().rows; track $index) {
          <div class="row" [style.margin-top.px]="row.gap">
            @for (p of row.places; track p.control.id) {
              <div class="place" [style.margin-left.px]="p.gap" [style.width.px]="p.width">
                @if (knobs().get(p.control.id); as k) {
                  <ng-container [ngTemplateOutlet]="knobTpl" [ngTemplateOutletContext]="{ $implicit: k, control: p.control }"></ng-container>
                } @else if (faders().get(p.control.id); as f) {
                  <div class="slot fader-slot" [style.gap.px]="gapOf(p.control)" role="button" tabindex="0" [attr.aria-label]="'Configure ' + f.label" [class.picked]="picks() ? vis('slider:' + f.position) : f.selected"
                       (click)="emit('slider', f.index, false, $event)" (contextmenu)="emit('slider', f.index, true, $event)"
                       (keydown.enter)="emit('slider', f.index, false, $event)" (keydown.space)="emit('slider', f.index, false, $event); $event.preventDefault()">
                    <span class="s-label" [style.line-height.px]="p.control.labelRect?.h" [class.picked]="vis('label:' + f.position)"
                          (click)="pickLabel(f.position, $event)" [class.lit]="!f.off" [style.--led]="f.labelColor">{{ f.label }}</span>
                    <pc-fader [value]="f.pct" [colors]="f.colors" [off]="f.off"
                              [width]="p.control.rect.w" [height]="p.control.rect.h" [animClass]="f.anim" [animDuration]="f.dur" [breathMin]="f.bmin"></pc-fader>
                    @if (showChips() && (f.chips.length || f.banks)) {
                      <div class="chips">
                        <pc-bank-tag [serial]="serial()" [index]="f.index"></pc-bank-tag>
                        @for (c of f.chips; track $index) {
                          <span class="chip" [class.base]="c.baseLayer" [attr.title]="c.baseLayer ? c.all + (c.more ? '\n' : ' · ') + 'from base layer — click to edit there' : c.all" (click)="chipClick(f.index, c, $event)">
                            @if (c.tag) { <span class="chip-tag">{{ c.tag }}</span> }
                            @if (c.icon) { <img class="chip-ico" [src]="c.icon" alt=""> }
                            <span class="chip-txt">{{ c.label }}</span>@if (c.more) { <span class="chip-more">+{{ c.more }}</span> }
                          </span>
                        }
                      </div>
                    }
                  </div>
                } @else if (p.control.kind === 'litLogo' && hasLogo()) {
                  <div class="logo-wrap" role="button" tabindex="0" aria-label="Configure logo lighting" [class.picked]="picks() ? vis('logo') : selectedKind() === 'logo'"
                       (click)="emit('logo', 0, false, $event)" (contextmenu)="emit('logo', 0, true, $event)"
                       (keydown.enter)="emit('logo', 0, false, $event)" (keydown.space)="emit('logo', 0, false, $event); $event.preventDefault()">
                    <pc-logo [width]="p.control.rect.w" [height]="p.control.rect.h" [color]="logo().color" [off]="logo().off" [animClass]="logo().anim"
                             [animDuration]="logo().dur" [breathMin]="logo().bmin"></pc-logo>
                  </div>
                }
              </div>
            }
          </div>
        }
      </div>
    }

    <ng-template #knobTpl let-k let-control="control">
      <div class="slot knob-slot" [style.gap.px]="gapOf(control)" role="button" tabindex="0" [attr.aria-label]="'Configure ' + k.label" [class.picked]="picks() ? vis('knob:' + k.index) : k.selected"
           (click)="emit('dial', k.index, false, $event)" (contextmenu)="emit('dial', k.index, true, $event)"
           (keydown.enter)="emit('dial', k.index, false, $event)" (keydown.space)="emit('dial', k.index, false, $event); $event.preventDefault()">
        <pc-knob [value]="k.pct" [color]="k.color" [off]="k.off" [size]="control.rect.w"
                 [animClass]="k.anim" [animDuration]="k.dur" [breathMin]="k.bmin"></pc-knob>
        @if (showLabels()) { <span class="k-label" [style.line-height.px]="control.labelRect?.h">{{ k.label }}</span> }
        @if (showChips() && (k.chips.length || k.banks)) {
          <div class="chips">
            <pc-bank-tag [serial]="serial()" [index]="k.index"></pc-bank-tag>
                    @for (c of k.chips; track $index) {
              <span class="chip" [class.base]="c.baseLayer" [attr.title]="c.baseLayer ? c.all + (c.more ? '\n' : ' · ') + 'from base layer — click to edit there' : c.all" (click)="chipClick(k.index, c, $event)">
                @if (c.tag) { <span class="chip-tag">{{ c.tag }}</span> }
                @if (c.icon) { <img class="chip-ico" [src]="c.icon" alt=""> }
                <span class="chip-txt">{{ c.label }}</span>@if (c.more) { <span class="chip-more">+{{ c.more }}</span> }
              </span>
            }
          </div>
        }
      </div>
    </ng-template>
  `,
  styles: [`
    :host { display: inline-block; }
    .chassis {
      background: linear-gradient(180deg, var(--dev-top), var(--dev-bottom)); border: 1px solid var(--line); color: var(--text-1);
      border-radius: var(--r-chassis); box-shadow: var(--sh-chassis);
      display: flex; flex-direction: column; box-sizing: content-box;
    }
    .chassis.flat { box-shadow: 0 18px 50px var(--shade); }
    .row { display: flex; }
    .place { flex: none; display: flex; flex-direction: column; align-items: center; }
    /* As high as its row, so that the room under a control is that control's to click on. */
    .place .slot { flex: 1 0 auto; }
    .slot { display: flex; flex-direction: column; align-items: center; cursor: pointer; outline: none; border-radius: 10px; }
    .slot:focus-visible, .logo-wrap:focus-visible { outline: none; box-shadow: 0 0 0 2px var(--accent-border-2); }
    .logo-wrap { outline: none; border-radius: 10px; }
    /* Picking a control (the control page's rail): the selected one is boxed, the others outlined on hover. */
    :host(.picking) .knob-slot.picked, :host(.picking) .knob-slot:hover {
      border-radius: 14px; padding: 10px 30px 12px; margin: -10px -30px -12px;
    }
    /* While picking, a chip stays inside its control's box: the knob's plus its side padding, the slider's 65px
       plus its 8px outline offset on either side. */
    :host(.picking) .knob-slot .chip { max-width: calc(var(--knob-size) + 52px); box-sizing: border-box; }
    :host(.picking) .fader-slot .chip { max-width: 77px; box-sizing: border-box; }
    :host(.picking) .knob-slot.picked { box-shadow: 0 0 0 2px var(--accent); background: var(--accent-tint); }
    :host(.picking) .knob-slot.picked .k-label { color: var(--accent-text); }
    :host(.picking) .fader-slot.picked { box-shadow: 0 0 0 8px var(--accent-tint); outline: 2px solid var(--accent); outline-offset: 8px; background: var(--accent-tint); border-radius: 8px; }
    :host(.picking) .logo-wrap.picked, :host(.picking) .logo-wrap:hover { border-radius: 14px; padding: 8px; margin: -8px; }
    :host(.picking) .logo-wrap.picked { box-shadow: 0 0 0 2px var(--accent); background: var(--accent-tint); }
    :host(.picking) .knob-slot:not(.picked):hover, :host(.picking) .logo-wrap:not(.picked):hover {
      box-shadow: 0 0 0 1px var(--line-2); background: var(--veil-1);
    }
    :host(.picking) .fader-slot:not(.picked):hover { box-shadow: 0 0 0 8px var(--veil-1); outline: 1px solid var(--line-2); outline-offset: 8px; background: var(--veil-1); border-radius: 8px; }
    :host(.picking) .knob-slot:not(.picked):hover .k-label { color: var(--text-1); }
    /* Picking the visualizer's lights, where several are boxed at once: knob boxes stay clear of each other. */
    :host(.picking-lights) .knob-slot.picked, :host(.picking-lights) .knob-slot:hover { padding: 8px 16px 10px; margin: -8px -16px -10px; }
    /* Picking the visualizer's lights: a slider's label is a light of its own, boxed like a control. */
    :host(.picking) .s-label { border-radius: 4px; padding: 1px 4px; margin: -1px -4px; }
    :host(.picking) .s-label.picked { box-shadow: 0 0 0 2px var(--accent); background: var(--accent-tint); }
    .fader-slot { width: 100%; }
    .k-label, .s-label { font-family: var(--font-mono); font-size: 9.5px; letter-spacing: 0.04em; color: var(--dev-print); }
    .s-label { color: var(--text-3); }
    /* A light color is written darker on a light body, in the same hue. */
    .s-label.lit {
      color: light-dark(oklch(from var(--led) min(l, 0.55) c h), var(--led));
      text-shadow: 0 0 9px light-dark(transparent, rgb(from var(--led) r g b / 0.67));
    }
    /* Zero width so a wide chip overflows symmetrically into the inter-control gaps
       instead of widening the slot (and the whole chassis); height is still reserved. */
    .chips { display: flex; flex-direction: column; align-items: center; gap: 4px; width: 0; }
    /* Sliders sit on a tighter pitch than knobs, so cap their chips at 90px. NOTE: this does not yet
       visually clamp — a flex item ignores max-width when its container's inner width is 0 (the width:0
       trick that stops chips widening the chassis), falling back to nowrap max-content. Revisit. */
    .fader-slot .chip { max-width: 90px; }
    .chip {
      display: inline-flex; align-items: center; gap: 4px;
      font-family: var(--font-ui); font-size: 9.5px; color: var(--text-soft); background: var(--raised);
      border: 1px solid var(--raised-line); padding: 2px 7px; border-radius: var(--r-pill); max-width: 120px;
    }
    /* Inherited-from-base-layer chips read as secondary: dashed outline, dimmed, italic label. */
    .chip.base { border-style: dashed; border-color: var(--line-2); background: transparent; opacity: 0.8; }
    .chip.base .chip-txt { font-style: italic; color: var(--text-3); }
    .chip-more { flex: none; font-size: 8.5px; color: var(--text-3); }
    .chip-tag { font-family: var(--font-mono); font-size: 8px; font-weight: 600; letter-spacing: 0.03em; color: var(--accent-fg); flex: none; }
    .chip-ico { width: 12px; height: 12px; border-radius: 3px; object-fit: contain; flex: none; }
    .chip-txt { font-size: 8.5px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; min-width: 0; }
    .logo-wrap { cursor: pointer; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PcDeviceComponent {
  private readonly state = inject(DeviceStateService);
  private readonly capsService = inject(DeviceCapabilitiesService);
  private readonly chips = inject(AssignmentChipsService);

  readonly serial = input.required<string>();
  readonly showLabels = input<boolean>(true);
  readonly showChips = input<boolean>(false);
  readonly flat = input<boolean>(false);
  readonly selectedKind = input<ControlKind | null>(null);
  readonly selectedIndex = input<number>(-1);

  readonly controlClick = output<ControlClick>();
  /**
   * Picking the music visualizer's lights: the ones it uses, as {@code knob:N}, {@code slider:N}, {@code label:N} or
   * {@code logo}. A click toggles one ({@link toggle}) instead of opening it; null is the usual drawing.
   */
  readonly picks = input<ReadonlySet<string> | null>(null);
  readonly toggle = output<string>();

  readonly snap = this.state.snapshotFor(this.serial);
  private readonly caps = this.capsService.forSerial(this.serial);
  /** What it looks like. The debug device-type override comes through the descriptor. */
  readonly design = computed(() => panelDesign(this.caps.descriptor()?.deviceKindId));
  readonly placed = computed(() => panelRows(this.design()));
  readonly gapOf = labelGap;
  readonly knobSize = computed(() => this.design().controls.find(c => c.kind === 'litKnob')?.rect.w ?? 0);
  readonly hasLogo = this.caps.hasLogo;

  private readonly config = computed<LightingConfig | null>(() => this.snap()?.lightingConfig ?? null);

  /** process-name (lowercased) → icon data-URI, for assignment chips. */
  /** Assignment chips for a knob: turn (dial), single-press and double-press, each shown when the
   *  active profile OR the base layer has a command for that slot. */
  private knobChips(i: number): ChipVM[] {
    return this.chips.controlChips(this.snap(), i);
  }

  /** Sliders map only their analog movement, so just the single turn chip (active or base-layer). */
  private faderChips(analogIdx: number): ChipVM[] {
    const prof = this.snap()?.currentProfileSnapshot;
    const base = this.snap()?.baseLayerSnapshot;
    const key = String(analogIdx);
    const chip = this.chips.slotChip(slotCommands(prof, analogIdx, 'dialData', this.snap()?.activeBank), slotCommands(base, analogIdx, 'dialData', this.snap()?.activeBank), {
      activeOverlay: this.chips.overlayIconSrc(prof?.knobSettings?.[key]?.overlayIcon),
      baseOverlay: this.chips.overlayIconSrc(base?.knobSettings?.[key]?.overlayIcon),
    });
    return chip ? [chip] : [];
  }

  /** The knobs by their id in the design. */
  readonly knobs = computed<Map<string, KnobVM>>(() => {
    const s = this.snap();
    const out = new Map<string, KnobVM>();
    if (!s) return out;
    const parts = this.design().controls.filter(c => c.kind === 'litKnob');
    const total = this.caps.knobCount();
    const cfg = this.config();
    for (let i = 0; i < Math.min(total, parts.length); i++) {
      const pct = analogPct(s.analogValues?.[i]);
      // A volume-gradient knob's color is a $VOLGRAD! token resolved against the live value here;
      // a plain color (static / mute-override) passes through unchanged. No light color leaves it empty, so
      // controlVisual uses the UI fallback as is rather than converting it like a light color.
      const raw = knobColor(s.dialColors, i, total, cfg, '');
      const color = resolveVolGrad(raw, pct) ?? raw;
      const vis = controlVisual(color || undefined, cfg, '#2A2E37');
      const off = !color || nearBlack(vis.fill);
      const selected = this.selectedKind() === 'dial' && this.selectedIndex() === i;
      out.set(parts[i].id, {
        index: i, label: parts[i].label, pct,
        color: vis.fill, off, selected,
        chips: this.knobChips(i), banks: controlBanks(s, i),
        anim: vis.animClass, dur: vis.animDuration, bmin: vis.breathMin,
      });
    }
    return out;
  });

  /** The sliders by their id in the design. */
  readonly faders = computed<Map<string, FaderVM>>(() => {
    const s = this.snap();
    const sliders = this.caps.sliders();
    const out = new Map<string, FaderVM>();
    if (!s) return out;
    const parts = this.design().controls.filter(c => c.kind === 'litSlider');
    const cfg = this.config();
    for (let j = 0; j < Math.min(sliders.length, parts.length); j++) {
      const analogIdx = sliders[j].index;
      const segs = (s.sliderColors?.[j] ?? []).map(c => controlVisual(c, cfg, '#2A2E37').fill);
      const first = segs[0] ?? '#2A2E37';
      const vis = controlVisual(s.sliderColors?.[j]?.[0], cfg, '#2A2E37');
      const label = s.sliderLabelColors?.[j];
      const labelColor = label ? ledScreenColor(label) : first;
      const off = (s.sliderColors?.[j] ?? []).every(c => !c) || segs.every(nearBlack);
      out.set(parts[j].id, {
        banks: controlBanks(s, analogIdx), index: analogIdx, position: j, label: parts[j].label, pct: analogPct(s.analogValues?.[analogIdx]),
        colors: segs.length ? segs : ['#2A2E37'], labelColor,
        off, selected: this.selectedKind() === 'slider' && this.selectedIndex() === analogIdx,
        chips: this.faderChips(analogIdx),
        anim: vis.animClass, dur: vis.animDuration, bmin: vis.breathMin,
      });
    }
    return out;
  });

  readonly logo = computed(() => {
    const s = this.snap();
    const cfg = this.config();
    const vis = controlVisual(s?.logoColor, cfg, '#FFB020');
    return { color: vis.fill, off: nearBlack(vis.fill), anim: vis.animClass, dur: vis.animDuration, bmin: vis.breathMin };
  });

  /** Whether the music visualizer uses a light, while picking them. */
  vis(key: string): boolean {
    return !!this.picks()?.has(key);
  }

  /** A slider's label is a light of its own while picking; otherwise a click on it opens the slider. */
  pickLabel(index: number, event: Event): void {
    if (!this.picks()) return;
    event.stopPropagation();
    this.toggle.emit('label:' + index);
  }

  emit(kind: ControlKind, index: number, contextClicked: boolean, event: Event): void {
    if (contextClicked) event.preventDefault();
    if (this.picks()) {
      // the picks number sliders by position, the drawing by analog index
      this.toggle.emit(kind === 'dial' ? 'knob:' + index
        : kind === 'slider' ? 'slider:' + this.caps.sliderNumber(index) : 'logo');
      return;
    }
    this.controlClick.emit({ kind, index, contextClicked, event });
  }

  /** A press / double-press chip opens the control on that slot's tab; a base-layer chip opens that
   *  command in the base-layer profile. An active turn chip has neither, so it falls through to the
   *  control's own click (configure the active profile on the default Rotate / Slide tab). */
  chipClick(index: number, chip: ChipVM, event: Event): void {
    if (!chip.slot && !chip.baseLayer) return;
    event.stopPropagation();
    this.controlClick.emit({
      kind: 'dial', index, contextClicked: false, slot: chip.slot,
      profile: chip.baseLayer ? this.snap()?.baseLayerSnapshot?.name : undefined,
      event,
    });
  }
}
