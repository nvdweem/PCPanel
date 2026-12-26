import { AutofocusDirective } from '../../ui/autofocus.directive';
import { ChangeDetectionStrategy, Component, computed, DestroyRef, effect, ElementRef, inject, input, signal, untracked, viewChild, WritableSignal } from '@angular/core';
import { HistoryService } from '../../services/history.service';
import { httpResource } from '@angular/common/http';
import { Location, NgTemplateOutlet } from '@angular/common';
import { Router } from '@angular/router';
import { MidiStatusService } from '../../features/midi-device/midi-status.service';
import { CdkDragDrop, DragDropModule, moveItemInArray, transferArrayItem } from '@angular/cdk/drag-drop';
import { ConnectedPosition, OverlayModule } from '@angular/cdk/overlay';
import { DeviceStateService } from '../../services/device-state.service';
import { sameValue, SentValues } from '../../services/sent-values';
import { DeviceService } from '../../services/device.service';
import { IntegrationDataService } from '../../features/commands/integration-data.service';
import { DeviceCapabilitiesService } from '../../services/device-capabilities.service';
import { OutputDefaultDto, OutputSetting, Bank, Command, Commands, ControlBanks, CurveDefinition, DeviceSnapshotDto, KnobSetting, ProfileSnapshotDto } from '../../models/generated/backend.types';
import { AppPickerComponent, IconComponent, PopupFitDirective, SegmentedComponent, SegmentOption, SelectComponent, SelectOption, TemplateInputComponent, ToastService } from '../../ui';
import { TemplateContext } from '../../services/template.service';
import { safeResource } from '../../services/safe-resource';
import { activeBankIndex, activeBankName, missingBank } from '../../services/banks';
import { SettingsService } from '../../services/settings.service';
import { BUILT_IN_DEFAULTS, curveFn, LINEAR_ID, LOGARITHMIC_ID } from '../../features/curves/curve.util';
import { CommandDef, CommandKind, COMMAND_BY_TYPE } from '../../features/commands/command-catalog';
import { CommandFieldsComponent } from '../../features/commands/command-fields.component';
import { CommandPickerComponent, OtherSlot } from '../../features/commands/command-picker.component';
import { commandIcon } from '../../features/commands/command-rows';
import { commandTitle } from '../../features/commands/describe-command';
import { MappingPreviewComponent } from '../../features/commands/mapping-preview.component';
import { actionCurve, DialParams } from '../../features/commands/mapping-curve.util';
import { ControlLightingComponent } from '../../features/lighting/control-lighting.component';
import { LightTargetComponent } from '../../features/lighting/light-target.component';
import { LightingBarComponent } from '../../features/lighting/lighting-bar.component';
import { LightingParamsComponent } from '../../features/lighting/lighting-params.component';
import { LightingEditor } from '../../features/lighting/lighting-editor.service';
import { AppFrameComponent } from '../../features/frame/app-frame.component';
import { DeviceRendererComponent } from '../../devices/visual/device-renderer.component';
import { ControlClick, controlRouteIndex } from '../../devices/visual/control-click';
import { counterpart, DeviceFunctionService } from '../../devices/visual/device-functions';
import { FunctionSwitchComponent } from '../../devices/visual/function-switch.component';
import { clickKindOf } from '../../devices/visual/template-device.component';
import { KINDS } from '../../features/template-builder/template-model';
import { analogPct, overlayIconImageSrc } from '../../devices/visual/device-visual.util';
import { ControlView, ControlViewService } from './control-view.service';
import { ControlNotificationsComponent, NotificationKind } from '../../features/notifications/control-notifications.component';
import { copyText } from '../../services/copy-text';

type Slot = 'rotate' | 'press' | 'dblpress' | 'hold' | 'release';
const SLOTS: readonly Slot[] = ['rotate', 'press', 'dblpress', 'hold', 'release'];
/** Where each slot's actions live in a profile snapshot. */
const SLOT_DATA = {
  rotate: 'dialData', press: 'buttonData', dblpress: 'dblButtonData', hold: 'holdButtonData', release: 'releaseButtonData',
} as const satisfies Record<Slot, keyof ProfileSnapshotDto>;
/** Where a bank keeps each slot. */
const BANK_DATA = {
  rotate: 'dialData', press: 'buttonData', dblpress: 'dblButtonData', hold: 'holdButtonData', release: 'releaseButtonData',
} as const satisfies Record<Slot, keyof Bank>;

interface SlotView { slot: Slot; title: string; glyph: string; }

const EMPTY_KNOB: KnobSetting = {
  minTrim: 0, maxTrim: 100, logarithmic: false, overlayIcon: '', overlayName: '', buttonDebounce: 50,
  turnOverlayIcon: '', turnOverlayName: '',
  pressOverlayIcon: '', pressOverlayName: '', dblPressOverlayIcon: '', dblPressOverlayName: '',
  holdOverlayIcon: '', holdOverlayName: '', releaseOverlayIcon: '', releaseOverlayName: '',
};
const DEFAULT_DEBOUNCE = EMPTY_KNOB.buttonDebounce;

type OverlayIconKey = 'overlayIcon' | 'turnOverlayIcon' | 'pressOverlayIcon' | 'dblPressOverlayIcon' | 'holdOverlayIcon' | 'releaseOverlayIcon';
type OverlayNameKey = 'overlayName' | 'turnOverlayName' | 'pressOverlayName' | 'dblPressOverlayName' | 'holdOverlayName' | 'releaseOverlayName';

/** One overlay icon + name pair: the control's default, or an action slot's own. */
interface OverlayField {
  icon: OverlayIconKey;
  name: OverlayNameKey;
  context: TemplateContext;
}

/** The overlay fields of each action slot. */
const SLOT_OVERLAY: Record<Slot, { icon: OverlayIconKey; name: OverlayNameKey }> = {
  rotate: { icon: 'turnOverlayIcon', name: 'turnOverlayName' },
  press: { icon: 'pressOverlayIcon', name: 'pressOverlayName' },
  dblpress: { icon: 'dblPressOverlayIcon', name: 'dblPressOverlayName' },
  hold: { icon: 'holdOverlayIcon', name: 'holdOverlayName' },
  release: { icon: 'releaseOverlayIcon', name: 'releaseOverlayName' },
};
const KNOB_SLOTS: SlotView[] = [
  { slot: 'rotate', title: 'Rotate', glyph: '↻' },
  { slot: 'press', title: 'Single press', glyph: '●' },
  { slot: 'dblpress', title: 'Double press', glyph: '●●' },
  { slot: 'hold', title: 'Hold', glyph: '━' },
  { slot: 'release', title: 'On release', glyph: '○' },
];
/** A template field for what one output of the control shows. */
/** An output's template field; a display that shows several lines has one field per line, stored as one text with a line break between them. */
/** What an empty output field comes down to: the sentence under it, and what it gives now. */
interface EmptyOutput { text: string; now?: string | null; light?: boolean; }
interface OutputField { key: 'text' | 'condition'; label: string; placeholder: string; context: TemplateContext; lines?: number; }
/** A level output: a motor fader moves with its actions or stays put; an LED ring can also show a value of its own. */
interface LevelField { label: string; options: SegmentOption<LevelChoice>[]; context: TemplateContext; }
type LevelChoice = 'actions' | 'none' | 'value';
const SLIDER_SLOTS: SlotView[] = [{ slot: 'rotate', title: 'Slide', glyph: '↕' }];
const TURN_SLOTS: SlotView[] = [KNOB_SLOTS[0]];
const BUTTON_SLOTS: SlotView[] = KNOB_SLOTS.slice(1);
/** The layout kinds that only show something; their items are numbered apart from the controls that send. */
const OUTPUT_KINDS = ['display', 'segmentDisplay', 'led', 'meter'];
/** Last entry of the curve picker: opens the library rather than selecting a curve. */
const EDIT_CURVES = '__edit-curves__';
/** Largest zoom of the device in the rail; it shrinks to fit a narrower or shorter rail. */
const RAIL_DEVICE_ZOOM = 1.1;
/** The smallest the rail's device gets on a short window; below it, the rail scrolls. */
const MIN_RAIL_DEVICE_ZOOM = 0.5;

/**
 * One control of a device. The rail holds the lighting row and the device itself (to pick another control); the main
 * column switches between the control's actions, every slot as a stacked card, and its color: its per-control lighting,
 * or the device-wide mode's parameters. The logo has color only.
 */
@Component({
  selector: 'app-control',
  standalone: true,
  imports: [
    ControlNotificationsComponent,
    PopupFitDirective,
    AppFrameComponent, DragDropModule, OverlayModule, NgTemplateOutlet, IconComponent, SelectComponent,
    AppPickerComponent, CommandFieldsComponent, ControlLightingComponent, LightingBarComponent, LightingParamsComponent,
    MappingPreviewComponent, CommandPickerComponent, TemplateInputComponent, DeviceRendererComponent, SegmentedComponent,
    LightTargetComponent, FunctionSwitchComponent, AutofocusDirective,
  ],
  providers: [LightingEditor],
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
  private readonly midiStatus = inject(MidiStatusService);
  private readonly location = inject(Location);
  private readonly host = inject(ElementRef<HTMLElement>);
  readonly lighting = inject(LightingEditor);
  readonly views = inject(ControlViewService);

  readonly serial = input.required<string>();
  /** The analog index as a string, "b<index>" for a standalone button, or "logo". */
  readonly index = input.required<string>();
  readonly isLogo = computed(() => this.index() === 'logo');
  readonly isButton = computed(() => this.index().startsWith('b'));
  /** A display or light that is not part of a control that takes input. */
  readonly isOutput = computed(() => this.index().startsWith('o'));
  readonly idx = computed(() => this.isLogo() ? -1 : +(this.isButton() || this.isOutput() ? this.index().substring(1) : this.index()));
  readonly slot = input<string>('');                   // optional ?slot= query param: scroll to that slot
  readonly editProfile = input<string>('', { alias: 'profile' }); // optional ?profile=: edit this profile (e.g. the base layer) instead of the active one

  /** The live snapshot, else the last one seen: a device that disconnects stays editable until it is back. */
  private readonly liveSnap = this.state.snapshotFor(this.serial);
  private lastSnap: DeviceSnapshotDto | null = null;
  readonly snap = computed(() => {
    const live = this.liveSnap();
    if (live) this.lastSnap = live;
    else if (this.lastSnap && this.lastSnap.serial !== this.serial()) this.lastSnap = null;
    return live ?? this.lastSnap;
  });
  readonly disconnected = computed(() => !this.liveSnap() && !!this.snap());

  /** The profile actually being edited: the ?profile= override, else the device's active profile. */
  readonly targetProfile = computed(() => this.editProfile() || this.snap()?.currentProfile || '');
  /** True when editing a profile other than the active one (so the UI can flag it). */
  readonly editingOtherProfile = computed(() => !!this.editProfile() && this.editProfile() !== (this.snap()?.currentProfile ?? ''));

  /** Capabilities from the shown snapshot, so a disconnected device keeps its layout (a slider stays a slider). */
  private readonly liveCaps = this.capsService.forSerial(this.serial);
  private readonly caps = this.capsService.forDescriptor(computed(() => this.snap()?.descriptor ?? this.liveCaps.descriptor()));
  /** "Show control assignments in UI" setting — gates the device-visual chips, as on Home. */
  readonly showAssignments = computed(() => this.settings.current()?.mainUIIcons ?? true);
  readonly processItems = computed(() => this.integrations.processItems());
  /**
   * Re-reads the running-application list before the picker shows it: the list is fetched once per page
   * load and cached, so without this it shows whatever was running when the page opened (#151).
   */
  refreshProcesses(): void { this.integrations.refreshProcesses(); }
  readonly isSlider = computed(() => !this.isLogo() && !this.isButton() && this.caps.isSlider(this.idx()));
  /** Position of this control among the device's sliders (S(n)), or -1 if it isn't one. */
  readonly sliderNum = computed(() => this.caps.sliderNumber(this.idx()));
  /** The control's own slots: those of its first bank. */
  private readonly ownSlots = computed(() => {
    if (this.isLogo() || this.isOutput()) return [];
    if (this.isButton()) return BUTTON_SLOTS;
    if (this.isSlider()) return SLIDER_SLOTS;
    // A PCPanel knob is always pressable; another device's knob only when its descriptor says so.
    return this.caps.isPcPanel() || this.caps.hasButton(this.idx()) ? KNOB_SLOTS : TURN_SLOTS;
  });
  /** Every bank holds all the control's slots. */
  readonly slots = this.ownSlots;

  // ── banks ────────────────────────────────────────────────────────────────
  /** Which bank the action cards edit: 0 is the control's own actions. */
  readonly editBank = signal(0);
  /** The control's further banks as this page holds them. */
  readonly bankData = signal<ControlBanks | null>(null);
  /** The slots of the further bank the cards edit. */
  private readonly bankSlots: Record<Slot, WritableSignal<Commands>> = {
    rotate: signal(emptyCommands()), press: signal(emptyCommands()), dblpress: signal(emptyCommands()),
    hold: signal(emptyCommands()), release: signal(emptyCommands()),
  };
  /** Any control with actions can have banks. */
  readonly bankable = computed(() => this.ownSlots().length > 0);
  /** A control without banks shows plain actions; its first bank holds those same actions. */
  readonly hasBanks = computed(() => !!(this.bankData()?.firstName || this.bankData()?.banks?.length));
  readonly bankNames = computed(() => {
    const data = this.bankData();
    return [data?.firstName || 'Bank 1', ...(data?.banks ?? []).map((b, i) => b.name || `Bank ${i + 2}`)];
  });
  /** The bank the control runs now, marked on its chip whichever bank the cards edit. */
  readonly activeBank = computed(() => this.hasBanks() ? activeBankIndex(this.bankData(), this.snap()?.activeBank) : null);
  /** The profile's active bank when this control lacks it, and so runs its first one. */
  readonly bankInstead = computed(() => this.hasBanks() ? missingBank(this.bankNames(), activeBankName(this.snap())) : null);
  readonly bankLiveText = computed(() => this.bankInstead() ? `Runs now, while ${this.bankInstead()} is active` : 'Active now');
  /** The bank chip whose name is being typed. */
  readonly namingBank = signal<number | null>(null);
  readonly addBankOpen = signal(false);
  /** The pointer is on the (?) of "create bank". */
  readonly bankHelp = signal(false);
  /** The profile being edited, as the snapshot shows it. */
  private readonly editedSnapshot = computed(() => {
    const s = this.snap();
    const editing = this.editProfile();
    return editing && s?.baseLayerSnapshot?.name === editing ? s.baseLayerSnapshot : s?.currentProfileSnapshot;
  });
  /** The profile's banks in order (saved ones only). */
  private readonly profileBanks = computed(() => this.editedSnapshot()?.bankOrder ?? []);
  /** Banks of the profile this control lacks, by name, in the profile's order: what the add bank list offers. */
  readonly otherBanks = computed(() => {
    const own = new Set((this.hasBanks() ? this.bankNames() : []).map(n => n.toLowerCase()));
    return this.profileBanks().filter(n => !own.has(n.toLowerCase())).map(name => ({ name }));
  });

  /** A bank chip being dragged to another place: where the pointer is, and whether it moved far enough to be a drag. */
  readonly bankDrag = signal<{ index: number; x: number; y: number; moved: boolean; startX: number; startY: number } | null>(null);
  /** Where the dragged bank lands: before the chip with this index (one past the last: at the end). */
  readonly bankDrop = signal<number | null>(null);
  private bankDragged = false;

  /** A bank chip can be dragged to another place: that changes the order of the profile's banks, on every control. */
  bankPointerDown(event: PointerEvent, index: number): void {
    if (event.button !== 0 || this.bankNames().length < 2 || (event.target as HTMLElement).closest('.chip-icon')) return;
    const chip = event.currentTarget as HTMLElement;
    chip.setPointerCapture(event.pointerId);
    this.bankDrag.set({ index, x: event.clientX, y: event.clientY, moved: false, startX: event.clientX, startY: event.clientY });
    const move = (e: PointerEvent) => this.bankPointerMove(e, chip);
    const end = (e: PointerEvent) => {
      chip.removeEventListener('pointermove', move);
      chip.removeEventListener('pointerup', end);
      chip.removeEventListener('pointercancel', end);
      this.bankPointerUp(e.type === 'pointerup');
    };
    chip.addEventListener('pointermove', move);
    chip.addEventListener('pointerup', end);
    chip.addEventListener('pointercancel', end);
  }

  private bankPointerMove(event: PointerEvent, chip: HTMLElement): void {
    const drag = this.bankDrag();
    if (!drag) return;
    const moved = drag.moved || Math.hypot(event.clientX - drag.startX, event.clientY - drag.startY) > 4;
    this.bankDrag.set({ ...drag, x: event.clientX + 8, y: event.clientY + 10, moved });
    if (!moved) return;
    // the nearest bank decides: before it on its left half, after it on its right half
    let best: { index: number; after: boolean; distance: number } | null = null;
    for (const el of Array.from(chip.parentElement?.querySelectorAll<HTMLElement>('[data-bank]') ?? [])) {
      const index = +el.dataset['bank']!;
      const r = el.getBoundingClientRect();
      const distance = Math.hypot(event.clientX - (r.left + r.width / 2), event.clientY - (r.top + r.height / 2));
      if (!best || distance < best.distance) best = { index, after: event.clientX > r.left + r.width / 2, distance };
    }
    this.bankDrop.set(best ? best.index + (best.after ? 1 : 0) : null);
  }

  private bankPointerUp(drop: boolean): void {
    const drag = this.bankDrag();
    const slot = this.bankDrop();
    this.bankDrag.set(null);
    this.bankDrop.set(null);
    if (!drag?.moved) return;
    this.bankDragged = true; // the click that ends a drag doesn't select
    setTimeout(() => this.bankDragged = false);
    if (drop && slot != null) this.moveBank(drag.index, slot);
  }

  bankClicked(index: number): void {
    if (!this.bankDragged) this.selectBank(index);
  }

  /** Moves bank {@code from} to before the chip at {@code slot}, in the profile's order, so on every control. */
  private async moveBank(from: number, slot: number): Promise<void> {
    const names = this.bankNames();
    if (slot === from || slot === from + 1) return;
    const moving = names[from];
    const before = slot < names.length ? names[slot] : null;
    const after = names[names.length - 1];
    const s = this.snap();
    if (!s) return;
    await this.saveNow(); // the profile knows this control's banks first
    const order = [...this.profileBanks()];
    for (const n of names) if (!order.some(o => o.toLowerCase() === n.toLowerCase())) order.push(n);
    const rest = order.filter(n => n.toLowerCase() !== moving.toLowerCase());
    const at = before ? rest.findIndex(n => n.toLowerCase() === before.toLowerCase())
      : rest.findIndex(n => n.toLowerCase() === after.toLowerCase()) + 1;
    rest.splice(at < 0 ? rest.length : at, 0, moving);
    this.editAfterSnapshot = this.bankNames()[this.editBank()];
    this.deviceService.orderBanks(s.serial, this.targetProfile(), rest)
      .subscribe({ error: () => this.toast.show('Could not change the order of the banks', { kind: 'error' }) });
  }

  selectBank(index: number, keepEdits = true): void {
    if (keepEdits) this.keepBankEdits();
    this.editBank.set(index);
    const bank = index > 0 ? this.bankData()?.banks?.[index - 1] : undefined;
    for (const slot of SLOTS) this.bankSlots[slot].set(clone(bank?.[BANK_DATA[slot]]) ?? emptyCommands());
    this.expanded.set(null);
  }

  /** "create bank" or "add bank": the profile's banks to pick from, or at once a new bank to name. */
  addBankClicked(): void {
    if (this.otherBanks().length) this.addBankOpen.update(o => !o);
    else this.newBank();
  }

  /** A bank of the profile: the first one holds the actions the control has, a next one is empty. */
  pickBank(bank: { name: string }): void {
    this.addBankOpen.set(false);
    this.addBank(bank.name);
  }

  /** A bank whose name is typed in its chip. */
  newBank(): void {
    this.addBankOpen.set(false);
    const taken = new Set([...this.profileBanks(), ...(this.hasBanks() ? this.bankNames() : [])].map(n => n.toLowerCase()));
    let n = 1;
    while (taken.has(`bank ${n}`)) n++;
    this.namingBank.set(this.addBank(`Bank ${n}`));
  }

  private addBank(name: string): number {
    this.keepBankEdits();
    const data: ControlBanks = clone(this.bankData()) ?? { banks: [] };
    if (!this.hasBanks()) {
      data.firstName = name;
      this.bankData.set(data);
      this.selectBank(0, false);
      this.save();
      return 0;
    }
    data.banks.push({ id: `bank-${Date.now().toString(36)}`, name });
    this.bankData.set(data);
    this.selectBank(data.banks.length, false);
    this.save();
    return data.banks.length;
  }

  /** Ends typing a bank's name: an empty name keeps the one it had. */
  nameBank(index: number, name: string): void {
    if (this.namingBank() !== index) return;
    this.namingBank.set(null);
    if (name.trim() && name.trim() !== this.bankNames()[index]) this.renameBank(index, name.trim());
  }

  /**
   * Renames a bank. A bank the profile has is renamed on every control that has it; a name another bank has is refused.
   * A bank only this page knows yet (just added) takes the name, and joins the profile's bank of that name.
   */
  async renameBank(index: number, name: string): Promise<void> {
    const old = this.bankNames()[index];
    const lower = name.toLowerCase();
    if (this.bankNames().some((n, i) => i !== index && n.toLowerCase() === lower)) {
      this.toast.show(`This control already has a bank named ${name}`, { kind: 'error' });
      return;
    }
    const saved = this.profileBanks().some(n => n.toLowerCase() === old.toLowerCase());
    if (saved && old.toLowerCase() !== lower && this.profileBanks().some(n => n.toLowerCase() === lower)) {
      this.toast.show(`The profile already has a bank named ${name}`, { kind: 'error' });
      return;
    }
    this.keepBankEdits();
    const data: ControlBanks = clone(this.bankData()) ?? { banks: [] };
    if (index === 0) data.firstName = name;
    else data.banks[index - 1].name = name;
    this.bankData.set(data);
    const s = this.snap();
    if (!saved || !s) {
      this.save();
      return;
    }
    await this.saveNow();
    this.sentBanks.add(data); // the rename echoes back as this
    this.deviceService.renameBank(s.serial, this.targetProfile(), old, name)
      .subscribe({ error: () => this.toast.show('Could not rename the bank', { kind: 'error' }) });
  }

  /**
   * Removes a bank from this control only. Without the first bank the next one moves into the control's own actions;
   * without the only bank the control has plain actions again, the ones it had.
   */
  removeBank(index: number): void {
    this.keepBankEdits();
    const data: ControlBanks = clone(this.bankData()) ?? { banks: [] };
    if (index > 0) {
      data.banks.splice(index - 1, 1);
    } else if (data.banks.length) {
      const [next] = data.banks.splice(0, 1);
      for (const slot of SLOTS) this.ownSig(slot).set(clone(next[BANK_DATA[slot]]) ?? emptyCommands());
      data.firstName = next.name || 'Bank 1';
    } else {
      data.firstName = undefined;
    }
    this.bankData.set(data);
    this.selectBank(index > 0 ? index - 1 : 0, false);
    this.save();
  }

  /** Writes the cards' edits of a further bank into the bank list the page holds; a slot without actions is left out. */
  private keepBankEdits(): void {
    const index = this.editBank();
    const data = this.bankData();
    if (index <= 0 || !data?.banks?.[index - 1]) return;
    const next = clone(data)!;
    const bank = { ...next.banks[index - 1] };
    for (const slot of SLOTS) {
      const value = this.bankSlots[slot]();
      bank[BANK_DATA[slot]] = value.commands.length ? clone(value) : undefined;
    }
    next.banks[index - 1] = bank;
    this.bankData.set(next);
  }

  /** The control's default overlay icon and name: shown for any action slot without its own, and for a slider. */
  readonly defaultOverlay = computed<OverlayField>(() => ({ icon: 'overlayIcon', name: 'overlayName', context: this.overlayContext('overlay') }));

  /** The open popup: 'control' (the control's gear), 'gear:<slot>' or 'map:<slot>:<i>'; null when none is open. */
  readonly popup = signal<string | null>(null);
  /** The expanded action, as '<slot>:<i>'. */
  readonly expanded = signal<string | null>(null);
  readonly lightingMode = computed(() => this.lighting.config()?.lightingMode ?? null);
  /** The device's views: Color when it has colored lights, Outputs when it shows things (motor faders, rings, lights,
   *  displays); each is disabled on a control without it. */
  readonly viewOptions = computed<SegmentOption<ControlView>[]>(() => {
    const options: SegmentOption<ControlView>[] = [{ value: 'actions', label: 'Actions', icon: 'zap', disabled: this.isLogo() }];
    if (this.lighting.hasGlobalLighting()) options.push({ value: 'color', label: 'Color', icon: 'droplet', disabled: this.isOutput() });
    if (this.deviceHasOutputs()) options.push({ value: 'outputs', label: 'Outputs', icon: 'monitor', disabled: !this.hasOutputs() });
    return options;
  });
  /** The view shown: the page-wide choice when this control has it, else the first view it has. */
  readonly view = computed<ControlView>(() => {
    const options = this.viewOptions().filter(o => !o.disabled);
    const choice = this.views.view();
    return options.some(o => o.value === choice) ? choice : options[0]?.value ?? 'actions';
  });
  readonly hasActions = computed(() => !this.isLogo() && !this.isOutput());
  /** Whether the control has actions: a display or light only shows something, and a button the template gives no message sends nothing. */
  readonly controlActs = computed(() => this.hasActions() && !this.layoutItem()?.silent);
  /** What the Actions view says for a control without actions: what it does and where that is set, where the app knows. */
  readonly noActionsText = computed(() => {
    const item = this.layoutItem();
    const name = this.isOutput() ? 'The ' + lowerFirst(this.title()) : this.title();
    if (item && this.isOutput() && (item.kind === 'display' || item.kind === 'segmentDisplay')) return `${name} shows text. Set it under Outputs.`;
    if (item && this.isOutput() && item.kind === 'led') return `${name} is on, off or blinking. Set it under Outputs.`;
    if (item && this.isOutput() && item.kind === 'meter') return `${name} shows a level. Set it under Outputs.`;
    if (item?.silent && item.switchesTo) {
      const layout = this.caps.descriptor()?.layout;
      const nameOf = (id: string) => layout?.functions?.find(f => f.id === id)?.name ?? id;
      // with a second button that switches back to normal, each button switches one way
      const oneWay = layout?.items.some(i => i !== item && i.switchesTo === 'normal');
      return oneWay || item.switchesTo === 'normal'
        ? `${name} switches the device to ${nameOf(item.switchesTo)}.`
        : `${name} switches the device between ${nameOf('normal')} and ${nameOf(item.switchesTo)}.`;
    }
    if (item?.silent) return `First choose what ${name} sends. Then you can add actions here.`;
    return `${name} cannot have actions`;
  });
  /** The template of a control that sends nothing yet, where its message is chosen. */
  readonly templateToEdit = computed(() => {
    const item = this.layoutItem();
    return item?.silent && !item.switchesTo ? this.midiStatus.of(this.serial())?.templateId ?? null : null;
  });

  /** Opens the template editor with this control selected. */
  editTemplate(): void {
    const templateId = this.templateToEdit();
    const item = this.layoutItem();
    if (templateId && item) this.router.navigate(['/midi/templates', templateId], { queryParams: { device: this.serial(), control: item.controlId } });
  }
  /** A control without actions (the logo, a display) makes its own view the choice, however the page was opened. */
  private readonly ownViewChosen = effect(() => {
    if (!this.hasActions()) {
      const own: ControlView = this.isLogo() ? 'color' : 'outputs';
      if (untracked(this.views.view) !== own) untracked(() => this.views.set(own));
    }
  });
  readonly deviceHasOutputs = computed(() => {
    const d = this.caps.descriptor();
    return !!d?.layout && (d.analogOutputs.length > 0 || d.lightOutputs.length > 0
      || d.layout.items.some(i => i.kind === 'display' || i.kind === 'segmentDisplay' || i.kind === 'meter'));
  });
  readonly hasOutputs = computed(() => this.outputFields().length > 0 || !!this.levelField() || !!this.meterField());

  /**
   * Where the control's notifications are set: a control with a color under Color, a light that is only on or off and a
   * display under Outputs; null for a control without a light or display.
   */
  readonly notificationPlace = computed<{ view: ControlView; key: string; kind: NotificationKind; lines: number } | null>(() => {
    const d = this.caps.descriptor();
    if (!d || this.isOutput() && this.lighting.hasGlobalLighting()) return null;
    if (this.lighting.hasGlobalLighting()) {
      if (this.isLogo()) return this.caps.hasLogo() ? { view: 'color', key: 'logo', kind: 'color', lines: 1 } : null;
      if (this.isButton()) return null;
      const key = this.isSlider() ? `slider:${this.sliderNum()}` : `knob:${this.caps.knobs().findIndex(k => k.index === this.idx())}`;
      return key.endsWith(':-1') ? null : { view: 'color', key, kind: 'color', lines: 1 };
    }
    if (!d.layout || this.isLogo()) return null;
    const display = d.layout.items.find(i => i.index === this.idx() && (i.kind === 'display' || i.kind === 'segmentDisplay'));
    if (display) return { view: 'outputs', key: `control:${this.idx()}`, kind: 'display', lines: Math.max(1, display.lines ?? 1) };
    if (d.lightOutputs.some(l => l.index === this.idx())) return { view: 'outputs', key: `control:${this.idx()}`, kind: 'onoff', lines: 1 };
    return null;
  });

  /** A meter: what it shows the level of, by default what the control it follows controls. */
  readonly meterField = computed<{ follow: string; context: TemplateContext } | null>(() => {
    const d = this.caps.descriptor();
    const meter = d?.layout?.items.find(i => i.index === this.idx() && i.kind === 'meter');
    if (!meter || this.isLogo()) return null;
    const followed = meter.follows == null ? undefined : d!.layout!.items.find(i => i.index === meter.follows);
    return { follow: followed ? `What ${followed.label} controls (else default speakers)` : 'Default speakers', context: this.templateContext('rotate') };
  });

  /** The meter's "A value" choice: a number from a template instead of how loud something plays. */
  readonly meterValueKey = '\u0000value';
  readonly meterExtra: SelectOption<string>[] = [{ value: this.meterValueKey, label: 'A value' }];
  readonly meterSource = computed(() => this.outputSetting().level === 'value' ? this.meterValueKey : this.outputSetting().audioSource ?? '');

  setAudioSource(value: string): void {
    this.setOutputs(value === this.meterValueKey
      ? { level: 'value', audioSource: undefined }
      : { level: undefined, levelValue: undefined, audioSource: value || undefined });
  }
  /** The overlay icon whose picker is open. */
  readonly iconPickerOpen = signal<OverlayIconKey | null>(null);

  // Local editable state, seeded once per (serial,index).
  readonly rotate = signal<Commands>(emptyCommands());
  readonly press = signal<Commands>(emptyCommands());
  readonly dblpress = signal<Commands>(emptyCommands());
  readonly release = signal<Commands>(emptyCommands());
  readonly hold = signal<Commands>(emptyCommands());
  readonly knob = signal<KnobSetting>(EMPTY_KNOB);
  private loadedKey = '';
  private saveTimer?: ReturnType<typeof setTimeout>;

  private readonly railEl = viewChild<ElementRef<HTMLElement>>('rail');
  private readonly railDeviceEl = viewChild<ElementRef<HTMLElement>>('railDevice');
  /** Zoom of the device in the rail: {@link RAIL_DEVICE_ZOOM}, or less where the rail is narrower than the device. */
  readonly railZoom = signal(RAIL_DEVICE_ZOOM);

  readonly popupBelowEnd: ConnectedPosition[] = [
    { originX: 'end', originY: 'bottom', overlayX: 'end', overlayY: 'top', offsetY: 8 },
    { originX: 'end', originY: 'top', overlayX: 'end', overlayY: 'bottom', offsetY: -8 },
  ];
  readonly popupBelowStart: ConnectedPosition[] = [
    { originX: 'start', originY: 'bottom', overlayX: 'start', overlayY: 'top', offsetY: 8 },
    { originX: 'start', originY: 'top', overlayX: 'start', overlayY: 'bottom', offsetY: -8 },
  ];

  constructor() {
    effect(() => this.lighting.serial.set(this.serial()));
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
      const key = `${this.serial()}:${this.index()}:${editing}:${this.history.applied()}`;
      if (!s || key === this.loadedKey) return;
      this.loadedKey = key;
      if (this.saveTimer) clearTimeout(this.saveTimer);
      this.saveTimer = undefined;
      // Seed from the profile being edited: the base-layer snapshot when ?profile= targets it, else the active one.
      const snapProfile = editing && s.baseLayerSnapshot?.name === editing ? s.baseLayerSnapshot : s.currentProfileSnapshot;
      untracked(() => {
        this.rotate.set(clone(snapProfile?.dialData?.[String(i)]) ?? emptyCommands());
        this.press.set(clone(snapProfile?.buttonData?.[String(i)]) ?? emptyCommands());
        this.dblpress.set(clone(snapProfile?.dblButtonData?.[String(i)]) ?? emptyCommands());
        this.release.set(clone(snapProfile?.releaseButtonData?.[String(i)]) ?? emptyCommands());
        this.hold.set(clone(snapProfile?.holdButtonData?.[String(i)]) ?? emptyCommands());
        this.knob.set({ ...EMPTY_KNOB, ...(snapProfile?.knobSettings?.[String(i)] ?? {}) });
        this.bankData.set(clone(snapProfile?.banks?.[String(i)]) ?? null);
        this.seenBanks = clone(snapProfile?.banks?.[String(i)]);
        this.selectBank(activeBankIndex(this.bankData(), s.activeBank), false);
        this.expanded.set(null);
        this.popup.set(null);
        const want = this.slot();
        if (want) setTimeout(() => this.host.nativeElement.querySelector(`[data-slot="${want}"]`)?.scrollIntoView({ block: 'start' }));
        this.sentBanks.clear();
        this.seenKnob = snapProfile?.knobSettings?.[String(i)];
        this.sentKnob.clear();
        for (const slot of SLOTS) {
          this.seen[slot] = snapProfile?.[SLOT_DATA[slot]]?.[String(i)];
          this.sent[slot].clear();
        }
      });
    });
    // A slot, the banks or the control's settings changed somewhere else (the panel's choose-app button, an agent, another
    // window) replace what is here, so the
    // next save of this page doesn't write the old actions back. The page's own saves echo back as the same value.
    effect(() => {
      const s = this.snap();
      const i = this.idx();
      const editing = this.editProfile();
      if (!s || !this.loadedKey) return;
      const snapProfile = editing && s.baseLayerSnapshot?.name === editing ? s.baseLayerSnapshot : s.currentProfileSnapshot;
      untracked(() => {
        const banks = snapProfile?.banks?.[String(i)];
        if (!sameValue(banks, this.seenBanks)) {
          this.seenBanks = clone(banks);
          if (!this.sentBanks.cameBack(banks) && !sameValue(banks, this.bankData())) {
            const editing = this.editAfterSnapshot ?? this.bankNames()[this.editBank()];
            this.editAfterSnapshot = undefined;
            this.bankData.set(clone(banks) ?? null);
            const at = this.bankNames().findIndex(n => n.toLowerCase() === editing?.toLowerCase());
            this.selectBank(at >= 0 ? at : Math.min(this.editBank(), banks?.banks?.length ?? 0), false);
          }
        }
        const knob = snapProfile?.knobSettings?.[String(i)];
        if (!sameValue(knob, this.seenKnob)) {
          this.seenKnob = knob;
          // An edit made here that is about to be saved stays.
          if (!this.sentKnob.cameBack(knob) && !this.saveTimer) this.knob.set({ ...EMPTY_KNOB, ...(clone(knob) ?? {}) });
        }
        for (const slot of SLOTS) {
          const value = snapProfile?.[SLOT_DATA[slot]]?.[String(i)];
          if (sameValue(value, this.seen[slot])) continue;
          this.seen[slot] = value;
          const local = this.ownSig(slot);
          if (this.sent[slot].cameBack(value) || sameValue(value, local())) continue;
          local.set(clone(value) ?? emptyCommands());
          const open = this.expanded();
          if (open?.startsWith(`${slot}:`) && Number(open.slice(slot.length + 1)) >= local().commands.length) this.expanded.set(null);
        }
      });
    });
    // Fit the device to the rail.
    effect(onCleanup => {
      const rail = this.railEl()?.nativeElement;
      const device = this.railDeviceEl()?.nativeElement;
      if (!rail || !device) return;
      const observer = new ResizeObserver(() => untracked(() => this.fitRailDevice(rail, device)));
      observer.observe(rail);
      observer.observe(device);
      onCleanup(() => observer.disconnect());
    });
  }

  /** Fits the device in the rail: within its width, and within the height left below the lighting row, so the whole
   *  device shows without scrolling. */
  private fitRailDevice(rail: HTMLElement, device: HTMLElement): void {
    const zoom = this.railZoom();
    const rect = device.getBoundingClientRect();
    if (!rect.width || !rect.height) return;
    const style = getComputedStyle(rail);
    const availableWidth = rail.clientWidth - parseFloat(style.paddingLeft) - parseFloat(style.paddingRight);
    const row = device.parentElement!;
    const rowTop = row.getBoundingClientRect().top - rail.getBoundingClientRect().top - rail.clientTop + rail.scrollTop;
    // The rail's own height, not its client height: a horizontal scrollbar must not change the room the fit measures.
    const height = rail.offsetHeight - parseFloat(style.borderTopWidth) - parseFloat(style.borderBottomWidth);
    const availableHeight = height - rowTop - parseFloat(getComputedStyle(row).marginBottom) - parseFloat(style.paddingBottom);
    const fit = Math.min(availableWidth / (rect.width / zoom), availableHeight / (rect.height / zoom));
    // A PCPanel keeps about its own size; a template device (drawn small, with many controls) uses the room there is.
    const max = this.caps.descriptor()?.layout ? Number.POSITIVE_INFINITY : RAIL_DEVICE_ZOOM;
    const next = Math.max(MIN_RAIL_DEVICE_ZOOM, Math.min(max, Math.floor(fit * 100) / 100));
    if (Math.abs(next - zoom) >= 0.01) this.railZoom.set(next);
  }

  /** Per slot, the snapshot's value as this page last saw it, and what this page saved that has yet to come back. */
  private readonly seen: Partial<Record<Slot, Commands>> = {};
  private readonly sent = Object.fromEntries(SLOTS.map(s => [s, new SentValues<Commands>()])) as Record<Slot, SentValues<Commands>>;
  /** The control's banks as the snapshot last showed them, and as this page last saved them. */
  private seenBanks?: ControlBanks;
  private readonly sentBanks = new SentValues<ControlBanks>();
  /** The control's settings as the snapshot last showed them, and as this page last saved them. */
  private seenKnob?: KnobSetting;
  private readonly sentKnob = new SentValues<KnobSetting>();
  /** The bank the cards edit, by name, to edit again once the snapshot shows the banks in their new order. */
  private editAfterSnapshot?: string;

  // ── derived ──────────────────────────────────────────────────────────────
  readonly title = computed(() => {
    if (this.isLogo()) return 'LOGO';
    if (this.isButton()) return this.caps.buttons().find(b => b.index === this.idx())?.label ?? `B${this.idx() + 1}`;
    if (this.isOutput()) return this.caps.descriptor()?.layout?.items.find(i => i.index === this.idx())?.label ?? `O${this.idx() + 1}`;
    // A template device names its controls; a PCPanel's are numbered by position.
    const named = this.caps.descriptor()?.layout ? this.caps.analogInputs().find(a => a.index === this.idx())?.label : undefined;
    if (named) return named;
    return this.isSlider() ? `S${this.sliderNum() + 1}` : `K${this.idx() + 1}`;
  });
  readonly controlTypeLabel = computed(() => this.isOutput() ? this.outputKindLabel() : this.isButton() ? 'BUTTON' : this.isSlider() ? 'SLIDER' : 'KNOB');
  /** An output says what it is where its device's drawing names its kind: a text display, a light, a meter. */
  private readonly outputKindLabel = computed(() => {
    const kind = this.caps.descriptor()?.layout?.items.find(i => i.index === this.idx() && OUTPUT_KINDS.includes(i.kind))?.kind;
    return (KINDS.find(k => k.value === kind)?.label ?? 'Output').toUpperCase();
  });
  /** The control kind per-control colors are edited for; a standalone button's light is not a color. */
  readonly lightingKind = computed<'dial' | 'slider' | 'logo' | null>(() => {
    const kind = this.selectedKind();
    return kind === 'button' || kind === 'output' ? null : kind;
  });
  /** The control kind the rail's device boxes. */
  /** The open control in the layout of a device drawn from a template. */
  readonly layoutItem = computed(() =>
    this.caps.descriptor()?.layout?.items.find(it => it.index === this.idx() && clickKindOf(it.kind) === this.selectedKind()) ?? null);
  readonly selectedKind = computed<ControlClick['kind']>(() =>
    this.isLogo() ? 'logo' : this.isOutput() ? 'output' : this.isButton() ? 'button' : this.isSlider() ? 'slider' : 'dial');
  readonly valuePct = computed(() =>
    // The WS snapshot normalizes every provider's analog value to the canonical 0–255 domain at the backend edge.
    Math.round(analogPct(this.snap()?.analogValues?.[this.idx()])));
  /** The curve library, so this page can plot and evaluate exactly what the backend will apply. */
  readonly curveLibrary = computed(() => this.settings.current()?.curves ?? []);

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
  /** A full-range mapping, to preview the response curve alone in the curve select. */
  readonly fullRange: DialParams = { moveStart: 0, moveEnd: 0, invert: false } as DialParams;

  /** Whether the ACTUAL readout is worth showing — a straight-through curve just repeats VALUE. */
  readonly curveIsShaped = computed(() => {
    const curve = this.activeCurve();
    return curve.mode === 'points' ? (curve.points ?? []).length >= 2 : curve.amount !== 0;
  });

  /** Output after the control's curve, as a %. Mirrors the backend DialValueCalculator in the canonical 0–255 domain. */
  readonly actualPct = computed(() => {
    const raw = this.snap()?.analogValues?.[this.idx()] ?? 0;
    return Math.round(curveFn(this.activeCurve())(raw / 255) * 100);
  });

  defFor(cmd: Command): CommandDef | undefined { return COMMAND_BY_TYPE.get(cmd._type); }
  labelFor(cmd: Command): string { return commandTitle(cmd, this.integrations); }
  iconFor(cmd: Command) { return commandIcon(cmd) ?? 'zap'; }

  // ── slots ──────────────────────────────────────────────────────────────────
  /** The control's own slot, whichever bank the cards edit. */
  private ownSig(slot: Slot) {
    switch (slot) {
      case 'rotate': return this.rotate;
      case 'press': return this.press;
      case 'dblpress': return this.dblpress;
      case 'hold': return this.hold;
      case 'release': return this.release;
    }
  }

  sig(slot: Slot) {
    if (this.editBank() > 0) return this.bankSlots[slot];
    switch (slot) {
      case 'rotate': return this.rotate;
      case 'press': return this.press;
      case 'dblpress': return this.dblpress;
      case 'hold': return this.hold;
      case 'release': return this.release;
    }
  }
  kindOf(slot: Slot): CommandKind { return slot === 'rotate' ? 'dial' : 'button'; }

  /** Where the list of actions adds what doesn't fit {@code slot}: a dial action to Rotate, a press to Single press;
   *  null on a control with only one kind of slot. */
  private readonly otherSlots = computed(() => {
    const slots = this.slots();
    const rotate = slots.find(v => v.slot === 'rotate');
    const press = slots.find(v => v.slot === 'press');
    if (!rotate || !press) return null;
    return new Map(slots.map(v => {
      const to = v.slot === 'rotate' ? press : rotate;
      return [v.slot, { own: v.title, name: to.title, glyph: to.glyph, control: this.title() }] as [Slot, OtherSlot];
    }));
  });
  otherSlot(slot: Slot): OtherSlot | null { return this.otherSlots()?.get(slot) ?? null; }

  /** Whether another control of the device takes actions of the other kind than this slot. */
  elsewhere(slot: Slot): boolean {
    const d = this.caps.descriptor();
    if (!d) return false;
    return slot === 'rotate' ? d.digitalInputs.length > 0 || d.analogInputs.some(a => a.hasButton) : d.analogInputs.length > 0;
  }

  templateContext(slot: Slot): TemplateContext { return { serial: this.serial(), control: this.idx(), slot }; }
  countLabel(slot: Slot): string {
    const n = this.sig(slot)().commands.length;
    return n === 0 ? 'No actions' : n === 1 ? '1 action' : `${n} actions`;
  }

  /** A slot's own overlay; null on a slider, whose only overlay is the control's default. */
  slotOverlay(slot: Slot): OverlayField | null {
    if (this.isSlider()) return null;
    return { ...SLOT_OVERLAY[slot], context: this.overlayContext(slot === 'rotate' ? 'overlay' : slot) };
  }

  /** Whether a slot's gear settings differ from the defaults: trim (rotate), debounce (presses) and its overlay. */
  slotSettingsChanged(slot: Slot): boolean {
    const k = this.knob();
    const overlay = this.slotOverlay(slot);
    const overlaySet = !!overlay && (!!k[overlay.icon] || !!k[overlay.name]);
    if (slot === 'rotate') return overlaySet || !this.sendsSteps() && (k.minTrim !== 0 || k.maxTrim !== 100);
    return overlaySet || (k.buttonDebounce ?? DEFAULT_DEBOUNCE) !== DEFAULT_DEBOUNCE;
  }
  /** A slot without actions has no gear, unless its settings were changed (so they stay reachable). */
  showGear(slot: Slot): boolean { return this.sig(slot)().commands.length > 0 || this.slotSettingsChanged(slot); }
  readonly controlSettingsChanged = computed(() => !!this.knob().overlayIcon || !!this.knob().overlayName);

  togglePopup(key: string): void { this.popup.set(this.popup() === key ? null : key); }

  /** Flip a slot between firing every action at once and firing one per press (rotating). */
  toggleSlotMode(slot: Slot): void {
    const sig = this.sig(slot);
    sig.set({ ...sig(), type: sig().type === 'sequential' ? 'allAtOnce' : 'sequential' });
    this.save();
  }

  // ── mutations ────────────────────────────────────────────────────────────
  addCommand(slot: Slot, def: CommandDef): void {
    this.endEdit();
    const sig = this.sig(slot);
    const next = { ...sig(), commands: [...sig().commands, def.buildEmpty() as Command] };
    sig.set(next);
    this.expanded.set(`${slot}:${next.commands.length - 1}`);
    this.save();
  }

  /** An action picked in {@code slot}'s list that fits the control's other kind of slot, shown where it was added. */
  addToOther(slot: Slot, def: CommandDef): void {
    const to: Slot = slot === 'rotate' ? 'press' : 'rotate';
    this.addCommand(to, def);
    setTimeout(() => this.host.nativeElement.querySelector(`[data-slot="${to}"] .action-item.expanded`)?.scrollIntoView({ block: 'nearest' }));
  }

  removeCommand(slot: Slot, i: number): void {
    const sig = this.sig(slot);
    sig.set({ ...sig(), commands: sig().commands.filter((_, k) => k !== i) });
    if (this.expanded() === `${slot}:${i}`) this.expanded.set(null);
    this.save();
  }

  updateCommand(slot: Slot, i: number, cmd: Record<string, any>): void {
    const sig = this.sig(slot);
    const cmds = [...sig().commands];
    cmds[i] = cmd as unknown as Command;
    sig.set({ ...sig(), commands: cmds });
    this.save();
  }

  toggleExpand(slot: Slot, i: number): void {
    this.endEdit();
    const key = `${slot}:${i}`;
    this.expanded.set(this.expanded() === key ? null : key);
  }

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
  onHeadClick(slot: Slot, i: number): void { if (this.dragging) return; this.toggleExpand(slot, i); }

  /** The curve an action's preview draws: its own, else the control's. */
  curveOf(params: DialParams): CurveDefinition | null { return actionCurve(params, this.activeCurve(), this.curveLibrary()); }

  /** dialParams to preview in the action header: rotate slot only, for commands that map a range. */
  mapParams(slot: Slot, cmd: Command): DialParams | null {
    return slot === 'rotate' ? ((cmd as Record<string, any>)['dialParams'] ?? null) : null;
  }

  /** The press slots an action can be dragged to; Rotate takes other actions, so nothing goes in or out there. */
  dropTargets(slot: Slot): string[] {
    return slot === 'rotate' ? [] : this.slots().filter(v => v.slot !== 'rotate' && v.slot !== slot).map(v => 'slot-' + v.slot);
  }

  /** Reorders a slot's actions, or moves one, settings and all, from one press slot to another. */
  drop(slot: Slot, ev: CdkDragDrop<Slot>): void {
    const from = ev.previousContainer.data;
    if (from === slot && ev.previousIndex === ev.currentIndex) return;
    this.endEdit();
    const source = [...this.sig(from)().commands];
    if (from === slot) {
      moveItemInArray(source, ev.previousIndex, ev.currentIndex);
    } else {
      const target = [...this.sig(slot)().commands];
      transferArrayItem(source, target, ev.previousIndex, ev.currentIndex);
      this.sig(slot).update(c => ({ ...c, commands: target }));
    }
    this.sig(from).update(c => ({ ...c, commands: source }));
    if ([slot, from].some(s => this.expanded()?.startsWith(s + ':'))) this.expanded.set(null);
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
      this.router.navigate(['/settings/curves']);
      return;
    }
    this.knob.update(k => ({ ...k, curve: id, logarithmic: id === LOGARITHMIC_ID }));
    this.save();
  }

  /** A stored overlay icon (else the default one) as an <img> src when it is a renderable image rather than a bare
   *  letter fallback. */
  overlayIconPreview(field: OverlayIconKey): string | null {
    const k = this.knob();
    return overlayIconImageSrc(k[field] || k.overlayIcon) ?? null;
  }

  private overlayContext(slot: string): TemplateContext {
    return { serial: this.serial(), control: this.idx(), slot };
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

  // ── navigation ──────────────────────────────────────────────────────────────
  /** Another control picked on the rail's device: open it in place of this one. */
  // ── second function (Master, Layer B) ─────────────────────────────────────
  private readonly functions = inject(DeviceFunctionService);
  readonly hasFunctions = computed(() => !!this.caps.descriptor()?.layout?.functions?.length);
  /** The drawing shows the function the open control works in. */
  private readonly ownFunctionShown = effect(() => {
    const fn = this.layoutItem()?.worksIn;
    if (fn) untracked(() => this.functions.show(this.serial(), fn));
  });

  /** Shows another function; a control that works in one only moves to the control in its place there (Fader to Master fader). */
  pickFunction(fn: string): void {
    const item = this.layoutItem();
    const other = item ? counterpart(this.caps.descriptor()?.layout?.items ?? [], item, fn) : null;
    const kind = other && clickKindOf(other.kind);
    if (other && kind) {
      this.router.navigate(['/control', this.serial(), controlRouteIndex({ kind, index: other.index })], { replaceUrl: true });
    } else {
      this.functions.show(this.serial(), fn);
    }
  }

  pickControl(e: ControlClick): void {
    this.views.pick(e, this.lighting.hasGlobalLighting());
    if (e.slot === undefined && e.profile === undefined && controlRouteIndex(e) === this.index()) return;
    const queryParams: Record<string, string> = {};
    if (e.slot) queryParams['slot'] = e.slot;
    if (e.profile) queryParams['profile'] = e.profile;
    this.router.navigate(['/control', this.serial(), controlRouteIndex(e)], { queryParams, replaceUrl: true });
  }

  /** Return to wherever we came from. */
  back(): void {
    if (history.length > 1) this.location.back();
    else this.router.navigate(['/']);
  }

  // ── persistence ──────────────────────────────────────────────────────────
  // ── outputs (what a template device shows for this control) ───────────────

  /** The display text and light condition this control has, on a device drawn from a template. */
  readonly outputFields = computed<OutputField[]>(() => {
    const d = this.caps.descriptor();
    if (!d?.layout || this.isLogo()) return [];
    const idx = this.idx();
    const fields: OutputField[] = [];
    const display = d.layout.items.find(i => i.index === idx && (i.kind === 'display' || i.kind === 'segmentDisplay'));
    if (display) {
      const context = { serial: this.serial(), control: idx, slot: 'display' }; // renders as the device does: for its fader
      fields.push(display.kind === 'segmentDisplay'
        ? { key: 'text', label: 'Shows', placeholder: 'The time, on a display long enough for it', context }
        : { key: 'text', label: 'Shows', placeholder: '{{ name }} of the fader', context, lines: (display.lines ?? 1) > 1 ? display.lines : undefined });
    }
    if (d.lightOutputs.some(l => l.index === idx)) {
      fields.push({ key: 'condition', label: 'Light on when', placeholder: 'For example {{ muted }}', context: this.templateContext('press') });
    }
    return fields;
  });
  readonly hasCondition = computed(() => this.outputFields().some(f => f.key === 'condition'));
  readonly examplesOpen = signal(false);

  /** What decides this control's outputs while their fields are empty, as the device follows it; kept current while they show. */
  private readonly outputDefaults = safeResource(httpResource<OutputDefaultDto[]>(() => {
    const profile = this.targetProfile();
    if (this.view() !== 'outputs' || this.isLogo() || !profile || !this.caps.descriptor()?.layout) return undefined;
    return `/api/devices/${encodeURIComponent(this.serial())}/profiles/${encodeURIComponent(profile)}/outputs/${this.idx()}/defaults`;
  }));
  private readonly _outputDefaultsPoll = effect(onCleanup => {
    if (this.view() !== 'outputs') return;
    const timer = setInterval(() => { if (!document.hidden) this.outputDefaults.reload(); }, 1000);
    onCleanup(() => clearInterval(timer));
  });
  private outputDefault(output: OutputDefaultDto['output']): OutputDefaultDto | undefined {
    return this.outputDefaults.value()?.find(d => d.output === output);
  }

  readonly emptyLight = computed<EmptyOutput | null>(() => {
    const d = this.outputDefault('light');
    switch (d?.by) {
      case 'action': return { text: `Empty: follows its action ${this.quoted(d)}${d.follows ? ` (${d.follows})` : ''}`, now: d.now ?? 'unknown', light: d.now != null };
      case 'pressed': return { text: 'Empty: on while you press the button' };
      case 'baseLayer': return { text: 'Empty: as set in the base layer' };
      default: return null;
    }
  });
  readonly emptyLevel = computed<EmptyOutput | null>(() => {
    const d = this.outputDefault('level');
    switch (d?.by) {
      case 'action': return { text: `Follows ${this.quoted(d)}`, now: d.now ?? 'unknown' };
      case 'baseLayer': return { text: 'As set in the base layer' };
      case 'nothing': return { text: 'Follows an action with a level, such as a volume' };
      default: return null;
    }
  });
  readonly emptyText = computed<EmptyOutput | null>(() => {
    const d = this.outputDefault('text');
    const now = d?.now?.split('\n').join(' / ');
    switch (d?.by) {
      case 'action': return { text: `Empty: shows what ${this.quoted(d)} controls`, now };
      case 'bank': return { text: 'Empty: shows the active bank' + (d.action ? ` and what ${this.quoted(d)} controls` : ''), now };
      case 'name': return { text: 'Empty: shows the name of what the fader controls', now };
      case 'time': return { text: 'Empty: shows the time' };
      case 'nothing': return { text: 'Empty: stays blank' };
      case 'baseLayer': return { text: 'Empty: as set in the base layer' };
      default: return null;
    }
  });
  private quoted(d: OutputDefaultDto): string { return d.action ? `“${this.labelFor(d.action as Command)}”` : ''; }

  /** The display text, one entry per line; a text with more lines than the display keeps the rest on its last line. */
  textLines(count: number): string[] {
    const parts = (this.outputSetting().text || '').split('\n');
    return Array.from({ length: count }, (_, i) => i < count - 1 ? parts[i] ?? '' : parts.slice(i).join('\n'));
  }

  setTextLine(index: number, count: number, value: string): void {
    const lines = this.textLines(count);
    lines[index] = value.replace(/\n/g, ' '); // a line break in a line would push the lines below it down
    this.setOutput('text', lines.join('\n').replace(/\n+$/, ''));
  }

  /** Puts an example on the clipboard, to paste where it is wanted; the field keeps what it holds. */
  copyExample(template: string): void {
    copyText(template).then(
      () => this.toast.show('Copied'),
      () => this.toast.show('Could not copy', { kind: 'error' }));
  }
  /** Light conditions to start from; every name in them is a template variable that exists. */
  readonly conditionExamples = computed<{ template: string; text: string }[]>(() => [
    { template: '{{ muted }}', text: 'On while what its actions control is muted' },
    { template: '{{#if audio.defaultOutput.volume > 70}}on{{/if}}', text: 'On while the default output is above 70 %' },
    { template: '{{#if audio.defaultInput.muted}}blink{{/if}}', text: 'Blinks while the default microphone is muted' },
    ...(this.settings.current()?.streamDeckEnabled ? [{ template: '{{#if streamDeck.target.state == 1}}on{{/if}}', text: "On while this button's Stream Deck action is in state 1" }] : []),
  ]);

  /**
   * The control turns in steps rather than to a position (a jog wheel, an encoder that sends steps): it has no value,
   * response curve or trim, and its actions step their own level.
   */
  readonly sendsSteps = computed(() => !!this.caps.descriptor()?.layout?.items.some(i => i.index === this.idx() && i.steps));

  /** The control's motor fader or LED ring, when it has one. */
  readonly levelField = computed<LevelField | null>(() => {
    const d = this.caps.descriptor();
    if (!d?.layout || this.isLogo() || !d.analogOutputs.some(o => o.index === this.idx())) return null;
    const fader = d.layout.items.some(i => i.index === this.idx() && i.kind === 'fader');
    const context = this.templateContext('rotate');
    return fader
      ? { label: 'Moves with', options: [{ value: 'actions', label: 'Its actions' }, { value: 'none', label: 'Nothing' }], context }
      : { label: 'Shows', options: [{ value: 'actions', label: "Its actions' level" }, { value: 'none', label: 'Nothing' }, { value: 'value', label: 'A value' }], context };
  });
  readonly levelChoice = computed<LevelChoice>(() => (this.outputSetting().level as LevelChoice | undefined) ?? 'actions');

  setLevel(choice: LevelChoice): void {
    this.setOutputs({ level: choice === 'actions' ? undefined : choice, ...(choice === 'value' ? {} : { levelValue: undefined }) });
  }

  /** The edited profile's output setting for this control, as the backend last sent it, with edits not yet saved. */
  private readonly pendingOutput = signal<OutputSetting | null>(null);
  readonly outputSetting = computed<OutputSetting>(() => this.pendingOutput() ?? this.savedOutput());
  /** The output setting as the backend holds it (kept current by output_changed events). */
  private readonly savedOutput = computed<OutputSetting>(() => {
    const s = this.snap();
    const p = this.targetProfile();
    const ps = s?.currentProfileSnapshot?.name === p ? s.currentProfileSnapshot
      : s?.baseLayerSnapshot?.name === p ? s.baseLayerSnapshot : undefined;
    return ps?.outputData?.[this.idx()] ?? {};
  });
  private outputTimer?: ReturnType<typeof setTimeout>;
  private outputSave?: () => void;

  setOutput(key: 'text' | 'condition' | 'levelValue', value: string): void {
    this.setOutputs({ [key]: value || undefined });
  }

  private setOutputs(change: Partial<OutputSetting>): void {
    const next: OutputSetting = { ...this.outputSetting(), ...change };
    // the control being edited now: the save goes there even if the page has moved on by then
    const target = { serial: this.serial(), profile: this.targetProfile(), index: this.idx() };
    this.pendingOutput.set(next);
    this.flushOutput();
    this.outputSave = () => this.deviceService.setOutput(target.serial, target.profile, target.index, next).subscribe({
      error: () => { this.toast.show('Could not save', { kind: 'error' }); this.pendingOutput.set(null); },
    });
    this.outputTimer = setTimeout(() => this.flushOutput(), 350);
  }

  /** Once the backend holds the edit, the page shows what the backend holds again (undo, another window). */
  private readonly outputSaved = effect(() => {
    const saved = this.savedOutput();
    const pending = this.pendingOutput();
    if (pending && !this.outputTimer && sameValue(normalizeOutput(saved), normalizeOutput(pending))) {
      untracked(() => this.pendingOutput.set(null));
    }
  });

  /** Sends a pending output edit at once. */
  private flushOutput(): void {
    if (this.outputTimer) clearTimeout(this.outputTimer);
    this.outputTimer = undefined;
    const save = this.outputSave;
    this.outputSave = undefined;
    save?.();
  }

  /** On another control or profile: the edit made here is sent, and the page shows what the backend holds. */
  private readonly outputTargetChanged = effect(() => {
    this.serial(); this.targetProfile(); this.idx(); this.history.applied();
    untracked(() => {
      this.flushOutput();
      this.pendingOutput.set(null);
    });
  });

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
    if (!s || this.isLogo()) return;
    this.keepBankEdits();
    for (const slot of SLOTS) this.sent[slot].add(this.ownSig(slot)(), this.seen[slot]);
    this.sentBanks.add(this.bankData() ?? undefined, this.seenBanks);
    this.sentKnob.add(this.knob(), this.seenKnob);
    // Save to the profile being edited (the active one, or the base layer when reached via its chip).
    this.deviceService.setControlAssignments(s.serial, this.targetProfile(), this.idx(), {
      analog: this.rotate(),
      button: this.press(),
      dblButton: this.dblpress(),
      releaseButton: this.release(),
      holdButton: this.hold(),
      knobSetting: this.knob(),
      banks: this.bankData() ?? undefined,
    }).subscribe({ next: () => then?.(), error: () => { this.toast.show('Could not save assignment', { kind: 'error' }); failed?.(); } });
  }
}

function emptyCommands(): Commands {
  return { commands: [], type: 'allAtOnce' };
}

function normalizeOutput(o: OutputSetting): OutputSetting {
  return { text: o.text || undefined, condition: o.condition || undefined,
    level: o.level && o.level !== 'actions' ? o.level : undefined, levelValue: o.levelValue || undefined, audioSource: o.audioSource || undefined };
}

function clone<T>(v: T | undefined): T | undefined {
  return v === undefined ? undefined : JSON.parse(JSON.stringify(v));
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

function lowerFirst(text: string): string {
  return text.charAt(0).toLowerCase() + text.slice(1);
}
