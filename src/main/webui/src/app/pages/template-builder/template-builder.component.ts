import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, HostListener, computed, effect, inject, signal, untracked, viewChild } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { EMPTY, catchError, interval, switchMap } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { InputBinding, InputType, LearnedSourceDto, MidiDeviceDto, MidiTemplateInfoDto, RelativeEncoding } from '../../models/generated/backend.types';
import { DeviceService } from '../../services/device.service';
import { MidiTemplateService } from '../../services/midi-template.service';
import { refusal, SetupService } from '../../services/setup.service';
import { IconComponent, SelectComponent, SelectOption, ToastService } from '../../ui';
import {
  ControlJson, ControlKind, ENCODINGS, FIELD_LABELS, INPUT_TYPES, KINDS, OutputField, OutputJson, RECIPES, Recipe, TemplateJson,
  defaultSize, emptyTemplate, freeId, outputOnly, sourceKey,
} from '../../features/template-builder/template-model';

/**
 * Builds a template for a MIDI device: learn its controls by using them, set what each sends and shows (trying outputs on
 * the device), lay them out on the canvas, and save, export, import or share the template.
 */
@Component({
  selector: 'pc-template-builder',
  standalone: true,
  imports: [IconComponent, SelectComponent, RouterLink],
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
  private readonly setups = inject(SetupService);
  private readonly destroyRef = inject(DestroyRef);

  readonly kinds = KINDS;
  readonly inputTypes = INPUT_TYPES.map(t => ({ value: t.value, label: t.label }) as SelectOption);
  readonly encodings = ENCODINGS.map(e => ({ value: e.value, label: e.label }) as SelectOption);
  readonly recipes = RECIPES.map(r => ({ value: r.value, label: r.label }) as SelectOption);
  readonly kindOptions = KINDS.map(k => ({ value: k.value, label: k.label }) as SelectOption);
  readonly fieldLabels = FIELD_LABELS;
  readonly channels: SelectOption[] = Array.from({ length: 16 }, (_, i) => ({ value: String(i), label: `Channel ${i + 1}` }));

  readonly template = signal<TemplateJson>(emptyTemplate());
  /** The id the template was opened under; null for a new one. */
  readonly openedId = signal<string | null>(null);
  readonly builtIn = signal(false);
  readonly dirty = signal(false);
  readonly selectedId = signal<string | null>(null);
  readonly selected = computed(() => this.template().controls.find(c => c.id === this.selectedId()) ?? null);

  readonly devices = signal<MidiDeviceDto[]>([]);
  readonly device = signal<string | null>(null);
  readonly deviceOptions = computed<SelectOption[]>(() => this.devices().map(d => ({ value: d.id, label: d.name })));
  readonly learning = signal(false);
  readonly learned = signal<LearnedSourceDto[]>([]);
  readonly values = computed(() => new Map(this.learned().map(s => [s.key, s.lastValue])));

  private readonly canvas = viewChild<ElementRef<HTMLElement>>('canvas');

  constructor() {
    this.devicesApi.listMidiDevices().subscribe({ next: d => this.devices.set(d), error: () => this.devices.set([]) });
    const id = this.route.snapshot.paramMap.get('id');
    const device = this.route.snapshot.queryParamMap.get('device');
    if (device) this.device.set(device);
    if (id && id !== 'new') this.load(id);
    else {
      const name = this.route.snapshot.queryParamMap.get('name');
      if (name) this.template.update(t => ({ ...t, name, id: freeIdForName(name), match: { portName: name } }));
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
    ).subscribe(sources => this.learned.set(sources));
    this.destroyRef.onDestroy(() => this.stopLearning());
  }

  private load(id: string): void {
    this.templates.get(id).subscribe({
      next: t => { this.template.set(t); this.openedId.set(t.id); this.dirty.set(false); this.trackIds(); },
      error: () => this.toast.show('Could not open the template', { kind: 'error' }),
    });
    this.devicesApi.listMidiTemplates().subscribe(list => this.builtIn.set(!!list.find(i => i.id === id)?.builtIn));
  }

  // ── editing ─────────────────────────────────────────────────────────────

  private edit(change: (t: TemplateJson) => void): void {
    this.template.update(t => {
      const copy = structuredClone(t);
      change(copy);
      return copy;
    });
    this.dirty.set(true);
  }

  private editSelected(change: (c: ControlJson) => void): void {
    const id = this.selectedId();
    this.edit(t => {
      const c = t.controls.find(x => x.id === id);
      if (c) change(c);
    });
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

  addControl(kind: ControlKind, input?: InputBinding): void {
    const t = this.template();
    const size = defaultSize(kind, t.layout);
    const control: ControlJson = {
      id: freeId(t, kind), kind, input: outputOnly(kind) ? undefined : input ?? { type: 'note', channel: 0, number: 0 },
      outputs: kind === 'fader' && input?.type === 'pitchBend' ? [{ recipe: 'sameAsInput' }] : [],
      rect: { ...this.freeSpot(size), ...size },
    };
    this.edit(x => x.controls.push(control));
    this.selectedId.set(control.id);
  }

  /** A spot left to right, top to bottom, where a control of `size` overlaps none. */
  private freeSpot(size: { w: number; h: number }): { x: number; y: number } {
    const { controls, layout } = this.template();
    const step = Math.max(layout.width / 50, 0.5);
    for (let y = 0; y + size.h <= layout.height; y += step) {
      for (let x = 0; x + size.w <= layout.width; x += step) {
        const free = controls.every(c => x + size.w <= c.rect.x || x >= c.rect.x + c.rect.w || y + size.h <= c.rect.y || y >= c.rect.y + c.rect.h);
        if (free) return { x, y };
      }
    }
    return { x: 0, y: 0 };
  }

  removeSelected(): void {
    const id = this.selectedId();
    this.edit(t => { t.controls = t.controls.filter(c => c.id !== id); });
    this.selectedId.set(null);
  }

  renameSelected(value: string): void {
    const id = value.trim().toLowerCase().replace(/[^a-z0-9._-]+/g, '-');
    const current = this.selectedId();
    if (!id || id === current) return;
    if (this.template().controls.some(c => c.id === id)) {
      this.toast.show('Another control has that id', { kind: 'error' });
      return;
    }
    this.editSelected(c => { c.id = id; });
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

  setKind(kind: string): void {
    this.editSelected(c => {
      c.kind = kind as ControlKind;
      if (outputOnly(c.kind)) c.input = undefined;
      else if (!c.input) c.input = { type: 'note', channel: 0, number: 0 };
    });
  }

  setInput(key: keyof InputBinding, value: string): void {
    this.editSelected(c => {
      if (!c.input) return;
      const input = c.input as unknown as Record<string, unknown>;
      if (key === 'type') input['type'] = value as InputType;
      else if (key === 'encoding') input['encoding'] = (value || undefined) as RelativeEncoding | undefined;
      else input[key] = value === '' ? undefined : Number(value);
    });
  }

  addOutput(): void {
    this.editSelected(c => c.outputs.push({ recipe: c.kind === 'fader' ? 'sameAsInput' : c.kind === 'display' ? 'mackieScribble' : 'noteLed' }));
  }

  setRecipe(index: number, recipe: string): void {
    this.editSelected(c => { c.outputs[index] = { recipe: recipe as Recipe }; });
  }

  setOutput(index: number, field: OutputField, value: string): void {
    this.editSelected(c => {
      const out = c.outputs[index] as unknown as Record<string, unknown>;
      out[field] = field === 'pattern' ? value || undefined : value === '' ? undefined : Number(value);
    });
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
    this.templates.testOutput(device, this.template(), control).subscribe({
      next: () => this.toast.show('Look at the device'),
      error: e => this.toast.show(e?.status === 409 ? 'Not sent to the device' : refusal(e, 'Could not try the output'), { kind: 'error' }),
    });
  }

  // ── canvas ──────────────────────────────────────────────────────────────

  private drag?: { id: string; mode: 'move' | 'resize'; startX: number; startY: number; rect: { x: number; y: number; w: number; h: number }; scale: number };

  private scale(): number {
    const el = this.canvas()?.nativeElement;
    return el ? el.clientWidth / this.template().layout.width : 1;
  }

  private snap(v: number): number {
    const grid = Math.max(this.template().layout.width / 100, 0.25);
    return Math.round(v / grid) * grid;
  }

  /** Arrow keys move the focused control one step, with Shift they resize it; Delete removes it. */
  nudge(event: KeyboardEvent, control: ControlJson): void {
    const steps: Record<string, [number, number]> = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] };
    if ((event.key === 'Delete' || event.key === 'Backspace') && control.id === this.selectedId()) {
      event.preventDefault();
      this.removeSelected();
      return;
    }
    const step = steps[event.key];
    if (!step) return;
    event.preventDefault();
    const { width, height } = this.template().layout;
    const unit = Math.max(width / 100, 0.25); // the drag grid
    this.edit(t => {
      const c = t.controls.find(x => x.id === control.id);
      if (!c) return;
      if (event.shiftKey) {
        c.rect.w = clamp(c.rect.w + step[0] * unit, 0.5, width - c.rect.x);
        c.rect.h = clamp(c.rect.h + step[1] * unit, 0.5, height - c.rect.y);
      } else {
        c.rect.x = clamp(c.rect.x + step[0] * unit, 0, width - c.rect.w);
        c.rect.y = clamp(c.rect.y + step[1] * unit, 0, height - c.rect.h);
      }
    });
  }

  startDrag(event: PointerEvent, control: ControlJson, mode: 'move' | 'resize'): void {
    event.stopPropagation();
    event.preventDefault();
    this.selectedId.set(control.id);
    (event.target as HTMLElement).setPointerCapture(event.pointerId);
    this.drag = { id: control.id, mode, startX: event.clientX, startY: event.clientY, rect: { ...control.rect }, scale: this.scale() };
  }

  moveDrag(event: PointerEvent): void {
    const d = this.drag;
    if (!d) return;
    const dx = (event.clientX - d.startX) / d.scale;
    const dy = (event.clientY - d.startY) / d.scale;
    const { width, height } = this.template().layout;
    const current = this.template().controls.find(x => x.id === d.id);
    if (!current) return;
    const rect = { ...current.rect };
    if (d.mode === 'move') {
      rect.x = clamp(this.snap(d.rect.x + dx), 0, width - rect.w);
      rect.y = clamp(this.snap(d.rect.y + dy), 0, height - rect.h);
    } else {
      rect.w = clamp(this.snap(d.rect.w + dx), 0.5, width - rect.x);
      rect.h = clamp(this.snap(d.rect.h + dy), 0.5, height - rect.y);
    }
    if (rect.x === current.rect.x && rect.y === current.rect.y && rect.w === current.rect.w && rect.h === current.rect.h) return;
    this.edit(t => {
      const c = t.controls.find(x => x.id === d.id);
      if (c) c.rect = rect;
    });
  }

  endDrag(): void {
    this.drag = undefined;
  }

  /** How far a control is, 0..1, from what it last sent while learning; null when it sent nothing. */
  level(control: ControlJson): number | null {
    const key = sourceKey(control.input);
    const v = key === null ? undefined : this.values().get(key);
    if (v === undefined) return null;
    return control.input?.type === 'pitchBend' ? v / 16383 : v / 127;
  }

  // ── learning ────────────────────────────────────────────────────────────

  toggleLearning(): void {
    const device = this.device();
    if (!device) return;
    if (this.learning()) {
      this.stopLearning();
      return;
    }
    this.templates.startLearning(device).subscribe({
      next: () => { this.learned.set([]); this.learning.set(true); },
      error: () => this.toast.show('Open this device first (Add device → MIDI)', { kind: 'error' }),
    });
  }

  private stopLearning(): void {
    const device = this.device();
    if (this.learning() && device) this.templates.stopLearning(device).subscribe({ error: () => undefined });
    this.learning.set(false);
  }

  pickDevice(id: string): void {
    this.stopLearning();
    this.device.set(id);
  }

  /** The control that already receives what `source` sends. */
  controlFor(source: LearnedSourceDto): ControlJson | undefined {
    return this.template().controls.find(c => sourceKey(c.input) === source.key);
  }

  addLearned(source: LearnedSourceDto): void {
    const existing = this.controlFor(source);
    if (existing) {
      this.selectedId.set(existing.id);
      return;
    }
    this.addControl(source.kind as ControlKind, { ...source.binding });
  }

  describe(source: LearnedSourceDto): string {
    const [type, channel, number] = source.key.split(':');
    const what = type === 'cc' ? `CC ${number}` : type === 'note' ? `Note ${number}` : type === 'pb' ? 'Pitch bend' : `Program ${number}`;
    return `${what} · ch ${Number(channel) + 1}`;
  }

  kindLabel(kind: string): string {
    return KINDS.find(k => k.value === kind)?.label ?? kind;
  }

  // ── file ────────────────────────────────────────────────────────────────

  save(): void {
    const renames = [...this.savedIds].filter(([saved, now]) => saved !== now);
    this.templates.save(this.template(), renames).subscribe({
      next: (info: MidiTemplateInfoDto) => {
        this.dirty.set(false);
        this.trackIds();
        this.builtIn.set(false); // saved as the user's: deleting it brings a built-in back
        this.toast.show('Template saved', { kind: 'success' });
        if (info.id !== this.openedId()) {
          this.openedId.set(info.id);
          this.builtIn.set(false);
          this.router.navigate(['/midi/templates', info.id], { queryParams: this.device() ? { device: this.device() } : {}, replaceUrl: true });
        }
      },
      error: e => this.toast.show(refusal(e, 'Could not save the template'), { kind: 'error' }),
    });
  }

  remove(): void {
    const id = this.openedId();
    if (!id || this.builtIn()) return;
    const users = this.devices().filter(d => d.templateId === id).map(d => d.name);
    const question = `Delete ${this.template().name}?` + (users.length ? ` ${users.join(', ')} ${users.length === 1 ? 'runs' : 'run'} it.` : '');
    if (!window.confirm(question)) return;
    this.templates.delete(id).subscribe({
      next: () => { this.toast.show('Template deleted'); this.router.navigate(['/']); },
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

  share(): void {
    const id = this.openedId();
    if (!id || this.dirty()) {
      this.toast.show('Save the template first', { kind: 'error' });
      return;
    }
    const tab = window.open('', '_blank');
    if (tab) tab.opener = null;
    this.templates.shareLink(id).subscribe({
      next: link => {
        if (!link.fits) {
          this.download();
          this.toast.show('Attach the downloaded file to your post');
        }
        if (tab) tab.location.href = link.url; else window.open(link.url, '_blank', 'noopener');
      },
      error: () => { tab?.close(); this.toast.show('Could not open the post', { kind: 'error' }); },
    });
  }

  importFile(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file || (this.dirty() && !window.confirm('Open the imported template without saving your changes?'))) return;
    file.text().then(json => this.templates.import(json).subscribe({
      next: info => {
        this.toast.show(`Added ${info.name}`, { kind: 'success' });
        this.dirty.set(false); // the person chose to open it over their changes
        this.router.navigate(['/midi/templates', info.id], { queryParams: this.device() ? { device: this.device() } : {} })
          .then(() => this.load(info.id));
      },
      error: e => this.toast.show(refusal(e, 'This template could not be added'), { kind: 'error' }),
    }));
  }

  browse(): void {
    this.setups.browseLink().subscribe(link => window.open(link.url, '_blank', 'noopener'));
  }

  /** Whether leaving the page may drop edits: asks when there are unsaved ones. */
  canLeave(): boolean {
    return !this.dirty() || window.confirm('Leave without saving the template?');
  }

  @HostListener('window:beforeunload', ['$event'])
  warnBeforeUnload(event: BeforeUnloadEvent): void {
    if (this.dirty()) event.preventDefault();
  }

  private readonly selectionKept = effect(() => {
    const id = this.selectedId();
    if (id && !this.template().controls.some(c => c.id === id)) untracked(() => this.selectedId.set(null));
  });
}

function clamp(v: number, min: number, max: number): number {
  return Math.min(Math.max(v, min), Math.max(min, max));
}

function freeIdForName(name: string): string {
  return name.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/(^-|-$)/g, '') || 'my-device';
}
