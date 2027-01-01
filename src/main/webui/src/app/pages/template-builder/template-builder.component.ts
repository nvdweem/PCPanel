import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, HostListener, computed, effect, inject, signal, untracked, viewChild } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { EMPTY, catchError, firstValueFrom, forkJoin, interval, map, of, switchMap } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { InputBinding, InputType, LearnedSourceDto, MidiDeviceDto, MidiTemplateInfoDto, RelativeEncoding } from '../../models/generated/backend.types';
import { isVirtual } from '../../services/virtual-devices';
import { DeviceService } from '../../services/device.service';
import { MidiTemplateService } from '../../services/midi-template.service';
import { refusal, SetupService } from '../../services/setup.service';
import { ConnectedPosition, OverlayModule } from '@angular/cdk/overlay';
import { AutofocusDirective } from '../../ui/autofocus.directive';
import {
  ConfirmService, IconComponent, IconName, MenuComponent, MenuItem, ModalComponent, SegmentedComponent, SegmentOption, SelectComponent, SelectOption,
  ToastService, ToggleComponent, TopBarComponent } from '../../ui';
import { TemplateDeviceComponent, TemplatePreview } from '../../devices/visual/template-device.component';
import {
  ControlJson, ControlKind, DECORATIONS, DecorationJson, DecorationKind, ENCODINGS, FIELD_LABELS, INPUT_TYPES, KINDS, MACKIE_TIME, MAX_PICTURE_LENGTH,
  OutputField, OutputJson, PICTURE_URL, RECIPES, sameColors, ScreenColors, screenColors, TEXT_FIELDS, Recipe, RectJson, TemplateJson, defaultSize, emptyTemplate, showsLight, freeId, outputOnly, pictureUrl, timePlaces,
  showsLevel, sourceKey, NORMAL_FUNCTION, templateFunctions, addLearned, relearnedRect, turned,
} from '../../features/template-builder/template-model';

/**
 * Builds a template for a MIDI device: learn its controls by using them, set what each sends and shows (trying outputs on
 * the device), lay them out on the canvas, and save, export, import or share the template.
 */
/** The icons offered for a control, with their names. */
const TEMPLATE_ICONS: [IconName, string][] = [
  ['play', 'Play'], ['pause', 'Pause'], ['square', 'Stop'], ['circle', 'Record'], ['rewind', 'Rewind'],
  ['fast-forward', 'Fast forward'], ['skip-back', 'Previous'], ['skip-forward', 'Next'], ['repeat', 'Loop'],
  ['chevron-up', 'Up'], ['chevron-down', 'Down'], ['chevron-left', 'Left'], ['chevron-right', 'Right'],
  ['chevrons-left', 'Back a bank'], ['chevrons-right', 'Forward a bank'], ['zoom-in', 'Zoom'], ['footprints', 'Foot switch'], ['search', 'Search'],
  ['mic', 'Microphone'], ['mic-off', 'Microphone off'], ['volume', 'Volume'], ['volume-x', 'Mute'],
  ['music', 'Music'], ['zap', 'Action'], ['star', 'Star'], ['settings', 'Settings'],
];

const DISCARD_ON_LEAVE = {
  title: 'Leave without saving?', message: 'Your changes to this template will be lost.', ok: 'Leave', cancel: 'Keep editing', stayDefault: true,
};
const DISCARD_FOR_IMPORT = {
  title: 'Open the imported template?', message: 'Your unsaved changes to this template will be lost.', ok: 'Open it', cancel: 'Keep editing', danger: true,
};

@Component({
  selector: 'pc-template-builder',
  standalone: true,
  imports: [
    IconComponent, SelectComponent, SegmentedComponent, RouterLink, TemplateDeviceComponent, OverlayModule, MenuComponent, ModalComponent,
    AutofocusDirective, ToggleComponent, TopBarComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './template-builder.component.html',
  styleUrl: './template-builder.component.scss',
})
export class TemplateBuilderComponent {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly templates = inject(MidiTemplateService);
  private readonly devicesApi = inject(DeviceService);
  private readonly toast = inject(ToastService);
  private readonly confirm = inject(ConfirmService);
  private readonly setups = inject(SetupService);
  private readonly destroyRef = inject(DestroyRef);

  readonly kinds = KINDS;
  readonly decorationKinds = DECORATIONS;
  readonly inputTypes = [{ value: '', label: 'Nothing' }, ...INPUT_TYPES.map(t => ({ value: t.value, label: t.label }))] as SelectOption[];
  readonly encodings = ENCODINGS.map(e => ({ value: e.value, label: e.label }) as SelectOption);
  readonly recipes = RECIPES.map(r => ({ value: r.value, label: r.label }) as SelectOption);
  /** The kinds a control that sends something can be; Text display, Digits, Light and Meter only show. */
  readonly kindOptions = KINDS.filter(k => !outputOnly(k.value)).map(k => ({ value: k.value, label: SHORT_KIND[k.value] ?? k.label, icon: kindDrawing(k.value) }) as SelectOption);
  /** The Kind list of a control: for one that sends a press, while the template has a knob or encoder, "Press of a knob" last. */
  readonly selectedKindOptions = computed<SelectOption[]>(() => {
    const c = this.selected();
    return c && this.sendsPress(c) && this.template().controls.some(k => k.kind === 'knob' || k.kind === 'encoder')
      ? [...this.kindOptions, { value: PRESS_OF_KNOB, label: 'Press of a knob' }] : this.kindOptions;
  });
  readonly fieldLabels = FIELD_LABELS;
  readonly textFields = TEXT_FIELDS;
  readonly timePlaces = timePlaces;
  keepsPlace(o: OutputJson): boolean { return !!o.timeFormat && o.timeFormat !== o.timeFormat.trim(); }
  readonly channels: SelectOption[] = Array.from({ length: 16 }, (_, i) => ({ value: String(i), label: `Channel ${i + 1}` }));

  readonly template = signal<TemplateJson>(emptyTemplate());
  /** The id the template was opened under; null for a new one. */
  readonly openedId = signal<string | null>(null);
  readonly builtIn = signal(false);
  readonly dirty = signal(false);
  readonly selectedId = signal<string | null>(null);
  /** The other controls selected with {@link selectedId} (Shift-click, or a box dragged over them); they move together. */
  readonly alsoSelected = signal<string[]>([]);
  readonly selection = computed(() => {
    const id = this.selectedId();
    return id === null ? [] : [id, ...this.alsoSelected().filter(x => x !== id)];
  });
  readonly multiple = computed(() => this.selection().length > 1);
  isSelected(id: string): boolean {
    return this.selection().includes(id);
  }
  readonly selected = computed(() => this.template().controls.find(c => c.id === this.selectedId()) ?? null);
  /** The picked decoration's place in the layout's list; a control and a decoration are never picked at once. */
  readonly selectedDeco = signal<number | null>(null);
  readonly deco = computed(() => {
    const i = this.selectedDeco();
    return i === null ? null : this.template().layout.decorations?.[i] ?? null;
  });

  readonly devices = signal<MidiDeviceDto[]>([]);
  readonly device = signal<string | null>(null);
  /** Opened from a virtual device, which runs its controls by their kind and has no messages to learn or test. */
  readonly virtual = computed(() => isVirtual(this.device()));
  readonly deviceOptions = computed<SelectOption[]>(() => this.devices().map(d => ({ value: d.id, label: d.name })));
  readonly learning = signal(false);
  readonly learned = signal<LearnedSourceDto[]>([]);
  readonly values = computed(() => new Map(this.learned().map(s => [s.key, s.lastValue])));

  private readonly canvas = viewChild<ElementRef<HTMLElement>>('canvas');
  private readonly canvasWrap = viewChild<ElementRef<HTMLElement>>('canvasWrap');
  /** The room beside the palette, which the canvas fits into whole: as wide as it is, or as tall, whichever limits. */
  private readonly room = signal({ w: 0, h: 0 });
  private readonly roomWatched = effect(onCleanup => {
    const el = this.canvasWrap()?.nativeElement;
    if (!el) return;
    const observer = new ResizeObserver(() => this.room.set({ w: el.clientWidth, h: el.clientHeight }));
    observer.observe(el);
    onCleanup(() => observer.disconnect());
  });
  /** The canvas's width in pixels, which the drawing under the handles is scaled to. */
  readonly canvasWidth = computed(() => {
    const { w, h } = this.room();
    const { width, height } = this.template().layout;
    const border = 10; // the canvas's border and the room's padding
    return Math.max(0, Math.floor(Math.min(w - border, (h - border) * width / height)));
  });

  /** The template as the device page draws it: controls by their place in the list, levels from what learning saw. */
  /** The template with what is being dragged in placed where it would land, so the drawing shows it before the drop. */
  private readonly landingTemplate = computed<TemplateJson>(() => {
    const t = this.template();
    const p = this.placing();
    if (!p?.landing) return t;
    if (p.deco) {
      const d: DecorationJson = { kind: p.kind as DecorationKind, rect: p.landing, ...(p.kind === 'text' ? { text: 'Label' } : {}) };
      return { ...t, layout: { ...t.layout, decorations: [...(t.layout.decorations ?? []), d] } };
    }
    const c: ControlJson = { id: freeId(t, p.kind), kind: p.kind as ControlKind, label: p.label, outputs: [], rect: p.landing };
    return { ...t, controls: [...t.controls, c] };
  });

  readonly preview = computed<TemplatePreview>(() => {
    const t = this.landingTemplate();
    const values: Record<number, number> = {};
    const meter = this.testMeter();
    t.controls.forEach((c, i) => {
      if (meter && c.id === meter.id) values[i] = meter.level;
      const l = this.level(c);
      if (l !== null) values[i] = l * 255;
    });
    return {
      layout: {
        width: t.layout.width, height: t.layout.height,
        items: t.controls.map((c, i) => ({
          controlId: c.id, kind: c.kind, index: i, x: c.rect.x, y: c.rect.y, w: c.rect.w, h: c.rect.h, rotation: c.rect.rotation,
          label: c.label || c.id, icon: c.icon, hideLabel: !!c.hideLabel, buttonColor: c.buttonColor, lightColor: c.lightColor, inLight: c.inLight,
          ringLeds: c.ringLeds, segments: c.segments, switchesTo: c.switchesTo, worksIn: c.worksIn,
          silent: !outputOnly(c.kind) && !this.virtual() && !c.input && !c.push,
          steps: c.kind === 'encoder' || c.kind === 'wheel' || !!c.input?.encoding,
        })),
        decorations: (t.layout.decorations ?? []).map((d, i) => ({
          kind: d.kind, index: i, x: d.rect.x, y: d.rect.y, w: d.rect.w, h: d.rect.h, rotation: d.rect.rotation,
          text: d.text, color: d.color, size: d.size, align: d.align,
        })),
      },
      pictures: (t.layout.decorations ?? []).map(d => d.kind === 'image' ? pictureUrl(d.image) : null),
      rings: t.controls.flatMap((c, i) => (c.kind === 'knob' || c.kind === 'encoder' || c.kind === 'wheel') && (this.virtual() || showsLevel(c)) ? [i] : []),
      values,
      lights: Object.fromEntries(t.controls.flatMap((c, i) => c.id === this.testLit() ? [[i, 'on']] : [])),
    };
  });


  // ── functions (Master, Layer B): a button that switches the device's controls to a second function ─────────────
  readonly functions = computed(() => templateFunctions(this.template()));
  /** The function the canvas shows: its controls, and those that work in every function. */
  readonly shownFunction = signal(NORMAL_FUNCTION);
  readonly showOptions = computed<SegmentOption[]>(() => this.functions().map(f => ({ value: f.id, label: f.name })));
  readonly showSelectOptions = computed<SelectOption[]>(() => this.functions().map(f => ({ value: f.id, label: f.name })));
  private readonly shownKept = effect(() => {
    const shown = this.shownFunction();
    if (!this.functions().some(f => f.id === shown)) untracked(() => this.shownFunction.set(NORMAL_FUNCTION));
  });
  readonly shownControls = computed(() => this.template().controls.filter(c => this.inShown(c)));

  private inShown(c: ControlJson): boolean {
    return !c.worksIn || c.worksIn === this.shownFunction();
  }

  /** What a button can switch the device to: back to normal, a function a button makes, or one of its own. */
  readonly switchOptions = computed<SelectOption[]>(() => [
      { value: '', label: 'Nothing' },
      ...this.functions().map(f => ({ value: f.id, label: f.name })),
      { value: NEW_FUNCTION, label: 'New' },
  ]);

  readonly worksInOptions = computed<SelectOption[]>(() =>
    [{ value: '', label: 'Always' }, ...this.functions().map(f => ({ value: f.id, label: f.name }))]);

  setSwitchesTo(value: string): void {
    const id = this.selectedId();
    if (!id) return;
    const next = value === NEW_FUNCTION ? id : value || undefined;
    this.edit(t => {
      const c = t.controls.find(x => x.id === id);
      if (!c) return;
      if (c.switchesTo === id && next !== id) forgetFunction(t, id);
      c.switchesTo = next;
      if (next) delete c.worksIn;
    });
    if (next === id) this.shownFunction.set(id);
  }

  setWorksIn(value: string): void {
    this.editSelected(c => { c.worksIn = value || undefined; });
  }

  /** The tiles of the controls bar: each kind's short name and its drawing, as the canvas draws it. */
  readonly paletteControls = KINDS.map(k => ({ ...k, short: SHORT_KIND[k.value] ?? k.label, drawing: tileDrawing(k.value) }));
  readonly outputOnly = outputOnly;

  constructor() {
    this.devicesApi.listMidiDevices().subscribe({ next: d => this.devices.set(d), error: () => this.devices.set([]) });
    const id = this.route.snapshot.paramMap.get('id');
    const device = this.route.snapshot.queryParamMap.get('device');
    if (device) this.device.set(device);
    if (device && this.route.snapshot.queryParamMap.has('learn')) this.learnFrom(device); // a new template learns from its device
    if (id && id !== 'new') this.load(id);
    else {
      const name = this.route.snapshot.queryParamMap.get('name');
      this.template.update(t => ({ ...t, id: crypto.randomUUID(), ...(name ? { name, match: { portName: name } } : {}) }));
    }
    interval(250).pipe(
      switchMap(() => !this.learning() || !this.device() ? EMPTY : this.templates.learned(this.device()!).pipe(catchError(e => {
        if (e?.status === 404) { // the session ended (another builder, a long pause): learning stops here too
          this.learning.set(false);
          this.toast.show('Learning stopped');
        }
        return EMPTY;
      }))),
      takeUntilDestroyed(this.destroyRef),
    ).subscribe(sources => { this.learned.set(sources); this.takeLearned(sources); });
    this.destroyRef.onDestroy(() => this.stopLearning());
  }

  private load(id: string): void {
    this.templates.get(id).subscribe({
      next: t => {
        this.template.set(t); this.undoStack.set([]); this.redoStack.set([]); this.selectedDeco.set(null); this.openedId.set(t.id); this.dirty.set(false); this.trackIds();
        const control = this.route.snapshot.queryParamMap.get('control'); // opened from a control's page: that control is selected
        const opened = control ? t.controls.find(c => c.id === control) : undefined;
        if (opened) {
          if (opened.worksIn) this.shownFunction.set(opened.worksIn);
          this.pick(opened.id);
        }
      },
      error: () => this.toast.show('Could not open the template', { kind: 'error' }),
    });
    this.devicesApi.listMidiTemplates().subscribe(list => this.builtIn.set(!!list.find(i => i.id === id)?.builtIn));
  }

  // ── editing ─────────────────────────────────────────────────────────────

  /**
   * Changes the template as one undo step. Edits that share a `group` within a moment (typing in a field) are one step;
   * a drag records its step once, when it starts moving, and edits with `group` 'drag' after that.
   */
  private edit(change: (t: TemplateJson) => void, group?: string): void {
    const now = Date.now();
    if (!(group && group === this.lastGroup && (group === 'drag' || now - this.lastEditAt < GROUP_MS))) {
      this.checkpoint();
    }
    this.lastGroup = group;
    this.lastEditAt = now;
    this.template.update(t => {
      const copy = structuredClone(t);
      change(copy);
      return copy;
    });
    this.dirty.set(true);
  }

  // ── undo ────────────────────────────────────────────────────────────────

  private readonly undoStack = signal<TemplateJson[]>([]);
  private readonly redoStack = signal<TemplateJson[]>([]);
  readonly canUndo = computed(() => this.undoStack().length > 0);
  readonly canRedo = computed(() => this.redoStack().length > 0);
  private lastGroup?: string;
  private lastEditAt = 0;

  /** Keeps the template as it is now as the step an undo returns to. */
  private checkpoint(): void {
    this.undoStack.update(s => [...s.slice(-(MAX_UNDO - 1)), this.template()]);
    this.redoStack.set([]);
  }

  undo(): void {
    const stack = this.undoStack();
    if (!stack.length) return;
    this.redoStack.update(s => [...s, this.template()]);
    this.undoStack.set(stack.slice(0, -1));
    this.restore(stack[stack.length - 1]);
  }

  redo(): void {
    const stack = this.redoStack();
    if (!stack.length) return;
    this.undoStack.update(s => [...s, this.template()]);
    this.redoStack.set(stack.slice(0, -1));
    this.restore(stack[stack.length - 1]);
  }

  private restore(t: TemplateJson): void {
    this.template.set(t);
    this.lastGroup = undefined;
    this.dirty.set(true);
    if (this.selectedDeco() !== null && !t.layout.decorations?.[this.selectedDeco()!]) this.selectedDeco.set(null);
  }

  /**
   * Keys for the canvas: Ctrl+Z, Ctrl+Shift+Z and Ctrl+Y undo and redo; Delete or Backspace removes what is selected, the
   * arrow keys move it one dot (with Shift resize it), Escape lets go of it, and typing a letter starts renaming the
   * selected control. Inside a field of the side panel keys stay the field's.
   */
  @HostListener('window:keydown', ['$event'])
  canvasKeys(event: KeyboardEvent): void {
    if (this.choosingPress()) {
      if (event.key === 'Escape') { event.preventDefault(); this.choosingPress.set(null); }
      if (!(event.ctrlKey || event.metaKey)) return; // nothing else happens while a knob is chosen; undo still works
    }
    const el = event.target as HTMLElement | null;
    if (el && (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.tagName === 'SELECT' || el.isContentEditable
      || el.closest('.inspector, pc-select, [role=listbox], [role=dialog]'))) return;
    if (!(event.ctrlKey || event.metaKey || event.altKey)) {
      if (event.defaultPrevented) return;
      const target: Target | null = this.selectedDeco() ?? this.selectedId();
      if (target === null) return;
      if (event.key === 'Escape') { this.selectedDeco.set(null); this.selectedId.set(null); return; }
      if (typeof target === 'string' && !this.multiple() && event.key.length === 1 && event.key !== ' ') {
        event.preventDefault();
        this.typeName(event.key);
        return;
      }
      this.nudge(event, target);
      return;
    }
    const key = event.key.toLowerCase();
    if (key === 'z' && !event.shiftKey) { event.preventDefault(); this.undo(); }
    else if ((key === 'z' && event.shiftKey) || key === 'y') { event.preventDefault(); this.redo(); }
  }

  private readonly nameField = viewChild<ElementRef<HTMLInputElement>>('nameField');

  /** Typing with a control selected renames it: the Name field takes the focus with what was typed as the new name. */
  private typeName(typed: string): void {
    this.setLabel(typed);
    setTimeout(() => {
      const field = this.nameField()?.nativeElement;
      if (!field) return;
      field.value = typed;
      field.focus();
      field.setSelectionRange(typed.length, typed.length);
    });
  }

  private editSelected(change: (c: ControlJson) => void, group?: string): void {
    const id = this.selectedId();
    this.edit(t => {
      const c = t.controls.find(x => x.id === id);
      if (c) change(c);
    }, group);
  }

  /** Whether the control can have a light of its own: a button, pad or light. */
  lit(c: ControlJson): boolean {
    return c.kind === 'button' || c.kind === 'pad' || c.kind === 'led';
  }

  setInfo(key: 'id' | 'name' | 'author' | 'description', value: string): void {
    this.edit(t => { (t as unknown as Record<string, string | undefined>)[key] = value || undefined; if (key === 'id' || key === 'name') t[key] = value; });
  }

  setPortName(value: string): void {
    this.edit(t => { t.match = value ? { portName: value } : undefined; });
  }

  setLayout(key: 'width' | 'height', value: string): void {
    const n = Number(value);
    if (n > 0) this.edit(t => { t.layout[key] = n; });
  }

  /** The size a new control of `kind` gets: round ones square. */
  private controlSize(kind: ControlKind): { w: number; h: number } {
    const size = defaultSize(kind, this.template().layout);
    if (isRound(kind)) size.w = size.h = Math.min(size.w, size.h);
    return size;
  }

  /** The size a new text or picture gets (a picture without its image yet: a placeholder). */
  private decorationSize(kind: DecorationKind, image?: { ratio: number }): { w: number; h: number } {
    const { width, height } = this.template().layout;
    return kind === 'text' ? { w: width / 4, h: Math.max(height / 40, 1) }
      : image ? fitRatio(width / 4, image.ratio, width, height)
      : { w: width / 4, h: height / 6 };
  }

  /** Adds a control centered on `at` (layout units). */
  addControl(kind: ControlKind, input: InputBinding | undefined, at: { x: number; y: number }): void {
    const t = this.template();
    const size = this.controlSize(kind);
    const control: ControlJson = {
      id: freeId(t, kind), kind, input: outputOnly(kind) ? undefined : input, // one added by hand sends nothing until it is given a message
      outputs: kind === 'fader' && input?.type === 'pitchBend' ? [{ recipe: 'sameAsInput' }] : kind === 'meter' ? [{ recipe: 'mackieMeter', number: 0 }] : [],
      rect: { ...this.placeAt(at, size), ...size },
    };
    const shown = this.shownFunction();
    if (shown !== NORMAL_FUNCTION) control.worksIn = shown;
    this.edit(x => {
      // Added on top of a control that works in every function, the new one takes its place in this function only.
      if (control.worksIn) x.controls.filter(o => !o.worksIn && !o.switchesTo && overlaps(o.rect, control.rect)).forEach(o => { o.worksIn = NORMAL_FUNCTION; });
      x.controls.push(control);
    });
    this.selectedId.set(control.id);
  }

  /** Where a shape of `size` centered on `at` lies, kept inside the layout and on the grid. */
  private placeAt(at: { x: number; y: number }, size: { w: number; h: number }): { x: number; y: number } {
    const { width, height } = this.template().layout;
    return { x: clamp(this.snap(at.x - size.w / 2), 0, width - size.w), y: clamp(this.snap(at.y - size.h / 2), 0, height - size.h) };
  }

  removeSelected(): void {
    const ids = this.selection();
    this.edit(t => {
      t.controls = t.controls.filter(c => !ids.includes(c.id));
      ids.forEach(id => forgetFunction(t, id));
    });
    this.selectedId.set(null);
    this.alsoSelected.set([]);
  }

  renameSelected(value: string): void {
    const id = value.trim().toLowerCase().replace(/[^a-z0-9._-]+/g, '-');
    const current = this.selectedId();
    if (!id || id === current) return;
    if (this.template().controls.some(c => c.id === id)) {
      this.toast.show('Another control has that id', { kind: 'error' });
      return;
    }
    this.edit(t => {
      for (const c of t.controls) {
        if (c.id === current) c.id = id;
        if (c.switchesTo === current) c.switchesTo = id;
        if (c.worksIn === current) c.worksIn = id;
      }
    });
    if (this.shownFunction() === current) this.shownFunction.set(id);
    this.selectedId.set(id);
    for (const [saved, now] of this.savedIds) {
      if (now === current) this.savedIds.set(saved, id);
    }
  }

  /** Each control's id as last saved → its id now, so a save carries renames over to the devices running the template. */
  private savedIds = new Map<string, string>();

  private trackIds(): void {
    this.savedIds = new Map(this.template().controls.map(c => [c.id, c.id]));
  }

  setLabel(value: string): void {
    this.editSelected(c => { c.label = value || undefined; });
  }

  /** Icons a button's picture can show instead of its name. */
  readonly iconOptions: SelectOption[] = [
    { value: '', label: 'Its name' },
    { value: HIDDEN, label: 'Nothing' },
    ...TEMPLATE_ICONS.map(([value, label]) => ({ value, label })),
  ];

  /** What the Icon select shows: the icon, its name, or nothing. */
  iconChoice(c: ControlJson): string {
    return c.hideLabel ? HIDDEN : c.icon ?? '';
  }

  setIcon(value: string): void {
    this.editSelected(c => {
      c.hideLabel = value === HIDDEN || undefined;
      c.icon = value && value !== HIDDEN ? value : undefined;
    });
  }

  setKind(kind: string): void {
    const choosing = this.choosingPress();
    this.choosingPress.set(null);
    if (kind === PRESS_OF_KNOB) {
      this.choosingPress.set(this.selectedId());
      return;
    }
    if (choosing && kind === this.selected()?.kind) return; // back to what it was: the button stays
    const id = this.selectedId();
    if (id) this.guessed.delete(id); // a kind picked by hand is never changed by learning
    this.editSelected(c => {
      c.kind = kind as ControlKind;
      if (isRound(c.kind)) c.rect.w = c.rect.h = Math.min(c.rect.w, c.rect.h);
      if (outputOnly(c.kind)) c.input = undefined;
      if (!this.pressable(c)) c.pressable = undefined;
      if (!screenColors(c)) c.inLight = undefined;
    });
  }

  setInput(key: keyof InputBinding, value: string): void {
    this.editSelected(c => {
      if (key === 'type' && !value) { // Nothing: the control sends no message
        c.input = undefined;
        return;
      }
      if (key === 'type' && !c.input) {
        c.input = { type: value as InputType, channel: 0, number: 0 };
        return;
      }
      if (!c.input) return;
      const input = c.input as unknown as Record<string, unknown>;
      if (key === 'type') input['type'] = value as InputType;
      else if (key === 'encoding') input['encoding'] = (value || undefined) as RelativeEncoding | undefined;
      else input[key] = value === '' ? undefined : Number(value);
    });
  }

  setReversed(reversed: boolean): void {
    this.editSelected(c => { if (c.input) c.input.reversed = reversed || undefined; });
  }

  addOutput(): void {
    this.editSelected(c => c.outputs.push({ recipe: c.kind === 'fader' ? 'sameAsInput' : c.kind === 'display' ? 'mackieScribble' : 'noteLed' }));
  }

  setRecipe(index: number, recipe: string): void {
    this.editSelected(c => { c.outputs[index] = { recipe: recipe as Recipe, ...(recipe === 'mackieTimecode' ? { timeFormat: MACKIE_TIME } : {}) }; });
  }

  setOutput(index: number, field: OutputField, value: string): void {
    this.editSelected(c => {
      const out = c.outputs[index] as unknown as Record<string, unknown>;
      out[field] = TEXT_FIELDS.has(field) ? value || undefined : value === '' ? undefined : Number(value);
    }, field === 'timeFormat' ? 'timeFormat' : undefined);
  }

  removeOutput(index: number): void {
    this.editSelected(c => c.outputs.splice(index, 1));
  }

  fieldsOf(output: OutputJson): OutputField[] {
    return RECIPES.find(r => r.value === output.recipe)?.fields ?? [];
  }

  value(output: OutputJson, field: OutputField): string {
    const v = (output as unknown as Record<string, unknown>)[field];
    return v === undefined || v === null ? '' : String(v);
  }

  testOutput(): void {
    const device = this.device();
    const control = this.selectedId();
    if (!device || !control) return;
    const c = this.template().controls.find(x => x.id === control);
    this.templates.testOutput(device, this.template(), control).subscribe({
      next: () => {
        this.toast.show('Look at the device');
        if (c?.kind === 'meter') {
          // As the device: twelve steps up, 100 ms apart, then silent.
          for (let step = 1; step <= 12; step++) setTimeout(() => this.testMeter.set({ id: control, level: 255 * step / 12 }), (step - 1) * 100);
          setTimeout(() => this.testMeter.update(m => m?.id === control ? null : m), 1200);
        }
        if (c && showsLight(c)) {
          // As the device: a level output is tried first for 0.7 s, then the light is on for 0.7 s.
          const before = showsLevel(c) ? 700 : 0;
          setTimeout(() => this.testLit.set(control), before);
          setTimeout(() => this.testLit.update(id => id === control ? null : id), before + 700);
        }
      },
      error: e => this.toast.show(e?.status === 409 ? 'Not sent to the device' : refusal(e, 'Could not try the output'), { kind: 'error' }),
    });
  }

  // ── canvas ──────────────────────────────────────────────────────────────

  /** The distance between the dots of the canvas, in layout units: what the arrow keys move and the grid snaps to. */
  readonly dot = computed(() => this.template().layout.width / DOTS_ACROSS);

  private snap(v: number): number {
    const dot = this.dot();
    return Math.round(v / dot) * dot;
  }

  /** Arrow keys move what is selected one dot, with Shift they resize it; Delete removes it. */
  nudge(event: KeyboardEvent, target: Target): void {
    const steps: Record<string, [number, number]> = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] };
    if (event.key === 'Delete' || event.key === 'Backspace') {
      event.preventDefault();
      if (typeof target === 'number') this.removeDeco(); else if (target === this.selectedId()) this.removeSelected();
      return;
    }
    const step = steps[event.key];
    if (!step) return;
    event.preventDefault();
    const { width, height } = this.template().layout;
    const unit = this.dot();
    const targets: Target[] = typeof target === 'string' ? this.selection() : [target];
    this.edit(t => {
      if (!event.shiftKey) {
        const shapes = targets.map(x => shapeOf(t, x)).filter(c => !!c);
        const box = bounds(shapes.map(c => c.rect));
        const dx = clamp(step[0] * unit, -box.x, width - box.x - box.w);
        const dy = clamp(step[1] * unit, -box.y, height - box.y - box.h);
        shapes.forEach(c => { c.rect.x += dx; c.rect.y += dy; });
        return;
      }
      for (const x of targets) {
        const c = shapeOf(t, x);
        if (!c) continue;
        c.rect.w = clamp(c.rect.w + step[0] * unit, 0.5, width - c.rect.x);
        c.rect.h = clamp(c.rect.h + step[1] * unit, 0.5, height - c.rect.y);
        if (typeof x === 'string' && isRound((c as ControlJson).kind)) c.rect.h = c.rect.w = Math.min(Math.max(c.rect.w, c.rect.h), width - c.rect.x, height - c.rect.y);
      }
    }, 'nudge');
  }

  private drag?: {
    target: Target; mode: 'move' | 'resize'; startX: number; startY: number; rect: RectJson; scale: number; moving: boolean;
    /** Where each of the other selected controls was when the drag began: they move with the dragged one. */
    group: { id: string; rect: RectJson }[];
  };
  /** The edges, centers and gaps a drag snaps to, in layout units, drawn as guides while dragging. */
  readonly guides = signal<{ x: number[]; y: number[] }>({ x: [], y: [] });

  private scale(): number {
    const el = this.canvas()?.nativeElement;
    return el ? el.clientWidth / this.template().layout.width : 1;
  }

  startDrag(event: PointerEvent, target: Target, mode: 'move' | 'resize'): void {
    event.stopPropagation();
    event.preventDefault();
    if (this.choosingPress()) { // a click on a knob that can take the press chooses it; nothing is dragged
      if (typeof target === 'string' && this.takesPress(target)) this.makePress(target);
      return;
    }
    releaseFocus();
    if (event.shiftKey && typeof target === 'string' && mode === 'move') {
      this.toggleSelected(target);
      if (!this.isSelected(target)) return;
    } else if (!(typeof target === 'string' && this.isSelected(target) && mode === 'move')) {
      this.pick(target);
    } else {
      this.selectedId.set(target); // the dragged one leads; the others stay selected
    }
    const shape = shapeOf(this.template(), target);
    if (!shape) return;
    (event.target as HTMLElement).setPointerCapture(event.pointerId);
    const group = mode === 'move' && typeof target === 'string'
      ? this.selection().filter(id => id !== target).flatMap(id => {
        const c = this.template().controls.find(x => x.id === id);
        return c ? [{ id, rect: { ...c.rect } }] : [];
      }) : [];
    this.drag = { target, mode, startX: event.clientX, startY: event.clientY, rect: { ...shape.rect }, scale: this.scale(), moving: false, group };
  }

  /** Shift-click: adds a control to the selection, or takes it out. */
  private toggleSelected(id: string): void {
    const now = this.selection();
    if (now.includes(id)) {
      const rest = now.filter(x => x !== id);
      this.selectedId.set(rest[0] ?? null);
      this.alsoSelected.set(rest.slice(1));
    } else {
      this.selectedDeco.set(null);
      this.selectedId.set(now[0] ?? id);
      this.alsoSelected.set(now.length ? [...now.slice(1), id] : []);
    }
  }

  /** Picks a control (by id) or a decoration (by its place in the list). */
  readonly releaseFocus = releaseFocus;
  readonly DOTS_ACROSS = DOTS_ACROSS;
  readonly ALIGNS: { side: 'left' | 'center' | 'right' | 'top' | 'middle' | 'bottom'; label: string; icon: IconName }[] = [
    { side: 'left', label: 'Left', icon: 'align-left' },
    { side: 'center', label: 'Center', icon: 'align-center' },
    { side: 'right', label: 'Right', icon: 'align-right' },
    { side: 'top', label: 'Top', icon: 'align-top' },
    { side: 'middle', label: 'Middle', icon: 'align-middle' },
    { side: 'bottom', label: 'Bottom', icon: 'align-bottom' },
  ];

  pick(target: Target | null): void {
    if (this.choosingPress()) return; // nothing is selected while a knob is chosen
    this.alsoSelected.set([]);
    if (typeof target === 'number') {
      this.selectedId.set(null);
      this.selectedDeco.set(target);
    } else {
      this.selectedDeco.set(null);
      this.selectedId.set(target);
    }
  }

  /**
   * Moves or resizes, snapping to the edges, centers and gaps of nearby controls, else to the dots; with Alt it goes where
   * the pointer puts it. Nothing moves until the pointer has gone a few pixels, so a click only picks.
   */
  moveDrag(event: PointerEvent): void {
    const d = this.drag;
    if (!d) return;
    const px = event.clientX - d.startX;
    const py = event.clientY - d.startY;
    if (!d.moving) {
      if (Math.hypot(px, py) < DRAG_START_PX) return;
      d.moving = true;
      this.checkpoint();
      this.lastGroup = 'drag';
    }
    const free = event.altKey;
    const rawX = px / d.scale;
    const rawY = py / d.scale;
    const t = this.template();
    const { width, height } = t.layout;
    const current = shapeOf(t, d.target);
    if (!current) return;
    const moving = new Set<Target>([d.target, ...d.group.map(g => g.id)]);
    const others = otherRects(t, moving);
    const near = ALIGN_PX / d.scale;
    const rect = { ...current.rect };
    const guides: { x: number[]; y: number[] } = { x: [], y: [] };
    if (d.mode === 'move') {
      // The dragged control with the others selected: the box they make snaps, and stays inside the layout.
      const box = bounds([{ ...d.rect }, ...d.group.map(g => g.rect)]);
      const x = box.x + rawX;
      const y = box.y + rawY;
      let bx = x;
      let by = y;
      if (!free) {
        const ax = align([x, x + box.w / 2, x + box.w], others.flatMap(o => [o.x, o.x + o.w / 2, o.x + o.w]), near)
          ?? gapAlign(x, box.w, others.filter(o => o.y < y + box.h && y < o.y + o.h).map(o => ({ a: o.x, b: o.x + o.w })), near);
        const ay = align([y, y + box.h / 2, y + box.h], others.flatMap(o => [o.y, o.y + o.h / 2, o.y + o.h]), near)
          ?? gapAlign(y, box.h, others.filter(o => o.x < x + box.w && x < o.x + o.w).map(o => ({ a: o.y, b: o.y + o.h })), near);
        bx = ax ? x + ax.shift : this.snap(x);
        by = ay ? y + ay.shift : this.snap(y);
        if (ax) guides.x.push(...ax.lines);
        if (ay) guides.y.push(...ay.lines);
      }
      bx = clamp(bx, 0, width - box.w);
      by = clamp(by, 0, height - box.h);
      const dx = bx - box.x;
      const dy = by - box.y;
      rect.x = d.rect.x + dx;
      rect.y = d.rect.y + dy;
      this.guides.set(guides);
      if (rect.x === current.rect.x && rect.y === current.rect.y) return;
      this.edit(next => {
        const c = shapeOf(next, d.target);
        if (c) c.rect = rect;
        for (const g of d.group) {
          const o = next.controls.find(x => x.id === g.id);
          if (o) o.rect = { ...g.rect, x: g.rect.x + dx, y: g.rect.y + dy };
        }
      }, 'drag');
      return;
    }
    const right = d.rect.x + d.rect.w + rawX;
    const bottom = d.rect.y + d.rect.h + rawY;
    let r = right;
    let b = bottom;
    if (!free) {
      const ax = align([right], others.flatMap(o => [o.x, o.x + o.w]), near);
      const ay = align([bottom], others.flatMap(o => [o.y, o.y + o.h]), near);
      r = ax ? right + ax.shift : this.snap(right);
      b = ay ? bottom + ay.shift : this.snap(bottom);
      if (ax) guides.x.push(...ax.lines);
      if (ay) guides.y.push(...ay.lines);
    }
    rect.w = clamp(r - rect.x, 0.5, width - rect.x);
    rect.h = clamp(b - rect.y, 0.5, height - rect.y);
    if (typeof d.target === 'string' && isRound((current as ControlJson).kind)) {
      rect.w = rect.h = Math.min(Math.max(rect.w, rect.h), width - rect.x, height - rect.y); // a round control stays round
    }
    this.guides.set(guides);
    if (rect.w === current.rect.w && rect.h === current.rect.h) return;
    this.edit(x => {
      const c = shapeOf(x, d.target);
      if (c) c.rect = rect;
    }, 'drag');
  }

  endDrag(): void {
    this.drag = undefined;
    this.lastGroup = undefined;
    this.guides.set({ x: [], y: [] });
  }

  // ── a box dragged over the canvas selects the controls it touches ──────

  readonly box = signal<RectJson | null>(null);
  private boxStart?: { x: number; y: number };

  startBox(event: PointerEvent): void {
    if (this.choosingPress()) return;
    releaseFocus();
    this.pick(null);
    const at = this.layoutPoint(event);
    if (!at) return;
    (event.currentTarget as HTMLElement).setPointerCapture(event.pointerId);
    this.boxStart = at;
  }

  moveBox(event: PointerEvent): void {
    const start = this.boxStart;
    if (!start) return;
    const r = this.canvas()?.nativeElement.getBoundingClientRect();
    if (!r) return;
    const scale = this.scale();
    const { width, height } = this.template().layout;
    const x = clamp((event.clientX - r.left) / scale, 0, width);
    const y = clamp((event.clientY - r.top) / scale, 0, height);
    this.box.set({ x: Math.min(x, start.x), y: Math.min(y, start.y), w: Math.abs(x - start.x), h: Math.abs(y - start.y) });
  }

  endBox(): void {
    const box = this.box();
    this.boxStart = undefined;
    this.box.set(null);
    if (!box || box.w * this.scale() < DRAG_START_PX && box.h * this.scale() < DRAG_START_PX) return;
    const hit = this.shownControls().filter(c => overlaps(c.rect, box)).map(c => c.id);
    this.selectedDeco.set(null);
    this.selectedId.set(hit[0] ?? null);
    this.alsoSelected.set(hit.slice(1));
  }

  // ── several controls: align, space evenly, same size ──────────────────

  /** Lines the selected controls up with the box they make: its left, center or right, top, middle or bottom. */
  alignSelection(side: 'left' | 'center' | 'right' | 'top' | 'middle' | 'bottom'): void {
    const ids = this.selection();
    this.edit(t => {
      const cs = t.controls.filter(c => ids.includes(c.id));
      const b = bounds(cs.map(c => c.rect));
      for (const c of cs) {
        if (side === 'left') c.rect.x = b.x;
        if (side === 'center') c.rect.x = b.x + (b.w - c.rect.w) / 2;
        if (side === 'right') c.rect.x = b.x + b.w - c.rect.w;
        if (side === 'top') c.rect.y = b.y;
        if (side === 'middle') c.rect.y = b.y + (b.h - c.rect.h) / 2;
        if (side === 'bottom') c.rect.y = b.y + b.h - c.rect.h;
      }
    });
  }

  /** Spaces the selected controls evenly between the first and the last, in a row or in a column. */
  spaceSelection(axis: 'row' | 'column'): void {
    const ids = this.selection();
    const [pos, size] = axis === 'row' ? ['x', 'w'] as const : ['y', 'h'] as const;
    this.edit(t => {
      const cs = t.controls.filter(c => ids.includes(c.id)).sort((a, b) => a.rect[pos] - b.rect[pos]);
      if (cs.length < 3) return;
      const first = cs[0].rect;
      const last = cs[cs.length - 1].rect;
      const gap = (last[pos] + last[size] - first[pos] - cs.reduce((n, c) => n + c.rect[size], 0)) / (cs.length - 1);
      let at = first[pos] + first[size] + gap;
      for (const c of cs.slice(1, -1)) {
        c.rect[pos] = at;
        at += c.rect[size] + gap;
      }
    });
  }

  /** Gives the selected controls the size of the one selected first. */
  sameSize(): void {
    const ids = this.selection();
    const lead = this.template().controls.find(c => c.id === ids[0])?.rect;
    if (!lead) return;
    const { width, height } = this.template().layout;
    this.edit(t => {
      for (const c of t.controls.filter(x => ids.includes(x.id))) {
        c.rect.w = Math.min(lead.w, width - c.rect.x);
        c.rect.h = Math.min(lead.h, height - c.rect.y);
      }
    });
  }

  // ── adding by dragging in ───────────────────────────────────────────────

  /** What is being dragged in from the palette, and where the pointer is. */
  readonly placing = signal<{
    kind: ControlKind | DecorationKind; deco: boolean; label: string; binding?: InputBinding; x: number; y: number; moved: boolean;
    /** Where it would land, in layout units, while the pointer is over the device. */
    landing?: { x: number; y: number; w: number; h: number };
  } | null>(null);

  /** Starts dragging a palette tile, or a learned control (`binding`: what it sends), towards the device. */
  startPlace(event: PointerEvent, kind: ControlKind | DecorationKind, deco: boolean, label: string, binding?: InputBinding): void {
    event.preventDefault();
    releaseFocus();
    (event.target as HTMLElement).setPointerCapture(event.pointerId);
    this.placing.set({ kind, deco, label, binding, x: event.clientX, y: event.clientY, moved: false });
  }

  movePlace(event: PointerEvent): void {
    const p = this.placing();
    if (!p) return;
    const moved = p.moved || Math.hypot(event.clientX - p.x, event.clientY - p.y) >= DRAG_START_PX;
    const at = moved ? this.layoutPoint(event) : null;
    let landing: { x: number; y: number; w: number; h: number } | undefined;
    if (at) {
      const size = p.deco ? this.decorationSize(p.kind as DecorationKind) : this.controlSize(p.kind as ControlKind);
      landing = { ...this.placeAt(at, size), ...size };
    }
    this.placing.set({ ...p, x: event.clientX, y: event.clientY, moved, landing });
  }

  /** Drops what was dragged in where the pointer is over the canvas. */
  endPlace(event: PointerEvent): void {
    const p = this.placing();
    this.placing.set(null);
    if (!p) return;
    if (!p.moved) {
      this.toast.show('Drag it onto the device');
      return;
    }
    const at = this.layoutPoint(event);
    if (!at) return;
    if (p.deco) this.addDecoration(p.kind as DecorationKind, undefined, at);
    else this.addControl(p.kind as ControlKind, p.binding ? { ...p.binding } : undefined, at);
  }

  /** The pointer's place on the device in layout units, or null when it is not over the device. */
  private layoutPoint(event: PointerEvent): { x: number; y: number } | null {
    const r = this.canvas()?.nativeElement.getBoundingClientRect();
    if (!r || event.clientX < r.left || event.clientX > r.right || event.clientY < r.top || event.clientY > r.bottom) return null;
    const scale = this.scale();
    return { x: (event.clientX - r.left) / scale, y: (event.clientY - r.top) / scale };
  }

  cancelPlace(): void {
    this.placing.set(null);
  }

  /** How far a control is, 0..1, from what it last sent while learning; null when it sent nothing. */
  level(control: ControlJson): number | null {
    const key = sourceKey(control.input);
    const v = key === null ? undefined : this.values().get(key);
    if (v === undefined) return null;
    return control.input?.type === 'pitchBend' ? v / 16383 : v / 127;
  }

  // ── decorations ─────────────────────────────────────────────────────────

  addDecoration(kind: DecorationKind, image: { url: string; ratio: number } | undefined, at: { x: number; y: number }): void {
    const size = this.decorationSize(kind, image);
    const decoration: DecorationJson = {
      kind, rect: { ...this.placeAt(at, size), ...size },
      ...(kind === 'text' ? { text: 'Label' } : {}), ...(image ? { image: image.url } : {}),
    };
    let index = 0;
    this.edit(t => {
      t.layout.decorations = [...(t.layout.decorations ?? []), decoration];
      index = t.layout.decorations.length - 1;
    });
    this.pick(index);
  }

  /** Reads a picture file as an embedded data URL, refused when it is not PNG, JPEG, WebP or SVG or is too large. */
  pictureFile(event: Event, replace: boolean): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      const url = String(reader.result ?? '');
      if (!PICTURE_URL.test(url)) {
        this.toast.show('Pick a PNG, JPEG, WebP or SVG picture', { kind: 'error' });
        return;
      }
      if (url.length > MAX_PICTURE_LENGTH) {
        this.toast.show(`Pictures can be up to ${Math.floor(MAX_PICTURE_LENGTH * 3 / 4 / 1024)} KB`, { kind: 'error' });
        return;
      }
      const img = new Image();
      img.onload = () => {
        const ratio = img.naturalWidth > 0 && img.naturalHeight > 0 ? img.naturalWidth / img.naturalHeight : 1;
        if (replace) {
          const { height } = this.template().layout;
          this.editDeco(d => {
            d.image = url;
            d.rect.h = Math.min(d.rect.w / ratio, height - d.rect.y);
          });
        }

      };
      img.onerror = () => this.toast.show('This picture could not be read', { kind: 'error' });
      img.src = url;
    };
    reader.readAsDataURL(file);
  }

  private editDeco(change: (d: DecorationJson) => void, group?: string): void {
    const i = this.selectedDeco();
    if (i === null) return;
    this.edit(t => {
      const d = t.layout.decorations?.[i];
      if (d) change(d);
    }, group === undefined ? undefined : `${group}:${i}`);
  }

  setDecoText(value: string): void {
    this.editDeco(d => { d.text = value.slice(0, 64); }, 'text');
  }

  setDecoSize(value: string): void {
    const n = Number(value);
    this.editDeco(d => { d.size = value === '' || !(n > 0) ? undefined : Math.min(n, this.template().layout.height); });
  }

  setDecoAlign(value: string): void {
    this.editDeco(d => { d.align = value === 'start' || value === 'end' ? value : undefined; });
  }

  readonly aligns: SelectOption[] = [{ value: 'start', label: 'Left' }, { value: 'center', label: 'Center' }, { value: 'end', label: 'Right' }];

  setDecoColor(value: string): void {
    this.editDeco(d => { d.color = /^#[0-9a-fA-F]{6}$/.test(value) ? value.toUpperCase() : undefined; });
  }

  /** The color a text is drawn in: its own, else the device's printing gray. */
  decoColor(d: DecorationJson): string {
    return d.color ?? '#8A909B';
  }

  /** Whether the control has a ring of LEDs the picture draws: a knob, encoder or wheel that shows a level. */
  ringed(c: ControlJson): boolean {
    return isRound(c.kind) && showsLevel(c);
  }

  setButtonColor(value: string | null): void {
    this.editSelected(c => { c.buttonColor = value || undefined; }, 'buttonColor');
  }

  setLightColor(value: string | null): void {
    this.editSelected(c => { c.lightColor = value || undefined; }, 'lightColor');
  }

  readonly themes = [{ value: 'light', label: 'Light theme' }, { value: 'dark', label: 'Dark theme' }] as const;
  /** The selected display's colors in each theme; null for another control. */
  readonly screen = computed(() => {
    const c = this.selected();
    return c && screenColors(c);
  });

  setScreenColor(theme: 'light' | 'dark', part: 'background' | 'text', value: string): void {
    const shown = this.screen();
    if (shown) this.setScreen({ ...shown, [theme]: { ...shown[theme], [part]: value } }, 'screen-' + theme);
  }

  resetScreenColors(c: ControlJson, theme: 'light' | 'dark'): void {
    const shown = this.screen();
    if (shown) this.setScreen({ ...shown, [theme]: screenColors({ kind: c.kind })![theme] });
  }

  hasScreenColors(c: ControlJson, theme: 'light' | 'dark'): boolean {
    return !sameColors(screenColors(c)![theme], screenColors({ kind: c.kind })![theme]);
  }

  /** Writes a display's colors in both themes, so changing one leaves the other as it was shown; the app's own are left out. */
  private setScreen(colors: { dark: ScreenColors; light: ScreenColors }, group?: string): void {
    this.editSelected(c => {
      const app = screenColors({ kind: c.kind })!;
      const own = !sameColors(colors.dark, app.dark);
      c.buttonColor = own ? colors.dark.background : undefined;
      c.lightColor = own ? colors.dark.text : undefined;
      c.inLight = own || !sameColors(colors.light, app.light) ? colors.light : undefined;
    }, group);
  }

  /** The control whose light an output test has lit, drawn lit for as long as the device shows it. */
  readonly testLit = signal<string | null>(null);
  /** The meter an output test fills, and how far, drawn as the device shows it. */
  readonly testMeter = signal<{ id: string; level: number } | null>(null);

  readonly meterDirections: SegmentOption[] = [{ value: 'vertical', label: 'Vertical' }, { value: 'horizontal', label: 'Horizontal' }];

  /** A meter fills along its longer side. */
  meterDirection(c: ControlJson): string {
    return c.rect.w > c.rect.h ? 'horizontal' : 'vertical';
  }

  setMeterDirection(value: string | null): void {
    const { width, height } = this.template().layout;
    this.editSelected(c => { if (this.meterDirection(c) !== value) c.rect = turned(c.rect, width, height); });
  }

  setSegments(value: string): void {
    const n = Math.round(Number(value));
    this.editSelected(c => { c.segments = value === '' || !(n >= 2) ? undefined : Math.min(n, 32); });
  }

  setFollows(id: string | null): void {
    this.editSelected(c => { c.follows = id || undefined; });
  }

  /** The controls a meter can follow: the ones with actions that set a level. */
  followOptions(c: ControlJson): { value: string; label: string }[] {
    return [{ value: '', label: 'Nothing: the default speakers' },
      ...this.template().controls.filter(o => o.id !== c.id && !outputOnly(o.kind) && o.kind !== 'button' && o.kind !== 'touch' && o.kind !== 'pad')
        .map(o => ({ value: o.id, label: o.label || o.id }))];
  }

  setRingLeds(value: string): void {
    const n = Math.round(Number(value));
    this.editSelected(c => { c.ringLeds = value === '' || !(n >= 3) ? undefined : Math.min(n, 32); });
  }

  decoLabel(d: DecorationJson): string {
    return DECORATIONS.find(k => k.value === d.kind)?.label ?? d.kind;
  }

  removeDeco(): void {
    const i = this.selectedDeco();
    if (i === null) return;
    this.edit(t => { t.layout.decorations = (t.layout.decorations ?? []).filter((_, n) => n !== i); });
    this.selectedDeco.set(null);
  }

  // ── learning ────────────────────────────────────────────────────────────

  readonly learnListOpen = signal(false);
  /** The list of connected MIDI devices beside "Suggested for MIDI devices named". */
  readonly suggestOpen = signal(false);
  /** The pointer is on the (?) of Learn from device, or the button has the keyboard focus. */
  readonly learnHelp = signal(false);
  readonly learningName = computed(() => this.devices().find(d => d.id === this.device())?.name ?? 'the device');
  readonly below: ConnectedPosition[] = [
    { originX: 'start', originY: 'bottom', overlayX: 'start', overlayY: 'top', offsetY: 6 },
    { originX: 'start', originY: 'top', overlayX: 'start', overlayY: 'bottom', offsetY: -6 },
  ];
  /** Controls learning added whose kind is still its guess: a later message can change it (a CC button that turns). */
  private readonly guessed = new Set<string>();

  /** Starts learning from device `id`: each control used on it is added at the next free spot and selected. */
  learnFrom(id: string): void {
    this.learnListOpen.set(false);
    this.learnHelp.set(false);
    this.stopLearning();
    this.device.set(id);
    this.templates.startLearning(id).subscribe({
      next: () => { this.learned.set([]); this.learning.set(true); },
      error: () => this.toast.show('Could not learn from this device', { kind: 'error' }),
    });
  }

  stopLearning(): void {
    const device = this.device();
    if (this.learning() && device) this.templates.stopLearning(device).subscribe({ error: () => undefined });
    this.learning.set(false);
  }

  /** Adds what the device sent that the template lacks, and changes a guessed kind that turned out to be another. */
  private takeLearned(sources: LearnedSourceDto[]): void {
    for (const source of sources) {
      if (source.key.startsWith('pc:')) continue; // a program change is no control
      const kind = source.kind as ControlKind;
      const known = this.controlFor(source);
      if (this.choosingPress()) { // turning a knob chooses it; nothing else is learned meanwhile
        if (known && sourceKey(known.input) === source.key && this.takesPress(known.id)) this.makePress(known.id);
        continue;
      }
      if (!known) {
        let id = '';
        const shown = this.shownFunction();
        this.edit(t => {
          id = addLearned(t, kind, source.binding);
          if (shown !== NORMAL_FUNCTION) t.controls[t.controls.length - 1].worksIn = shown;
        });
        this.guessed.add(id);
        this.pick(id);
      } else if (this.guessed.has(known.id) && known.kind !== kind && sourceKey(known.input) === source.key) {
        this.edit(t => {
          const c = t.controls.find(x => x.id === known.id);
          if (!c) return;
          c.kind = kind;
          c.input = { ...source.binding };
          c.rect = relearnedRect(c.rect, kind);
        });
      }
    }
  }

  /** The control that already receives what `source` sends, as its input or as a knob's press. */
  controlFor(source: LearnedSourceDto): ControlJson | undefined {
    return this.template().controls.find(c => sourceKey(c.input) === source.key || sourceKey(c.push) === source.key);
  }

  /** Knobs, encoders and wheels can be pressed, like a PCPanel knob. */
  pressable(c: ControlJson): boolean {
    return c.kind === 'knob' || c.kind === 'encoder' || c.kind === 'wheel';
  }

  /** The control learned as a button that is being made the press of a knob: the knob is chosen on the canvas. */
  readonly choosingPress = signal<string | null>(null);

  /** A control that sends a press (a note, or a control change that is on or off). */
  sendsPress(c: ControlJson): boolean {
    return (c.kind === 'button' || c.kind === 'touch' || c.kind === 'pad') && (c.input?.type === 'note' || c.input?.type === 'ccButton');
  }

  /** A knob or encoder without a press of its own can take one. */
  takesPress(id: string): boolean {
    const c = this.template().controls.find(x => x.id === id);
    return !!c && (c.kind === 'knob' || c.kind === 'encoder') && !c.push;
  }

  /** The button being chosen for becomes the press of knob `knobId`: it is gone, and the knob is selected. One undo takes it back. */
  private makePress(knobId: string): void {
    const buttonId = this.choosingPress();
    this.choosingPress.set(null);
    this.edit(t => {
      const button = t.controls.find(c => c.id === buttonId);
      const knob = t.controls.find(c => c.id === knobId);
      if (!button?.input || !knob) return;
      knob.push = { type: button.input.type, channel: button.input.channel, number: button.input.number };
      t.controls = t.controls.filter(c => c !== button);
      forgetFunction(t, button.id);
    });
    this.pick(knobId);
  }

  /** The selected knob's press becomes a button again, at the next free spot with the same message, and is selected. */
  separatePress(): void {
    const knobId = this.selectedId();
    let id = '';
    this.edit(t => {
      const knob = t.controls.find(c => c.id === knobId);
      if (!knob?.push) return;
      const push = knob.push;
      knob.push = knob.pressable = undefined;
      id = addLearned(t, 'button', { type: push.type, channel: push.channel, number: push.number });
      const shown = this.shownFunction();
      if (shown !== NORMAL_FUNCTION) t.controls[t.controls.length - 1].worksIn = shown;
    });
    if (id) this.pick(id);
  }

  readonly pushTypes: SelectOption[] = [
    { value: '', label: 'Nothing' }, { value: 'note', label: 'Note' }, { value: 'ccButton', label: 'Button CC' },
  ];

  setPressable(on: boolean): void {
    this.editSelected(c => {
      c.pressable = on || undefined;
      if (!on) c.push = undefined;
    });
  }

  setPush(key: 'type' | 'channel' | 'number', value: string): void {
    this.editSelected(c => {
      if (key === 'type') {
        c.push = value ? { type: value as InputType, channel: c.push?.channel ?? c.input?.channel ?? 0, number: c.push?.number ?? 0 } : undefined;
      } else if (c.push) {
        c.push = { ...c.push, [key]: Number(value) };
      }
    });
  }

  // ── file ────────────────────────────────────────────────────────────────

  // ── top bar ─────────────────────────────────────────────────────────────

  readonly renamingTemplate = signal(false);

  commitName(value: string): void {
    this.renamingTemplate.set(false);
    const name = value.trim();
    if (name && name !== this.template().name) this.setInfo('name', name);
  }

  readonly moreOpen = signal(false);
  readonly moreItems = computed<MenuItem[]>(() => [
    // one that comes with the app has Save as copy as its button instead
    ...(this.builtIn() ? [] : [{ label: 'Save as copy', icon: 'copy', value: 'copy' } as MenuItem]),
    { label: 'Import', icon: 'upload', value: 'import' },
    { label: 'Export', icon: 'download', value: 'export' },
    { label: 'Browse shared', icon: 'globe', value: 'browse', trailingIcon: 'external-link' },
    {
      label: 'Delete template', icon: 'trash', value: 'delete', separatorBefore: true, danger: !this.builtIn(),
      disabled: this.builtIn() || !this.openedId(), title: this.builtIn() ? 'Comes with the app' : undefined,
    },
  ]);
  private readonly importInput = viewChild<ElementRef<HTMLInputElement>>('importInput');

  moreAction(item: MenuItem): void {
    switch (item.value) {
      case 'copy': this.saveAsCopy(); break;
      case 'import': this.importInput()?.nativeElement.click(); break;
      case 'export': this.download(); break;
      case 'browse': this.browse(); break;
      case 'delete': this.remove(); break;
    }
  }

  save(): void {
    const renames = [...this.savedIds].filter(([saved, now]) => saved !== now);
    this.templates.save(this.template(), renames).subscribe({
      next: (info: MidiTemplateInfoDto) => {
        this.dirty.set(false);
        this.trackIds();
        this.toast.show('Template saved', { kind: 'success' });
        if (info.id !== this.openedId()) {
          this.openedId.set(info.id);
          this.router.navigate(['/midi/templates', info.id], { queryParams: this.device() ? { device: this.device() } : {}, replaceUrl: true });
        }
      },
      error: e => this.toast.show(refusal(e, 'Could not save the template'), { kind: 'error' }),
    });
  }

  /**
   * Saves the edits as a new template, "… copy", and goes on editing the copy with its name ready to type over. The
   * devices keep the original, except with a template that comes with the app: they move to the copy, which is
   * where changes to it can go.
   */
  saveAsCopy(): void {
    const original = this.openedId();
    const fromBuiltIn = this.builtIn();
    const copy: TemplateJson = { ...structuredClone(this.template()), id: crypto.randomUUID(), name: `${this.template().name} copy` };
    this.templates.save(copy).subscribe({
      next: info => {
        const moving = !fromBuiltIn || !original ? of([] as string[]) : this.devicesApi.midiStatus().pipe(
          map(status => [...this.devices().map(d => d.id), ...Object.keys(status).filter(isVirtual)].filter(d => status[d]?.templateId === original)));
        moving.pipe(switchMap(ids => ids.length ? forkJoin(ids.map(d => this.devicesApi.setMidiTemplate(d, info.id))) : of([]))).subscribe({
          error: () => this.toast.show('The device could not be moved to the copy', { kind: 'error' }),
        });
        this.template.set(copy);
        this.openedId.set(info.id);
        this.builtIn.set(false);
        this.dirty.set(false);
        this.trackIds();
        this.renamingTemplate.set(true);
        this.router.navigate(['/midi/templates', info.id], { queryParams: this.device() ? { device: this.device() } : {}, replaceUrl: true });
      },
      error: e => this.toast.show(refusal(e, 'Could not save the copy'), { kind: 'error' }),
    });
  }

  /** Deletes the template after asking; the devices that run it get a new, empty one. */
  async remove(): Promise<void> {
    const id = this.openedId();
    if (!id || this.builtIn()) return;
    const users = await firstValueFrom(this.devicesApi.midiTemplateDevices(id)).catch(() => [] as string[]);
    const ok = await this.confirm.ask({
      title: 'Delete this template?',
      message: users.length === 1 ? `${users[0]} uses it. That device gets a new, empty template instead.`
        : users.length ? `${listNames(users)} use it. Those devices get a new, empty template instead.` : undefined,
      ok: 'Delete', danger: true,
    });
    if (!ok) return;
    this.templates.delete(id).subscribe({
      next: () => { this.toast.show('Template deleted'); this.dirty.set(false); this.router.navigate(['/']); },
      error: () => this.toast.show('Could not delete the template', { kind: 'error' }),
    });
  }

  download(): void {
    const t = this.template();
    const url = URL.createObjectURL(new Blob([JSON.stringify(t, null, 2)], { type: 'application/json' }));
    const a = document.createElement('a');
    a.href = url;
    a.download = `${t.id}.pcpanel-template.json`;
    a.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  readonly shareOpen = signal(false);

  /** Opens a new discussion for the template on GitHub, where the exported file is attached. */
  openDiscussion(): void {
    const id = this.openedId();
    const tab = window.open('', '_blank');
    if (tab) tab.opener = null;
    const open = (url: string) => { if (tab) tab.location.href = url; else window.open(url, '_blank', 'noopener'); };
    const link = id && !this.dirty() ? this.templates.shareLink(id) : this.setups.browseLink();
    link.subscribe({ next: l => open(l.url), error: () => { tab?.close(); this.toast.show('Could not open GitHub Discussions', { kind: 'error' }); } });
  }

  /** A template being imported with the id of one you have: Replace, Keep both, or nothing. */
  readonly importClash = signal<{ name: string; resolve: (choice: 'replace' | 'both' | null) => void } | null>(null);

  answerImport(choice: 'replace' | 'both' | null): void {
    const clash = this.importClash();
    this.importClash.set(null);
    clash?.resolve(choice);
  }

  async importFile(event: Event): Promise<void> {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file) return;
    const json = await file.text();
    let id: unknown;
    try { id = JSON.parse(json)?.id; } catch { id = undefined; }
    const have = typeof id === 'string'
      ? (await firstValueFrom(this.devicesApi.listMidiTemplates()).catch(() => [] as MidiTemplateInfoDto[])).find(t => t.id === id) : undefined;
    let replace = false;
    if (have && !have.builtIn) { // one that comes with the app is never replaced: the import is kept next to it
      const choice = await new Promise<'replace' | 'both' | null>(resolve => this.importClash.set({ name: have.name, resolve }));
      if (!choice) return;
      replace = choice === 'replace';
    }
    if (this.dirty() && !await this.confirm.ask(DISCARD_FOR_IMPORT)) return;
    this.templates.import(json, replace).subscribe({
      next: info => {
        this.toast.show(`Added ${info.name}`, { kind: 'success' });
        this.dirty.set(false); // the person chose to open it over their changes
        this.router.navigate(['/midi/templates', info.id], { queryParams: this.device() ? { device: this.device() } : {} })
          .then(() => this.load(info.id));
      },
      error: e => this.toast.show(refusal(e, 'This template could not be added'), { kind: 'error' }),
    });
  }

  browse(): void {
    this.setups.browseLink().subscribe(link => window.open(link.url, '_blank', 'noopener'));
  }

  /** Whether leaving the page may drop edits: asks when there are unsaved ones. */
  canLeave(): boolean | Promise<boolean> {
    return !this.dirty() || this.confirm.ask(DISCARD_ON_LEAVE);
  }

  @HostListener('window:beforeunload', ['$event'])
  warnBeforeUnload(event: BeforeUnloadEvent): void {
    if (this.dirty()) event.preventDefault();
  }

  private readonly oneSelection = effect(() => {
    if (this.selectedId() !== null) untracked(() => this.selectedDeco.set(null));
  });

  private readonly selectionKept = effect(() => {
    const id = this.selectedId();
    const controls = this.template().controls;
    if (id && !controls.some(c => c.id === id)) untracked(() => this.selectedId.set(null));
    const also = this.alsoSelected();
    if (also.some(x => !controls.some(c => c.id === x))) untracked(() => this.alsoSelected.set(also.filter(x => controls.some(c => c.id === x))));
  });
}

/** A control by id, or a decoration by its place in the layout's list. */
type Target = string | number;

const MAX_UNDO = 100;
/** Edits of one field within this long are one undo step. */
const GROUP_MS = 1500;
/** How far the pointer moves before a press becomes a drag. */
const DRAG_START_PX = 4;
/** How close, in pixels, an edge or center comes before it lines up with another's. */
const ALIGN_PX = 6;
/** How many dots the canvas has across: the grid things snap to, and an arrow key's step. */
const DOTS_ACROSS = 50;
const SHORT_KIND: Partial<Record<ControlKind, string>> = {
  encoder: 'Encoder', wheel: 'Jog', touch: 'Touch', display: 'Text display', segmentDisplay: 'Digits',
};

function isRound(kind: ControlKind): boolean {
  return kind === 'knob' || kind === 'encoder' || kind === 'wheel';
}

/** The rectangles of the shapes that are not being moved: what a dragged one lines up with. */
function otherRects(t: TemplateJson, moving: Set<Target>): RectJson[] {
  return [
    ...t.controls.filter(c => !moving.has(c.id)).map(c => c.rect),
    ...(t.layout.decorations ?? []).filter((_, i) => !moving.has(i)).map(d => d.rect),
  ];
}

/** The smallest shift (within `near`) that puts one of `mine` on one of `lines`, and that line. */
function align(mine: number[], lines: number[], near: number): { shift: number; lines: number[] } | null {
  let best: { shift: number; lines: number[] } | null = null;
  for (const m of mine) {
    for (const l of lines) {
      const shift = l - m;
      if (Math.abs(shift) <= near && (!best || Math.abs(shift) < Math.abs(best.shift))) best = { shift, lines: [l] };
    }
  }
  return best;
}

/**
 * Snaps a span at `start`, `size` long, to the gap its neighbors in the same row (or column) keep between them: the
 * smallest shift within `near` that puts it that far from the neighbor before or after it. The lines are its edges there.
 */
function gapAlign(start: number, size: number, row: { a: number; b: number }[], near: number): { shift: number; lines: number[] } | null {
  const sorted = [...row].sort((p, q) => p.a - q.a);
  const gaps = new Set<number>();
  for (let i = 1; i < sorted.length; i++) {
    const gap = sorted[i].a - sorted[i - 1].b;
    if (gap > 0) gaps.add(Math.round(gap * 1000) / 1000);
  }
  let best: { shift: number; lines: number[] } | null = null;
  for (const gap of gaps) {
    for (const n of sorted) {
      for (const at of [n.b + gap, n.a - gap - size]) {
        const shift = at - start;
        if (Math.abs(shift) <= near && (!best || Math.abs(shift) < Math.abs(best.shift))) best = { shift, lines: [at, at + size] };
      }
    }
  }
  return best;
}

/** The box around `rects`. */
function bounds(rects: RectJson[]): RectJson {
  const x = Math.min(...rects.map(r => r.x));
  const y = Math.min(...rects.map(r => r.y));
  return { x, y, w: Math.max(...rects.map(r => r.x + r.w)) - x, h: Math.max(...rects.map(r => r.y + r.h)) - y };
}

/** The marker the Icon select uses for "show nothing" (`hideLabel`). */
const HIDDEN = '-';
/** The last item of the Kind list of a control that sends a press. */
const PRESS_OF_KNOB = 'press';

function shapeOf(t: TemplateJson, target: Target): { rect: RectJson } | undefined {
  return typeof target === 'number' ? t.layout.decorations?.[target] : t.controls.find(c => c.id === target);
}

/** A picture's size at `w` wide for its width/height `ratio`, shrunk to fit the layout. */
function fitRatio(w: number, ratio: number, width: number, height: number): { w: number; h: number } {
  let h = w / ratio;
  if (h > height) { h = height; w = h * ratio; }
  return { w: Math.min(w, width), h };
}

function clamp(v: number, min: number, max: number): number {
  return Math.min(Math.max(v, min), Math.max(min, max));
}

/**
 * Lets go of a focused text field. A press on the canvas or a palette tile prevents the browser's default (so a drag
 * selects no text), which also keeps the focus where it was; a field left focused would take the canvas's keys.
 */
function releaseFocus(): void {
  const el = document.activeElement as HTMLElement | null;
  if (el && (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.tagName === 'SELECT' || el.isContentEditable)) el.blur();
}

/** "A, B and C". */
function listNames(names: string[]): string {
  return names.length <= 1 ? names.join('') : `${names.slice(0, -1).join(', ')} and ${names[names.length - 1]}`;
}

/** The Switches to choice that makes a function of the button's own. */
const NEW_FUNCTION = '__new__';

/** Takes away the function control `id` made: a button that switched to it switches to nothing, a control that worked in it works always. */
function forgetFunction(t: TemplateJson, id: string): void {
  for (const c of t.controls) {
    if (c.switchesTo === id && c.id !== id) delete c.switchesTo;
    if (c.worksIn === id) delete c.worksIn;
  }
}

function overlaps(a: RectJson, b: RectJson): boolean {
  return a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h;
}

/** A tile's drawing: one control of `kind` in the middle of a 48 × 40 picture. */
function tileDrawing(kind: ControlKind): TemplatePreview {
  const size: Record<ControlKind, [number, number]> = {
    fader: [8, 34], knob: [24, 24], encoder: [24, 24], wheel: [32, 32], button: [30, 16], touch: [30, 16], pad: [24, 24],
    display: [44, 22], segmentDisplay: [44, 16], led: [9, 9], meter: [7, 32],
  };
  const [w, h] = size[kind] ?? [24, 24];
  const levelled = kind === 'knob' || kind === 'encoder';
  return {
    layout: {
      width: 48, height: 40, decorations: [],
      items: [{ controlId: kind, kind, index: 0, x: (48 - w) / 2, y: (40 - h) / 2, w, h, label: '', hideLabel: true, silent: false, steps: false, ringLeds: levelled ? 11 : undefined }],
    },
    pictures: [],
    rings: levelled ? [0] : [],
    values: { 0: kind === 'fader' ? 90 : 150 },
    lights: kind === 'led' ? { 0: 'on' } : {},
  };
}

/** The Kind list's drawing of `kind`, on whole pixels in 23 × 23; Button, Touch and Pad are equally wide. */
function kindDrawing(kind: ControlKind): string {
  const body = '#2E333C';
  const edge = '#6A707B';
  const light = '#B9BEC7';
  const shapes: Partial<Record<ControlKind, string>> = {
    fader: `<rect x="11" y="2" width="1" height="19" fill="${edge}"/><rect x="7" y="13" width="9" height="5" rx="1" fill="${light}"/>`,
    knob: `<circle cx="11.5" cy="11.5" r="8" fill="${body}" stroke="${edge}"/><line x1="11.5" y1="11.5" x2="11.5" y2="5" stroke="${light}" stroke-width="1.5" stroke-linecap="round"/>`,
    encoder: `<circle cx="11.5" cy="11.5" r="10.5" fill="none" stroke="${edge}" stroke-dasharray="1 2"/><circle cx="11.5" cy="11.5" r="7" fill="${body}" stroke="${edge}"/>`
      + `<line x1="11.5" y1="11.5" x2="11.5" y2="6" stroke="${light}" stroke-width="1.5" stroke-linecap="round"/>`,
    wheel: `<circle cx="11.5" cy="11.5" r="10.5" fill="${body}" stroke="${edge}"/><circle cx="15" cy="7" r="2" fill="#0B0C0F"/>`,
    button: `<rect x="2.5" y="7.5" width="18" height="8" rx="2" fill="${body}" stroke="${edge}"/>`,
    touch: `<rect x="2.5" y="7.5" width="18" height="8" rx="4" fill="none" stroke="${edge}" stroke-dasharray="2 1.5"/><circle cx="11.5" cy="11.5" r="1.5" fill="${light}"/>`,
    pad: `<rect x="2.5" y="3.5" width="18" height="16" rx="2" fill="${body}" stroke="${edge}"/>`,
  };
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="23" height="23" viewBox="0 0 23 23">${shapes[kind] ?? ''}</svg>`;
  return `data:image/svg+xml,${encodeURIComponent(svg)}`;
}
