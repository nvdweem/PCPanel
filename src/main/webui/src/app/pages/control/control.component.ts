import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { HistoryButtonsComponent } from '../../features/history/history-buttons.component';
import { HistoryService } from '../../services/history.service';
import { Location, NgTemplateOutlet } from '@angular/common';
import { Router, RouterLink } from '@angular/router';
import { CdkDragDrop, DragDropModule, moveItemInArray } from '@angular/cdk/drag-drop';
import { DeviceStateService } from '../../services/device-state.service';
import { DeviceService } from '../../services/device.service';
import { IntegrationDataService } from '../../features/commands/integration-data.service';
import { DeviceCapabilitiesService } from '../../services/device-capabilities.service';
import { Command, Commands, CurveDefinition, KnobSetting, ProfileSnapshotDto } from '../../models/generated/backend.types';
import {
  AppPickerComponent, IconComponent, SelectComponent, SelectOption, TemplateInputComponent, ToastService,
} from '../../ui';
import { TemplateContext } from '../../services/template.service';
import { SettingsService } from '../../services/settings.service';
import { CurveGraphComponent } from '../../features/curves/curve-graph.component';
import { BUILT_IN_DEFAULTS, curveFn, LINEAR_ID, LOGARITHMIC_ID } from '../../features/curves/curve.util';
import { PcKnobComponent } from '../../devices/visual/pc-knob.component';
import { PcFaderComponent } from '../../devices/visual/pc-fader.component';
import { CommandDef, CommandKind, COMMAND_BY_TYPE } from '../../features/commands/command-catalog';
import { CommandFieldsComponent } from '../../features/commands/command-fields.component';
import { CommandPickerComponent } from '../../features/commands/command-picker.component';
import { MappingPreviewComponent } from '../../features/commands/mapping-preview.component';
import { DialParams } from '../../features/commands/mapping-curve.util';
import { ControlLightingComponent } from '../../features/lighting/control-lighting.component';
import { analogPct, describeCommand, overlayIconImageSrc } from '../../devices/visual/device-visual.util';
import { OverlayModule } from '@angular/cdk/overlay';

type Slot = 'rotate' | 'press' | 'dblpress' | 'hold' | 'release';
const SLOTS: readonly Slot[] = ['rotate', 'press', 'dblpress', 'hold', 'release'];
/** Where each slot's actions live in a profile snapshot. */
const SLOT_DATA = {
  rotate: 'dialData', press: 'buttonData', dblpress: 'dblButtonData', hold: 'holdButtonData', release: 'releaseButtonData',
} as const satisfies Record<Slot, keyof ProfileSnapshotDto>;

const EMPTY: Commands = { commands: [], type: 'allAtOnce' };
const EMPTY_KNOB: KnobSetting = {
  minTrim: 0, maxTrim: 100, logarithmic: false, overlayIcon: '', overlayName: '', buttonDebounce: 50,
  turnOverlayIcon: '', turnOverlayName: '',
  pressOverlayIcon: '', pressOverlayName: '', dblPressOverlayIcon: '', dblPressOverlayName: '',
  holdOverlayIcon: '', holdOverlayName: '', releaseOverlayIcon: '', releaseOverlayName: '',
};

type OverlayIconKey = 'overlayIcon' | 'turnOverlayIcon' | 'pressOverlayIcon' | 'dblPressOverlayIcon' | 'holdOverlayIcon' | 'releaseOverlayIcon';
type OverlayNameKey = 'overlayName' | 'turnOverlayName' | 'pressOverlayName' | 'dblPressOverlayName' | 'holdOverlayName' | 'releaseOverlayName';

/** One overlay icon + name pair: the control's default, or an action slot's own. */
interface OverlayField {
  icon: OverlayIconKey;
  name: OverlayNameKey;
  context: TemplateContext;
}

/** The overlay fields of each action slot, and the caption of its overlay block. */
const SLOT_OVERLAY: Record<Slot, { icon: OverlayIconKey; name: OverlayNameKey; label: string }> = {
  rotate: { icon: 'turnOverlayIcon', name: 'turnOverlayName', label: 'ON ROTATE' },
  press: { icon: 'pressOverlayIcon', name: 'pressOverlayName', label: 'ON PRESS' },
  dblpress: { icon: 'dblPressOverlayIcon', name: 'dblPressOverlayName', label: 'ON DOUBLE PRESS' },
  hold: { icon: 'holdOverlayIcon', name: 'holdOverlayName', label: 'ON HOLD' },
  release: { icon: 'releaseOverlayIcon', name: 'releaseOverlayName', label: 'ON RELEASE' },
};
/** Last entry of the curve picker: opens the library rather than selecting a curve. */
const EDIT_CURVES = '__edit-curves__';

@Component({
  selector: 'app-control',
  standalone: true,
  imports: [HistoryButtonsComponent, 
    DragDropModule, OverlayModule, RouterLink, IconComponent, SelectComponent,
    AppPickerComponent, PcKnobComponent, PcFaderComponent, CommandFieldsComponent,
    ControlLightingComponent, MappingPreviewComponent, CommandPickerComponent,
    CurveGraphComponent, TemplateInputComponent, NgTemplateOutlet,
  ],
  templateUrl: './control.component.html',
  styleUrl: './control.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ControlComponent {
  private readonly history = inject(HistoryService);
  private readonly state = inject(DeviceStateService);
  private readonly deviceService = inject(DeviceService);
  private readonly integrations = inject(IntegrationDataService);
  private readonly capsService = inject(DeviceCapabilitiesService);
  private readonly settings = inject(SettingsService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly location = inject(Location);

  readonly serial = input.required<string>();
  readonly index = input.required<string>();           // analog index as string
  readonly idx = computed(() => +this.index());
  readonly slot = input<string>('');                   // optional ?slot= query param: open that tab
  readonly editProfile = input<string>('', { alias: 'profile' }); // optional ?profile=: edit this profile (e.g. the base layer) instead of the active one

  /** The profile actually being edited: the ?profile= override, else the device's active profile. */
  readonly targetProfile = computed(() => this.editProfile() || this.snap()?.currentProfile || '');
  /** True when editing a profile other than the active one (so the UI can flag it). */
  readonly editingOtherProfile = computed(() => !!this.editProfile() && this.editProfile() !== (this.snap()?.currentProfile ?? ''));

  readonly snap = this.state.snapshotFor(this.serial);
  private readonly caps = this.capsService.forSerial(this.serial);
  readonly processItems = computed(() => this.integrations.processItems());
  /**
   * Re-reads the running-application list before the picker shows it: the list is fetched once per page
   * load and cached, so without this it shows whatever was running when the page opened (#151).
   */
  refreshProcesses(): void { this.integrations.refreshProcesses(); }
  readonly isPro = this.caps.isProLayout;
  readonly knobCount = this.caps.knobCount;
  readonly isSlider = computed(() => this.caps.isSlider(this.idx()));
  /** Position of this control among the device's sliders (S(n)), or -1 if it isn't one. */
  readonly sliderNum = computed(() => this.caps.sliderNumber(this.idx()));

  readonly activeSlot = signal<Slot>('rotate');
  /** Template fields of the active slot's actions render against this control. */
  readonly templateContext = computed<TemplateContext>(() => ({ serial: this.serial(), control: +this.index(), slot: this.activeSlot() }));
  /** The control's default overlay icon and name: shown for any action slot without its own, and for a slider.
   *  The name renders against the turn actions and the current percentage. */
  readonly defaultOverlay = computed<OverlayField>(() => ({ icon: 'overlayIcon', name: 'overlayName', context: this.overlayContext('overlay') }));
  /** The active slot's own overlay icon and name; null on a slider, whose only slot is the default above. */
  readonly slotOverlay = computed<OverlayField | null>(() => {
    if (this.isSlider()) return null;
    const slot = this.activeSlot();
    return { icon: SLOT_OVERLAY[slot].icon, name: SLOT_OVERLAY[slot].name, context: this.overlayContext(slot === 'rotate' ? 'overlay' : slot) };
  });
  readonly slotOverlayLabel = computed(() => SLOT_OVERLAY[this.activeSlot()].label);
  readonly expanded = signal<number>(0);
  readonly lightingMode = computed(() => this.snap()?.lightingConfig?.lightingMode ?? null);
  readonly isCustomLighting = computed(() => this.lightingMode() === 'CUSTOM');
  readonly lightingModeLabel = computed(() => ({
    ALL_COLOR: 'Solid color', ALL_RAINBOW: 'Rainbow', ALL_WAVE: 'Wave',
    ALL_BREATH: 'Breath', SINGLE_COLOR: 'Per-LED color', CUSTOM: 'Per-control',
  }[this.lightingMode() ?? ''] ?? 'a global'));
  /** The overlay icon whose picker is open. */
  readonly iconPickerOpen = signal<OverlayIconKey | null>(null);

  // Local editable state, seeded once per (serial,index).
  readonly rotate = signal<Commands>(EMPTY);
  readonly press = signal<Commands>(EMPTY);
  readonly dblpress = signal<Commands>(EMPTY);
  readonly release = signal<Commands>(EMPTY);
  readonly hold = signal<Commands>(EMPTY);
  readonly knob = signal<KnobSetting>(EMPTY_KNOB);
  private loadedKey = '';
  private saveTimer?: ReturnType<typeof setTimeout>;

  constructor() {
    const unregister = this.history.registerPending(() => this.saveNow());
    inject(DestroyRef).onDestroy(() => {
      unregister();
      if (this.saveTimer) {
        clearTimeout(this.saveTimer);
        this.flush(() => this.history.checkpoint());
      }
    });
    effect(() => {
      const s = this.snap();
      const i = this.idx();
      const editing = this.editProfile();
      // An undo or redo (history.applied) re-seeds from the restored snapshot, dropping any pending save.
      const key = `${this.serial()}:${i}:${editing}:${this.history.applied()}`;
      if (!s || key === this.loadedKey) return;
      this.loadedKey = key;
      if (this.saveTimer) clearTimeout(this.saveTimer);
      // Seed from the profile being edited: the base-layer snapshot when ?profile= targets it, else the active one.
      const snapProfile = editing && s.baseLayerSnapshot?.name === editing ? s.baseLayerSnapshot : s.currentProfileSnapshot;
      untracked(() => {
        this.rotate.set(clone(snapProfile?.dialData?.[String(i)]) ?? { commands: [], type: 'allAtOnce' });
        this.press.set(clone(snapProfile?.buttonData?.[String(i)]) ?? { commands: [], type: 'allAtOnce' });
        this.dblpress.set(clone(snapProfile?.dblButtonData?.[String(i)]) ?? { commands: [], type: 'allAtOnce' });
        this.release.set(clone(snapProfile?.releaseButtonData?.[String(i)]) ?? { commands: [], type: 'allAtOnce' });
        this.hold.set(clone(snapProfile?.holdButtonData?.[String(i)]) ?? { commands: [], type: 'allAtOnce' });
        this.knob.set({ ...EMPTY_KNOB, ...(snapProfile?.knobSettings?.[String(i)] ?? {}) });
        const want = this.slot();
        this.activeSlot.set(want === 'press' || want === 'dblpress' || want === 'hold' || want === 'release' ? want : 'rotate');
        this.expanded.set(0);
        for (const slot of SLOTS) this.seen[slot] = snapProfile?.[SLOT_DATA[slot]]?.[String(i)];
      });
    });
    // A slot changed somewhere else (the panel's choose-app button, another window) replaces that slot here, so the
    // next save of this page doesn't write the old actions back. The page's own saves echo back as the same value.
    effect(() => {
      const s = this.snap();
      const i = this.idx();
      const editing = this.editProfile();
      if (!s || !this.loadedKey) return;
      const snapProfile = editing && s.baseLayerSnapshot?.name === editing ? s.baseLayerSnapshot : s.currentProfileSnapshot;
      untracked(() => {
        for (const slot of SLOTS) {
          const value = snapProfile?.[SLOT_DATA[slot]]?.[String(i)];
          if (sameValue(value, this.seen[slot])) continue;
          this.seen[slot] = value;
          const local = this.slotSignal(slot);
          if (sameValue(value, this.sent[slot]) || sameValue(value, local())) continue;
          local.set(clone(value) ?? { commands: [], type: 'allAtOnce' });
          if (this.activeSlot() === slot && this.expanded() >= local().commands.length) this.expanded.set(-1);
        }
      });
    });
  }

  /** Per slot, the snapshot's value as this page last saw it, and what this page last saved. */
  private readonly seen: Partial<Record<Slot, Commands>> = {};
  private readonly sent: Partial<Record<Slot, Commands>> = {};

  // ── derived ──────────────────────────────────────────────────────────────
  readonly title = computed(() => this.isSlider() ? `S${this.sliderNum() + 1}` : `K${this.idx() + 1}`);
  readonly controlTypeLabel = computed(() => this.isSlider() ? 'Slider' : 'Knob');
  readonly valuePct = computed(() =>
    // The WS snapshot normalizes every provider's analog value to the canonical
    // 0–255 domain at the backend edge, so display scales against 0–255 — NOT the
    // descriptor's raw sourceMin/sourceMax (which is the pre-normalization range).
    Math.round(analogPct(this.snap()?.analogValues?.[this.idx()])));
  /** The curve library, so this page can plot and evaluate exactly what the backend will apply. */
  private readonly curveLibrary = computed(() => this.settings.settings.value()?.curves ?? []);

  readonly curveOptions = computed<SelectOption[]>(() => [
    ...this.curveLibrary().map(curve => ({ value: curve.id, label: curve.name || curve.id })),
    { value: EDIT_CURVES, label: 'Edit curves…' },
  ]);

  /** The control's curve, falling back to Linear when it names nothing or something since deleted. */
  readonly activeCurve = computed<CurveDefinition>(() => {
    const library = this.curveLibrary();
    const id = this.knob().curve || LINEAR_ID;
    return library.find(curve => curve.id === id)
      ?? library.find(curve => curve.id === LINEAR_ID)
      ?? BUILT_IN_DEFAULTS[0];
  });

  /** Whether the ACTUAL readout is worth showing — a straight-through curve just repeats VALUE. */
  readonly curveIsShaped = computed(() => {
    const curve = this.activeCurve();
    return curve.mode === 'points' ? (curve.points ?? []).length >= 2 : curve.amount !== 0;
  });

  /** Output after the control's curve, as a %. Mirrors the backend DialValueCalculator in the
   *  canonical 0–255 domain. */
  readonly actualPct = computed(() => {
    const raw = this.snap()?.analogValues?.[this.idx()] ?? 0;        // 0–255
    return Math.round(curveFn(this.activeCurve())(raw / 255) * 100);
  });
  readonly ledColor = computed(() => {
    const s = this.snap();
    if (this.isSlider()) return s?.sliderColors?.[this.sliderNum()]?.[0] ?? '#FFB020';
    return s?.dialColors?.[this.idx()] ?? '#FFB020';
  });
  readonly actionCount = computed(() => this.rotate().commands.length + this.press().commands.length + this.dblpress().commands.length + this.hold().commands.length + this.release().commands.length);

  readonly slotKind = computed<CommandKind>(() => this.activeSlot() === 'rotate' ? 'dial' : 'button');

  readonly activeCommands = computed<Command[]>(() => this.currentSlotSignal()().commands);

  /** The all-at-once / in-sequence mode applies to the press/double/release slots (a dial runs its
   *  mapped value). Always shown there, regardless of how many actions exist, so users discover it. */
  readonly showSeqToggle = computed(() => this.activeSlot() !== 'rotate');

  defFor(cmd: Command): CommandDef | undefined { return COMMAND_BY_TYPE.get(cmd._type); }
  labelFor(cmd: Command): string {
    // Prefer a label that names the actual target ("Music — Wave Link"); fall back to the generic
    // catalog label for commands with nothing meaningful to name yet.
    return describeCommand(cmd, this.integrations) || this.defFor(cmd)?.label || cmd._type.split('.').pop() || '?';
  }
  iconFor(cmd: Command) { return this.defFor(cmd)?.icon ?? 'zap'; }

  // ── slot helpers ───────────────────────────────────────────────────────────
  currentSlotSignal() {
    return this.slotSignal(this.activeSlot());
  }

  private slotSignal(slot: Slot) {
    switch (slot) {
      case 'rotate': return this.rotate;
      case 'press': return this.press;
      case 'dblpress': return this.dblpress;
      case 'hold': return this.hold;
      case 'release': return this.release;
    }
  }

  setSlot(slot: Slot): void { this.endEdit(); this.activeSlot.set(slot); this.expanded.set(0); }

  /** Flip the active slot between firing every action at once and firing one per press (rotating). */
  toggleSlotMode(): void {
    const sig = this.currentSlotSignal();
    sig.set({ ...sig(), type: sig().type === 'sequential' ? 'allAtOnce' : 'sequential' });
    this.save();
  }

  // ── mutations ────────────────────────────────────────────────────────────
  addCommand(def: CommandDef): void {
    const sig = this.currentSlotSignal();
    const next = { ...sig(), commands: [...sig().commands, def.buildEmpty() as Command] };
    sig.set(next);
    this.expanded.set(next.commands.length - 1);
    this.save();
  }

  removeCommand(i: number): void {
    const sig = this.currentSlotSignal();
    sig.set({ ...sig(), commands: sig().commands.filter((_, k) => k !== i) });
    this.save();
  }

  updateCommand(i: number, cmd: Record<string, any>): void {
    const sig = this.currentSlotSignal();
    const cmds = [...sig().commands];
    cmds[i] = cmd as unknown as Command;
    sig.set({ ...sig(), commands: cmds });
    this.save();
  }

  toggleExpand(i: number): void { this.endEdit(); this.expanded.set(this.expanded() === i ? -1 : i); }

  /**
   * Moving away from an action ends its edit: save what is pending, then mark an undo checkpoint, so all changes to
   * one action are one undo step.
   */
  private endEdit(): void {
    if (this.saveTimer) {
      clearTimeout(this.saveTimer);
      this.saveTimer = undefined;
      this.flush(() => this.history.checkpoint());
    } else {
      this.history.checkpoint();
    }
  }

  // The whole header row is both a drag handle and a click target; the browser fires a
  // click after a real drag, so swallow that one so reordering doesn't also toggle expand.
  private dragging = false;
  onDragStarted(): void { this.dragging = true; }
  onDragEnded(): void { setTimeout(() => (this.dragging = false)); }
  onHeadClick(i: number): void { if (this.dragging) return; this.toggleExpand(i); }

  /** dialParams to preview in the action header — rotate slot only, and only for
   *  commands that actually map a range (those carry a dialParams object). */
  mapParams(cmd: Command): DialParams | null {
    return this.activeSlot() === 'rotate' ? ((cmd as Record<string, any>)['dialParams'] ?? null) : null;
  }

  drop(ev: CdkDragDrop<Command[]>): void {
    const sig = this.currentSlotSignal();
    const cmds = [...sig().commands];
    moveItemInArray(cmds, ev.previousIndex, ev.currentIndex);
    sig.set({ ...sig(), commands: cmds });
    this.save();
  }

  // ── knob settings ──────────────────────────────────────────────────────────
  clampDebounce(ms: number): number {
    return Number.isFinite(ms) ? Math.min(200, Math.max(0, Math.round(ms))) : 0;
  }

  setKnob<K extends keyof KnobSetting>(key: K, value: KnobSetting[K]): void {
    this.knob.update(k => ({ ...k, [key]: value }));
    this.save();
  }

  /** The id is stored as picked, Linear included, so a control follows the library entry it names even
   *  after that entry is retuned. The legacy flag is kept consistent with it so the setting round-trips
   *  the same whichever field an older reader looks at. */
  setCurve(id: string): void {
    if (id === EDIT_CURVES) {
      this.router.navigate(['/settings'], { queryParams: { tab: 'curves' } });
      return;
    }
    this.knob.update(k => ({ ...k, curve: id, logarithmic: id === LOGARITHMIC_ID }));
    this.save();
  }

  /** A stored overlay icon (else the default one) as an <img> src when it is a renderable image (custom upload data-URI, app-icon
   *  snapshot, a bundled classpath asset, or a local image file) rather than a bare letter fallback. */
  overlayIconPreview(field: OverlayIconKey): string | null {
    const k = this.knob();
    return overlayIconImageSrc(k[field] || k.overlayIcon) ?? null;
  }

  private overlayContext(slot: string): TemplateContext {
    return { serial: this.serial(), control: +this.index(), slot };
  }

  setOverlayIcon(field: OverlayIconKey, key: string): void {
    // Snapshot the picked app's real icon (a data-URI) so the overlay shows it even when that app is not
    // running; fall back to the bare key (the backend still resolves legacy process names — issue #121).
    const item = this.processItems().find(i => i.key === key);
    this.setKnob(field, item?.icon ?? key);
    this.iconPickerOpen.set(null);
  }

  /** Clear the per-control override so the overlay falls back to the command-derived icon. */
  clearOverlayIcon(field: OverlayIconKey): void {
    this.setKnob(field, '');
    this.iconPickerOpen.set(null);
  }

  /** Let the user pick any image file as the overlay icon (issue #122). We downscale it to a small PNG
   *  data-URI in the browser so it renders identically to app icons and keeps profiles.json compact. */
  async onCustomIcon(field: OverlayIconKey, ev: Event): Promise<void> {
    const input = ev.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file) return;
    try {
      this.setKnob(field, await downscaleImageToPng(file, 64));
      this.iconPickerOpen.set(null);
    } catch {
      this.toast.show('Could not read that image', { kind: 'error' });
    }
  }

  // ── persistence ──────────────────────────────────────────────────────────
  private save(): void {
    if (this.saveTimer) clearTimeout(this.saveTimer);
    this.saveTimer = setTimeout(() => this.flush(), 350);
  }

  /** Saves a pending edit at once; resolves whether there was one. */
  private saveNow(): Promise<boolean> {
    if (!this.saveTimer) return Promise.resolve(false);
    clearTimeout(this.saveTimer);
    return new Promise(resolve => this.flush(() => resolve(true), () => resolve(false)));
  }

  private flush(then?: () => void, failed?: () => void): void {
    this.saveTimer = undefined;
    const s = this.snap();
    if (!s) return;
    for (const slot of SLOTS) this.sent[slot] = clone(this.slotSignal(slot)());
    // Save to the profile being edited (the active one, or the base layer when reached via its chip).
    this.deviceService.setControlAssignments(s.serial, this.targetProfile(), this.idx(), {
      analog: this.rotate(),
      button: this.press(),
      dblButton: this.dblpress(),
      releaseButton: this.release(),
      holdButton: this.hold(),
      knobSetting: this.knob(),
    }).subscribe({ next: () => then?.(), error: () => { this.toast.show('Could not save assignment', { kind: 'error' }); failed?.(); } });
  }

  /** Return to wherever we came from (Home or Advanced), not always Advanced. */
  back(): void {
    if (history.length > 1) this.location.back();
    else this.router.navigate(['/']);
  }
}

function clone<T>(v: T | undefined): T | undefined {
  return v === undefined ? undefined : JSON.parse(JSON.stringify(v));
}

/**
 * Whether two saved values are the same, as the backend round-trips them: key order aside, and a missing, null or
 * empty entry the same as none.
 */
export function sameValue(a: unknown, b: unknown): boolean {
  return JSON.stringify(canonical(a)) === JSON.stringify(canonical(b));
}

function canonical(v: unknown): unknown {
  if (v === null || v === undefined) return undefined;
  if (Array.isArray(v)) return v.map(canonical);
  if (typeof v !== 'object') return v;
  const out: Record<string, unknown> = {};
  for (const key of Object.keys(v as object).sort()) {
    const value = canonical((v as Record<string, unknown>)[key]);
    if (value !== undefined) out[key] = value;
  }
  return out;
}

/** Read an image file and re-encode it as a PNG data-URI, scaled so its longest side is at most `max` px
 *  (aspect preserved). Runs entirely in the browser; the PNG is what the backend overlay decoder expects. */
function downscaleImageToPng(file: File, max: number): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onerror = () => reject(reader.error ?? new Error('read failed'));
    reader.onload = () => {
      const img = new Image();
      img.onerror = () => reject(new Error('decode failed'));
      img.onload = () => {
        const scale = Math.min(1, max / Math.max(img.width, img.height));
        const w = Math.max(1, Math.round(img.width * scale));
        const h = Math.max(1, Math.round(img.height * scale));
        const canvas = document.createElement('canvas');
        canvas.width = w;
        canvas.height = h;
        const ctx = canvas.getContext('2d');
        if (!ctx) { reject(new Error('no 2d context')); return; }
        ctx.drawImage(img, 0, 0, w, h);
        resolve(canvas.toDataURL('image/png'));
      };
      img.src = reader.result as string;
    };
    reader.readAsDataURL(file);
  });
}
