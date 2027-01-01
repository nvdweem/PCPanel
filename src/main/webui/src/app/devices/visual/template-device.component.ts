import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, output, signal } from '@angular/core';
import { Subscription } from 'rxjs';
import { MidiTemplateService } from '../../services/midi-template.service';
import { pictureUrl, screenColors } from '../../features/template-builder/template-model';
import { DeviceStateService } from '../../services/device-state.service';
import { DeviceCapabilitiesService } from '../../services/device-capabilities.service';
import { PcKnobComponent } from './pc-knob.component';
import { IconComponent, IconName, isIconName } from '../../ui/icon/icon.component';
import { PcFaderComponent } from './pc-fader.component';
import { analogPct, uprightFader } from './device-visual.util';
import { AssignmentChipsService } from './assignment-chips.service';
import { banksText, controlBanks } from '../../services/banks';
import { ControlClick, ControlKind } from './control-click';
import { DeviceLayout, ShownText } from '../../models/generated/backend.types';
import { DIGIT_HEIGHT, DIGIT_WIDTH, digitPaths } from './segment-digits';
import { DeviceFunctionService, NORMAL, shownIn } from './device-functions';
import { CLICK_SLOP, Drag, dragSteps, dragValue, KNOB_TRAVEL, Notches, SCROLL_STEP, shownScale } from './virtual-pointer';
import { VirtualInputService } from '../../services/virtual-input.service';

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
  /** A meter's segments, from the bottom (or left) up. */
  meterSegments: { tone: 'low' | 'mid' | 'high'; on: boolean }[];
  /** What a display shows now, as the device was last told; null while it is blank. */
  screen: ScreenVM | null;
  /** A display's background and text, each for the light and the dark theme. */
  screenBackground: string | null;
  screenText: string | null;
  /** The ring's LEDs: where each sits and how large it is drawn. */
  leds: RingLed[];
  icon: IconName | null;
  hideLabel: boolean;
  /** The name on it: its label, or the text it shows. */
  print: string;
  /** The control's own color, as it looks unlit; null draws it in the app's gray. */
  buttonColor: string | null;
  /** The color its light shows when lit; null lights it in the accent color. */
  lightColor: string | null;
  assigned: boolean;
  /** The icon of its actions, shown in its corner for quick reference; null shows a dot. */
  badge: string | null;
  /** Its banks, for its tooltip, when it has any: marked in its bottom right corner. */
  banks: string | null;
  /** Its light follows something (a condition template, or its actions' state), not lit only while held or fixed on or off. */
  conditional: boolean;
  /** While picking the visualizer's lights: whether it shows the music, or can't (a fader, a display); null otherwise. */
  vis: 'on' | 'off' | 'na' | null;
  hl: boolean;
  /** Whether the device was told to light it: on, blink, or null for off. */
  lit: 'on' | 'blink' | null;
  left: number;
  top: number;
  width: number;
  height: number;
  rotation: number;
  pct: number;
  /** A wheel's or encoder's turn in degrees, following the steps it turned: it has no ends, so it turns on. */
  turn: number | null;
  clickKind: ControlKind | null;
  selected: boolean;
  /** A button that switches the device to the function the drawing shows: drawn pressed in, as on the device. */
  pressed: boolean;
  /** Stays clear while a function is pointed at in the switch above the device, which dims the rest. */
  lifted: boolean;
}

/** What a display shows: lines of characters, or the digits of a 7-segment display. */
interface ScreenVM {
  lines: string[];
  fontSize: number;
  digits: { box: string; lit: string; unlit: string } | null;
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
/** Steps a jog wheel turns per full turn of its drawing. */
const WHEEL_STEPS_PER_TURN = 64;
/** Steps an encoder turns per full turn of its drawing: about its detents. */
const ENCODER_STEPS_PER_TURN = 24;

/**
 * A wheel's or encoder's turn in degrees, by the steps it turned: it has no ends, so the drawing turns on however far
 * the level it sets has gone. Before its first step a wheel shows its position, an encoder (null) its level.
 */
function turnOf(kind: string, steps: number | undefined, value: number): number | null {
  if (kind === 'wheel') return steps === undefined ? value * 360 / 256 : steps * 360 / WHEEL_STEPS_PER_TURN;
  if (kind === 'encoder') return steps === undefined ? null : steps * 360 / ENCODER_STEPS_PER_TURN;
  return 0;
}

function ledCount(count: number | undefined | null): number {
  return count ? Math.max(3, Math.min(32, Math.round(count))) : RING_LEDS;
}

/** A meter's segments showing {@code level} (0–255): the top one red, the two below it amber, the rest green. */
function meterSegments(count: number, level: number): { tone: 'low' | 'mid' | 'high'; on: boolean }[] {
  const n = Math.max(2, Math.min(32, count));
  const lit = Math.round(level / 255 * n);
  return Array.from({ length: n }, (_, i) => ({ tone: i === n - 1 ? 'high' : i >= n - 3 ? 'mid' : 'low', on: i < lit }));
}

/** What a display of `width` × `height` pixels shows, its text as large as fits all its lines and characters. */
function screenOf(text: ShownText | undefined, width: number, height: number): ScreenVM | null {
  if (!text) return null;
  const lines = text.lines ?? [];
  const digits = text.digits ?? [];
  // the digits spread over the display's width, as on the device; 12 and 10 px are the padding and border around them
  const cell = Math.max(DIGIT_WIDTH, (width - 12) / (height - 10) * DIGIT_HEIGHT / Math.max(1, digits.length));
  const columns = Math.max(1, ...lines.map(l => l.length));
  return {
    lines,
    // a character of the mono font is 0.6 em wide; the display keeps 4 px free on each side
    fontSize: Math.min((height - 6) / Math.max(1, lines.length) / 1.15, (width - 8) / (columns * 0.61)),
    digits: digits.length ? { box: `0 0 ${digits.length * cell} ${DIGIT_HEIGHT}`, ...digitPaths(digits, cell) } : null,
  };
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
  host: { '[class.picking]': 'selectedKind() !== null', '[class.using]': 'using()', '(window:blur)': 'endUse()' },
  standalone: true,
  imports: [NgTemplateOutlet, PcKnobComponent, PcFaderComponent, IconComponent],
  template: `
    @if (layout(); as l) {
      <div class="chassis" [class.flat]="flat()" [class.bare]="bare()" [style.zoom]="zoom()" [style.--zoom]="zoom()">
        @if (pointed()) { <div class="dimmer" aria-hidden="true"></div> }
        <div class="surface" [style.width.px]="l.width * base" [style.height.px]="l.height * base">
          @for (d of decorations(); track $index) {
            <div [class]="'deco deco-' + d.kind" aria-hidden="true"
                 [style.left.px]="d.left" [style.top.px]="d.top" [style.width.px]="d.width" [style.height.px]="d.height"
                 [style.transform]="d.rotation ? 'rotate(' + d.rotation + 'deg)' : null"
                 [class.own]="!!d.color" [style.--own]="d.color" [style.justify-content]="d.justify">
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
                 [class.usable]="using() && it.clickKind !== 'output'" [class.held]="held()?.index === it.index"
                 (pointerdown)="startUse(it, $event)" (pointermove)="moveUse($event)" (pointerup)="endUse()" (pointercancel)="endUse()" (lostpointercapture)="endUse()"
                 (wheel)="scroll(it, $event)" (keydown)="keyUse(it, $event)"
                 [attr.role]="it.clickKind ? 'button' : null" [attr.tabindex]="it.clickKind ? 0 : null"
                 [attr.aria-label]="it.clickKind && !using() ? 'Configure ' + it.label : it.label" [title]="it.banks ? it.label + ' · ' + it.banks : it.label"
                 (click)="click(it, false, $event)" (contextmenu)="click(it, true, $event)"
                 (keydown.enter)="!using() && click(it, false, $event)" [class.hl]="it.hl" [class.pressed]="it.pressed" [class.lifted]="it.lifted"
                 [class.vis-on]="it.vis === 'on'" [class.vis-off]="it.vis === 'off'" [class.vis-na]="it.vis === 'na'"
                 (mouseenter)="it.clickKind && hover.emit(it.index)" (mouseleave)="it.clickKind && hover.emit(null)">
              @if (it.badge) { <img class="badge" [src]="it.badge" alt="" aria-hidden="true"> }
              @else if (it.assigned) { <span class="dot" aria-hidden="true"></span> }
              @if (it.banks) {
                <span class="banked" aria-hidden="true"><pc-icon name="layers" [size]="8" [strokeWidth]="2.6"></pc-icon></span>
              }
              @if (it.conditional) {
                <span class="cond" aria-hidden="true">
                  <pc-icon name="lightbulb" [size]="7" [strokeWidth]="2.6"></pc-icon>
                </span>
              }
              @switch (it.kind) {
                @case ('fader') {
                  <pc-fader [value]="it.pct" [width]="it.width" [height]="it.height"></pc-fader>
                }
                @case ('knob') { <ng-container *ngTemplateOutlet="dial; context: { $implicit: it }"></ng-container> }
                @case ('encoder') { <ng-container *ngTemplateOutlet="dial; context: { $implicit: it }"></ng-container> }
                @case ('wheel') { <div class="wheel" [style.transform]="'rotate(' + it.turn + 'deg)'"><div class="wheel-dimple"></div></div> }
                @case ('display') { <ng-container *ngTemplateOutlet="screen; context: { $implicit: it }"></ng-container> }
                @case ('segmentDisplay') { <ng-container *ngTemplateOutlet="screen; context: { $implicit: it }"></ng-container> }
                @case ('led') { <div class="led"></div> }
                @case ('meter') {
                  <div class="meter" [class.across]="it.width > it.height">
                    @for (seg of it.meterSegments; track $index) {
                      <span class="seg" [class]="'seg ' + seg.tone" [class.on]="seg.on"></span>
                    }
                  </div>
                }
                @default {
                  @if (it.hideLabel) {
                  } @else if (it.icon) {
                    <pc-icon class="pad-icon" [name]="it.icon" [size]="iconSize(it)" [strokeWidth]="2"></pc-icon>
                  } @else if (showLabels() && it.height >= 12) {
                    <span class="pad-label" [style.font-size.px]="labelSize(it)">{{ it.print }}</span>
                  }
                }
              }
            </div>
          }
        </div>
      </div>
    }

    <ng-template #screen let-it>
      <div class="screen mono" [style.--screen]="it.screenBackground" [style.--ink]="it.screenText">
        @if (it.screen; as s) {
          @if (s.digits) {
            <svg class="digits" [attr.viewBox]="s.digits.box" aria-hidden="true">
              <path class="unlit" [attr.d]="s.digits.unlit"></path>
              <path [attr.d]="s.digits.lit"></path>
            </svg>
          }
          @for (line of s.lines; track $index) { <div class="line" [style.font-size.px]="s.fontSize">{{ line }}</div> }
        }
      </div>
    </ng-template>

    <!-- A knob or encoder has no light of its own; one with an LED ring shows the ring's LEDs around it. -->
    <ng-template #dial let-it>
      @if (it.ring) {
        <div class="ringed" [style.width.px]="minSide(it)" [style.height.px]="minSide(it)">
          <svg class="led-ring" viewBox="-50 -50 100 100" aria-hidden="true">
            @for (led of it.leds; track $index) {
              <circle [attr.cx]="led.x" [attr.cy]="led.y" [attr.r]="led.r" [class.lit]="$index < it.litLeds"></circle>
            }
          </svg>
          <pc-knob [value]="it.pct" [turn]="it.kind === 'encoder' ? it.turn : null" [size]="minSide(it) * 0.62" [off]="true" [glow]="false"></pc-knob>
        </div>
      } @else {
        <pc-knob [value]="it.pct" [turn]="it.kind === 'encoder' ? it.turn : null" [size]="minSide(it)" [off]="true" [glow]="false"></pc-knob>
      }
    </ng-template>
  `,
  styles: [`
    :host { display: inline-block; }
    .chassis {
      background: linear-gradient(180deg, var(--dev-top), var(--dev-bottom)); border: 1px solid var(--line); color: var(--text-1);
      border-radius: var(--r-chassis); padding: 10px; box-shadow: var(--sh-chassis);
    }
    .chassis { position: relative; }
    .chassis.flat { box-shadow: 0 18px 50px var(--shade); }
    /* Pointing at a function in the switch above the device: the rest of the device dims under a veil, its button and the
       controls it switches stay clear above it. */
    .dimmer { position: absolute; inset: 0; z-index: 5; border-radius: inherit; background: light-dark(rgba(243,244,246,.78), rgba(14,15,19,.72)); pointer-events: none; }
    .item.lifted { z-index: 6; }
    /* A button that switched the device to the function shown is pressed in. */
    .item.pressed.kind-button, .item.pressed.kind-pad { background: light-dark(#CDD2DA, #0A0B0E); box-shadow: inset 0 2px 4px light-dark(rgba(15,20,30,.3), rgba(0,0,0,.9)); }
    .item.pressed .pad-label, .item.pressed .pad-icon { color: light-dark(#15181E, #E8EAED); }
    .chassis.bare { padding: 0; border: none; border-radius: 0; box-shadow: none; background: none; }
    .surface { position: relative; }
    .item { position: absolute; display: flex; align-items: center; justify-content: center; border-radius: 6px; outline: none; }
    .item.clickable { cursor: pointer; }
    /* Used with the mouse: a control moves under it, what only shows something is left alone. */
    :host(.using) { user-select: none; }
    :host(.using) .item { cursor: default; }
    :host(.using) .item.usable { cursor: pointer; touch-action: none; }
    :host(.using) .item.usable:is(.kind-fader, .kind-knob, .kind-encoder, .kind-wheel) { cursor: grab; }
    :host(.using) .item.usable.held:is(.kind-fader, .kind-knob, .kind-encoder, .kind-wheel) { cursor: grabbing; }
    :host(.using) .item.held:is(.kind-button, .kind-pad, .kind-touch) { filter: brightness(.88); transform: translateY(1px); }
    .item.clickable:focus-visible { box-shadow: 0 0 0 2px var(--accent-border-2); }
    /* A control of its own color: its border, a tint, and its name or icon in that color. */
    .item.capped.kind-button, .item.capped.kind-pad {
      border-color: color-mix(in srgb, var(--cap) 50%, var(--raised-line)); background-color: color-mix(in srgb, var(--cap) 14%, var(--raised));
    }
    .item.capped .pad-label, .item.capped .pad-icon { color: light-dark(oklch(from var(--cap) min(l, 0.45) c h), color-mix(in srgb, var(--cap) 75%, #fff)); }
    /* A lit light glows in its light's color (the accent when it has none), as the device shows it. */
    .item.lit.kind-button, .item.lit.kind-pad, .item.blink.kind-button, .item.blink.kind-pad {
      border-color: var(--light, var(--accent)); background-color: light-dark(color-mix(in srgb, var(--light, var(--accent)) 50%, var(--raised)), color-mix(in srgb, var(--light, var(--accent)) 30%, var(--raised)));
      box-shadow: 0 0 0 1px var(--dev-edge), 0 0 10px color-mix(in srgb, var(--light, var(--accent)) 55%, transparent);
    }
    .item.lit .pad-label, .item.lit .pad-icon, .item.blink .pad-label, .item.blink .pad-icon { color: light-dark(#15181E, #fff); }
    .item.lit .led, .item.blink .led { background: var(--light, var(--accent)); box-shadow: 0 0 0 1px var(--dev-edge), 0 0 8px var(--light, var(--accent)); }
    .item.blink { animation: blink 1s steps(1, end) infinite; }
    @keyframes blink { 50% { border-color: var(--raised-line); background-color: var(--raised); box-shadow: none; } }
    /* Picking a control (the control page's rail), as on a PCPanel: the selected one is boxed in amber around the whole
       control, the others outlined on hover. */
    .item.selected { outline: 2px solid var(--accent); outline-offset: 3px; box-shadow: 0 0 0 3px var(--accent-tint); background-color: var(--accent-tint); z-index: 1; }
    .item.selected .pad-label, .item.selected .pad-icon { color: var(--accent-text); }
    /* A round control is boxed in a circle, as a button's box follows its rounded corners. */
    .kind-knob, .kind-encoder, .kind-wheel { border-radius: 50%; }
    :host(.picking) .item.clickable:not(.selected):hover { outline: 1px solid var(--line-2); outline-offset: 3px; box-shadow: 0 0 0 3px var(--veil-1); }
    .kind-button, .kind-pad {
      background: var(--raised); border: 1px solid var(--raised-line);
    }
    .kind-button:hover, .kind-pad:hover, .kind-touch:hover { border-color: var(--accent-border-2); }
    .kind-touch { background: var(--veil-1); border: 1px solid var(--raised-line); }
    /* A control with actions carries a dot; the one whose row is hovered in the list beside it is outlined. */
    .dot { position: absolute; top: 2px; right: 2px; width: 4px; height: 4px; border-radius: 50%; background: var(--accent-fg); pointer-events: none; z-index: 1; }
    .badge {
      position: absolute; top: -5px; right: -5px; width: 12px; height: 12px; border-radius: 3px; object-fit: contain; pointer-events: none; z-index: 2;
      background: var(--dev-bottom); box-shadow: 0 0 0 1px var(--dev-bottom);
    }
    /* A light with a condition carries a bulb in the other corner, its center as high and as far from the edge as the dot's. */
    .cond { position: absolute; top: .5px; left: .5px; display: flex; color: var(--accent-fg); pointer-events: none; z-index: 1; }
    /* A control with banks carries layers in its bottom right corner. */
    .banked { position: absolute; right: 1px; bottom: 1px; display: flex; color: var(--accent-fg); pointer-events: none; z-index: 1; }
    .kind-fader .banked { right: -8px; bottom: -8px; }
    .kind-knob .banked, .kind-encoder .banked, .kind-wheel .banked { right: calc(14.6% - 4px); bottom: calc(14.6% - 4px); }
    .kind-fader .dot { top: -6px; right: -6px; }
    /* On a round control, at the top right of its circle rather than of its box. */
    .kind-knob .dot, .kind-encoder .dot, .kind-wheel .dot { top: calc(14.6% - 2px); right: calc(14.6% - 2px); }
    .kind-knob .badge, .kind-encoder .badge, .kind-wheel .badge { top: calc(14.6% - 6px); right: calc(14.6% - 6px); }
    .kind-knob .cond, .kind-encoder .cond, .kind-wheel .cond { top: calc(14.6% - 3.5px); left: calc(14.6% - 3.5px); }
    .kind-fader .cond { top: -7.5px; left: -7.5px; }
    .item.hl { outline: 2px solid var(--accent); outline-offset: 3px; z-index: 1; }
    /* Picking the visualizer's lights: the ones it uses glow, the rest fade, what it can't use fades further. */
    .item.vis-on { outline: calc(2px / var(--zoom, 1)) solid var(--accent); outline-offset: calc(2px / var(--zoom, 1));
      background-color: var(--accent-tint); z-index: 1; }
    .item.vis-off { opacity: .55; }
    .item.vis-na { opacity: .25; pointer-events: none; }
    .item.vis-on, .item.vis-off { cursor: pointer; }
    .ringed { position: relative; display: flex; align-items: center; justify-content: center; }
    .led-ring { position: absolute; inset: 0; width: 100%; height: 100%; overflow: visible; }
    .led-ring circle { fill: var(--dev-unlit); }
    .led-ring circle.lit { fill: #FF6A3D; filter: drop-shadow(0 0 2px rgba(255,106,61,0.8)); }
    .pad-icon { color: var(--dev-print); display: flex; }
    .pad-label {
      font-family: var(--font-mono); font-size: 8.5px; letter-spacing: 0.03em; color: var(--dev-print);
      white-space: nowrap; overflow: hidden; text-overflow: ellipsis; padding: 0 2px; max-width: 100%; box-sizing: border-box;
    }
    .wheel {
      width: 100%; height: 100%; border-radius: 50%; position: relative;
      background: radial-gradient(circle at 50% 40%, light-dark(#FFFFFF, #2A2E37), light-dark(#D3D7DE, #15171C) 70%); border: 1px solid var(--raised-line);
    }
    .wheel-dimple { position: absolute; width: 14%; height: 14%; left: 63%; top: 18%; border-radius: 50%; background: light-dark(#AEB5C0, #0C0D11); }
    .screen {
      width: 100%; height: 100%; box-sizing: border-box; border-radius: 4px;
      background: var(--screen); border: 1px solid color-mix(in srgb, var(--screen) 90%, light-dark(#000, #fff)); color: var(--ink);
      display: flex; flex-direction: column; align-items: center; justify-content: center; overflow: hidden;
    }
    .screen .line { font-family: var(--font-mono); line-height: 1.15; letter-spacing: 0; white-space: pre; }
    .digits { width: 100%; height: 100%; padding: 4px 5px; box-sizing: border-box; fill: currentColor; }
    .digits .unlit { opacity: .09; }
    .led { width: 60%; height: 60%; border-radius: 50%; background: var(--dev-unlit); }
    /* A meter: segments from the bottom up (left to right when wider than tall), green, then amber, then red at the top. */
    .meter { width: 100%; height: 100%; display: flex; flex-direction: column-reverse; gap: 1px; }
    .meter.across { flex-direction: row; }
    .seg { flex: 1; border-radius: 1px; background: light-dark(#CDD2DA, #23272F); }
    .seg.on.low { background: #5BD17A; box-shadow: 0 0 4px rgba(91,209,122,0.6); }
    .seg.on.mid { background: #FFB020; box-shadow: 0 0 4px rgba(255,176,32,0.6); }
    .seg.on.high { background: #FF5A5A; box-shadow: 0 0 4px rgba(255,90,90,0.7); }
    /* What is printed on the device: under the controls, never picked. */
    .deco { position: absolute; pointer-events: none; display: flex; align-items: center; justify-content: center; box-sizing: border-box; }
    .deco-text { color: var(--dev-print); white-space: nowrap; overflow: hidden; line-height: 1; font-family: var(--font-sans, inherit); letter-spacing: 0.03em; }
    /* A color or picture chosen for a dark device stays readable on a light one: darker, and with an edge. */
    .deco.own { color: light-dark(oklch(from var(--own) min(l, 0.5) c h), var(--own)); }
    .deco-image img { width: 100%; height: 100%; object-fit: contain; filter: drop-shadow(0 0 1px light-dark(rgba(15,20,30,.6), transparent)); }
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
  /** A virtual device used with the mouse: its controls move and press instead of opening, except with the right button. */
  readonly using = input<boolean>(false);
  /** Marks the controls that have actions with a dot. */
  readonly showDots = input<boolean>(false);
  /**
   * Picking the music visualizer's lights: the controls it uses, as {@code control:<index>}. A click on a light, ring or
   * meter toggles it ({@link toggle}) instead of opening it; null is the usual drawing.
   */
  readonly picks = input<ReadonlySet<string> | null>(null);
  readonly toggle = output<string>();
  /** The control to outline, by index: the one whose row is hovered in the list of actions. */
  readonly highlightIndex = input<number | null>(null);
  /** The control under the pointer, by index, or null. */
  readonly hover = output<number | null>();
  /**
   * On a device that switches to a second function by itself: the function the drawing shows (null: normal). A control
   * of another function is left out, so two controls in one place never cover each other.
   */
  readonly shownFunction = input<string | null>(null);
  /** The function pointed at in the switch above the device: its buttons and controls stay clear, the rest dims. */
  readonly pointedFunction = input<string | null>(null);
  private readonly functions = inject(DeviceFunctionService);
  private readonly deviceShown = this.functions.shownFor(this.serial);
  private readonly devicePointed = this.functions.pointedFor(this.serial);
  /** The function drawn: the one asked for, else, for a device, the one its pages show. */
  readonly shown = computed(() => this.shownFunction() ?? (this.preview() ? NORMAL : this.deviceShown()));
  readonly pointed = computed(() => this.pointedFunction() ?? (this.preview() ? null : this.devicePointed()));
  private readonly chips = inject(AssignmentChipsService);
  /** The controls with actions (in the active profile or the base layer) by index, with the icon of the first action that has one. */
  private readonly assigned = computed(() => {
    const s = this.snap();
    const layout = this.layout();
    const out = new Map<number, string | null>();
    if (!this.showDots() || !s || !layout) return out;
    for (const it of layout.items) {
      const chips = this.chips.controlChips(s, it.index, true);
      if (chips.length) out.set(it.index, chips.find(c => c.icon)?.icon ?? null);
    }
    return out;
  });

  /** The controls with banks by index, each with what its tooltip says of them. */
  private readonly banked = computed(() => {
    const s = this.snap();
    const out = new Map<number, string>();
    if (!this.showDots() || !s) return out;
    for (const it of this.layout()?.items ?? []) {
      const banks = controlBanks(s, it.index);
      if (banks) out.set(it.index, banksText(banks));
    }
    return out;
  });

  /**
   * The controls whose light follows something: what the device reports (a condition template, or a state its actions
   * report), any condition template in the active profile or the base layer, shown at once while it is edited, and a light
   * with a notification. A fixed value doesn't count.
   */
  private readonly conditional = computed(() => {
    const s = this.snap();
    const lights = this.lights();
    const out = new Set<number>((s?.outputFollowing ?? []).filter(i => lights.has(i))); // rings and meters follow things too
    if (!this.showDots() || !s) return new Set<number>();
    for (const p of [s.baseLayerSnapshot, s.currentProfileSnapshot]) {
      for (const [index, setting] of Object.entries(p?.outputData ?? {})) {
        if (setting?.condition?.includes('{{')) out.add(Number(index));
      }
    }
    // a light with a notification shows it
    for (const [control, list] of [...Object.entries(s.notifications ?? {}), ...Object.entries(s.currentProfileSnapshot?.notifications ?? {})]) {
      const index = control.startsWith('control:') ? Number(control.substring(8)) : NaN;
      if (lights.has(index) && list?.length) out.add(index);
    }
    return out;
  });

  private readonly templates = inject(MidiTemplateService);
  readonly snap = this.state.snapshotFor(this.serial);
  private readonly caps = this.capsService.forSerial(this.serial);
  readonly layout = computed(() => this.preview()?.layout ?? this.caps.descriptor()?.layout ?? null);
  /** The knobs and encoders with a level output: an LED ring. */
  /** The controls with a light. */
  readonly lights = computed(() => new Set((this.caps.descriptor()?.lightOutputs ?? []).map(o => o.index)));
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
    inject(DestroyRef).onDestroy(() => {
      this.pictureLoad?.unsubscribe();
      this.endUse();
      this.settling.forEach(clearTimeout);
    });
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
    // While picking the visualizer's lights the drawing shows no live output, so a pick can't be taken for a lit light.
    const s = this.picks() ? null : this.snap();
    const values = this.preview()?.values;
    const lights = this.preview()?.lights ?? s?.outputLights;
    const scale = BASE_SCALE;
    const shown = this.shown();
    const pointed = this.pointed();
    const here = this.here();
    const at = (index: number) => values ? values[index] : here[index] ?? s?.analogValues?.[index];
    const turned = this.preview() || !s ? undefined : this.state.turned()[s.serial];
    return l.items.filter(it => shownIn(it, shown)).map(it => {
      const clickKind = clickKindOf(it.kind);
      const colors = screenColors(it);
      const place = it.kind === 'fader' ? uprightFader(it) : { ...it, rotation: it.rotation ?? 0 };
      const face = s?.outputFaces?.[it.index];
      const icon = face ? face.icon : it.icon;
      return {
        id: it.controlId, kind: it.kind, index: it.index, label: it.label, ring: this.rings().has(it.index), icon: isIconName(icon) ? icon : null,
        hideLabel: !face && !!it.hideLabel, print: face?.text ?? it.label,
        buttonColor: hexOrNull(it.buttonColor), lightColor: hexOrNull(it.lightColor), lit: lightState(lights?.[it.index]),
        left: place.x * scale, top: place.y * scale, width: place.w * scale, height: place.h * scale, rotation: place.rotation,
        pct: analogPct(at(it.index)),
        turn: turnOf(it.kind, turned?.[it.index], at(it.index) ?? 0),
        litLeds: litLeds(s?.outputLevels?.[it.index] ?? 0, ledCount(it.ringLeds)),
        leds: ringLayout(ledCount(it.ringLeds)),
        meterSegments: it.kind === 'meter' ? meterSegments(it.segments ?? 8, s?.outputLevels?.[it.index] ?? values?.[it.index] ?? 0) : [],
        screen: it.kind === 'display' || it.kind === 'segmentDisplay' ? screenOf(s?.outputTexts?.[it.index], it.w * scale, it.h * scale) : null,
        screenBackground: colors && `light-dark(${colors.light.background}, ${colors.dark.background})`,
        screenText: colors && `light-dark(${colors.light.text}, ${colors.dark.text})`,
        clickKind,
        selected: !!clickKind && clickKind === this.selectedKind() && it.index === this.selectedIndex(),
        assigned: !!clickKind && clickKind !== 'output' && this.assigned().has(it.index),
        badge: clickKind && clickKind !== 'output' ? this.assigned().get(it.index) ?? null : null,
        banks: clickKind && clickKind !== 'output' ? this.banked().get(it.index) ?? null : null,
        conditional: this.conditional().has(it.index),
        vis: this.picks() ? (visualizable(it.kind, this.rings().has(it.index), this.lights().has(it.index))
          ? (this.picks()!.has('control:' + it.index) ? 'on' : 'off') : 'na') : null,
        hl: !!clickKind && it.index === this.highlightIndex(),
        pressed: !!it.switchesTo && it.switchesTo === shown,
        // every switching button stays, so with Layer A and B both show which one is pressed in
        lifted: !!pointed && (!!it.switchesTo || it.worksIn === pointed),
      };
    });
  });

  // ── a virtual device, used with the mouse ─────────────────────────────

  private readonly use = inject(VirtualInputService);
  /** The control in the mouse's hand. */
  readonly held = signal<{ index: number } | null>(null);
  /** Where controls the mouse moved stand, by index, until the device's own position has caught up. */
  private readonly here = signal<Record<number, number>>({});
  private readonly settling = new Map<number, ReturnType<typeof setTimeout>>();
  private readonly notches = new Notches();
  private gesture: { it: ItemVM; from: Drag; start: number; travel: number; steps: number; moved: boolean } | null = null;

  startUse(it: ItemVM, event: PointerEvent): void {
    if (!this.using() || event.button !== 0 || !it.clickKind || it.clickKind === 'output' || this.gesture) return;
    const el = event.currentTarget as HTMLElement;
    el.setPointerCapture(event.pointerId);
    const travel = it.kind === 'fader' ? it.height * shownScale(el.getBoundingClientRect().width, it.width, it.height, it.rotation) : KNOB_TRAVEL;
    this.gesture = { it, from: { x: event.clientX, y: event.clientY }, start: this.standsAt(it.index), travel, steps: 0, moved: false };
    this.held.set({ index: it.index });
    this.use.send(this.serial(), it.index, it.clickKind === 'button' ? 'press' : 'grab');
  }

  moveUse(event: PointerEvent): void {
    const g = this.gesture;
    if (!g || g.it.clickKind === 'button') return;
    const drag = { x: event.clientX - g.from.x, y: event.clientY - g.from.y };
    if (!g.moved && Math.hypot(drag.x, drag.y) < CLICK_SLOP) return;
    g.moved = true;
    if (endless(g.it.kind)) {
      const steps = dragSteps(drag);
      if (steps !== g.steps) this.use.send(this.serial(), g.it.index, 'turn', steps - g.steps);
      g.steps = steps;
    } else {
      this.moveTo(g.it.index, dragValue(g.start, drag, g.travel, g.it.kind === 'fader' ? g.it.rotation : 0));
    }
  }

  /** The mouse let go, or its window is gone. A knob that was clicked rather than turned is pressed, when it can be. */
  endUse(): void {
    const g = this.gesture;
    if (!g) return;
    this.gesture = null;
    this.held.set(null);
    this.use.send(this.serial(), g.it.index, g.it.clickKind === 'button' ? 'release' : 'letGo');
    if (g.it.clickKind === 'dial' && !g.moved) this.tap(g.it);
  }

  scroll(it: ItemVM, event: WheelEvent): void {
    if (!this.using() || !it.clickKind || it.clickKind === 'output' || it.clickKind === 'button') return;
    event.preventDefault();
    const notch = this.notches.of(event);
    if (notch) this.step(it, notch);
  }

  keyUse(it: ItemVM, event: KeyboardEvent): void {
    if (!this.using() || !it.clickKind || it.clickKind === 'output') return;
    const way = event.key === 'ArrowUp' || event.key === 'ArrowRight' ? 1 : event.key === 'ArrowDown' || event.key === 'ArrowLeft' ? -1 : 0;
    const press = event.key === 'Enter' || event.key === ' ';
    if (!press && !(way && it.clickKind !== 'button')) return;
    event.preventDefault();
    if (way) this.step(it, way);
    else if (!event.repeat) this.tap(it);
  }

  private tap(it: ItemVM): void {
    if (it.clickKind !== 'button' && !this.pressable(it.index)) return;
    this.use.send(this.serial(), it.index, 'press');
    this.use.send(this.serial(), it.index, 'release');
  }

  private pressable(index: number): boolean {
    return !!this.caps.descriptor()?.analogInputs.find(a => a.index === index)?.hasButton;
  }

  private step(it: ItemVM, way: number): void {
    if (endless(it.kind)) this.use.send(this.serial(), it.index, 'turn', way);
    else this.moveTo(it.index, Math.max(0, Math.min(255, this.standsAt(it.index) + way * SCROLL_STEP)));
  }

  private standsAt(index: number): number {
    return this.here()[index] ?? this.snap()?.analogValues?.[index] ?? 0;
  }

  private moveTo(index: number, value: number): void {
    clearTimeout(this.settling.get(index));
    this.settling.set(index, setTimeout(() => this.settled(index), SETTLE_MS));
    if (this.standsAt(index) === value) return;
    this.here.update(h => ({ ...h, [index]: value }));
    this.use.send(this.serial(), index, 'move', value);
  }

  /** The device's own position shows again, unless the mouse still has the control. */
  private settled(index: number): void {
    if (this.gesture?.it.index === index) {
      this.settling.set(index, setTimeout(() => this.settled(index), SETTLE_MS));
      return;
    }
    this.here.update(({ [index]: _, ...rest }) => rest);
  }

  /**
   * A label's font size at the drawing's base scale: as large as fits the button, 6–12 px. A glyph of the mono font is
   * 0.60 em wide plus 0.03 em letter spacing; the rest of 0.66 keeps it clear of rounding, and 8 px is the label's padding
   * and the button's border.
   */
  labelSize(it: ItemVM): number {
    const chars = Math.max(it.print.length, 1);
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
    if (it.vis) {
      event.preventDefault();
      if (it.vis !== 'na') this.toggle.emit('control:' + it.index);
      return;
    }
    if (!it.clickKind || (this.using() && !contextClicked)) return;
    if (contextClicked) event.preventDefault();
    this.controlClick.emit({ kind: it.clickKind, index: it.index, contextClicked, event });
  }
}

/** How long a control stays drawn where the mouse put it, for the device's own position to catch up. */
const SETTLE_MS = 500;

/** Whether a control turns without ends, by steps. */
function endless(kind: string): boolean {
  return kind === 'encoder' || kind === 'wheel';
}

/** Whether the music visualizer can show on a control: a light, a meter, or a ring (never a fader or a display). */
export function visualizable(kind: string, ring: boolean, light: boolean): boolean {
  return light || kind === 'meter' || (ring && kind !== 'fader');
}

/** The control-page kind of a layout item, or null for one that only shows something. */
export function clickKindOf(kind: string): ControlKind | null {
  switch (kind) {
    case 'fader': return 'slider';
    case 'knob': case 'encoder': case 'wheel': return 'dial';
    case 'button': case 'touch': case 'pad': return 'button';
    case 'display': case 'segmentDisplay': case 'led': case 'meter': return 'output';
    default: return null;
  }
}
