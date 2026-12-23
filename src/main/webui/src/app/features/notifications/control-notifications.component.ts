import { ChangeDetectionStrategy, Component, computed, DestroyRef, effect, ElementRef, inject, input, signal, untracked, viewChild } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { httpResource } from '@angular/common/http';
import { CdkDrag, CdkDragDrop, CdkDragHandle, CdkDropList, CdkDropListGroup, moveItemInArray, transferArrayItem } from '@angular/cdk/drag-drop';
import { OverlayModule } from '@angular/cdk/overlay';
import {
  AppPickerComponent, ColorPickerComponent, IconComponent, IconName, PopupFitDirective, SegmentedComponent, SegmentOption, SelectComponent,
  SelectOption, SliderComponent, StatusDotComponent, TemplateInputComponent, ToastService, ToggleComponent,
} from '../../ui';
import { AlertEffect, AlertTrigger, NotificationAlert, NotificationShow, PlatformLimitsDto } from '../../models/generated/backend.types';
import { DeviceStateService } from '../../services/device-state.service';
import { PlatformService } from '../../services/platform.service';
import { safeResource } from '../../services/safe-resource';
import { TemplateContext } from '../../services/template.service';
import { IntegrationDataService } from '../commands/integration-data.service';

/** What the control shows a notification with: a colored light, a light that is only on or off, or a display. */
export type NotificationKind = 'color' | 'onoff' | 'display';

type Block = 'own' | 'every';

interface ControlNotifications {
  own: NotificationAlert[];
  every: NotificationAlert[];
  show: NotificationShow;
}

const DEFAULT_SHOW: NotificationShow = { allInTurn: false, atOnce: false };
const DEFAULT_TURN_SECONDS = 2;
const FLOW_MS = 800;

const TRIGGERS: { value: AlertTrigger; label: string; short: string; icon: IconName }[] = [
  { value: 'NOTIFICATION', label: 'Shows a notification', short: 'Notification', icon: 'bell' },
  { value: 'TASKBAR_FLASH', label: 'Taskbar flash', short: 'Taskbar flash', icon: 'taskbar' },
  { value: 'WINDOW_TITLE', label: 'Window title contains', short: 'Window title', icon: 'window' },
  { value: 'MIC_IN_USE', label: 'Microphone in use', short: 'Microphone in use', icon: 'mic' },
];
/** Triggers read from Windows or Linux only. */
const NOT_ON_MAC = new Set<AlertTrigger>(['NOTIFICATION', 'WINDOW_TITLE']);

/**
 * The notifications of one control: those of the edited profile only, then those of every profile, each list in order of
 * priority. Saved together, so a notification can be dragged from one list to the other; how the control shows more than
 * one ("Show") is the same on every profile.
 */
@Component({
  selector: 'pc-control-notifications',
  standalone: true,
  imports: [
    OverlayModule, CdkDropListGroup, CdkDropList, CdkDrag, CdkDragHandle, IconComponent, SegmentedComponent, SelectComponent, ColorPickerComponent,
    ToggleComponent, SliderComponent, StatusDotComponent, TemplateInputComponent, AppPickerComponent, PopupFitDirective,
  ],
  templateUrl: './control-notifications.component.html',
  styleUrl: './control-notifications.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ControlNotificationsComponent {
  private readonly http = inject(HttpClient);
  private readonly state = inject(DeviceStateService);
  private readonly toast = inject(ToastService);
  private readonly platform = inject(PlatformService);
  private readonly integrations = inject(IntegrationDataService);

  readonly serial = input.required<string>();
  /** The control's name in the save: knob:&lt;n&gt;, slider:&lt;n&gt;, logo or control:&lt;index&gt;. */
  readonly control = input.required<string>();
  readonly profile = input.required<string>();
  readonly kind = input.required<NotificationKind>();
  /** The control's index on the device, for what a display's text can use. */
  readonly controlIndex = input<number>(0);
  /** The display's lines. */
  readonly lines = input<number>(1);

  readonly limits = safeResource(httpResource<PlatformLimitsDto>(() => '/api/platform/limits'));

  private readonly snap = this.state.snapshotFor(this.serial);

  /** The control's notifications as the backend holds them. */
  private readonly saved = computed<ControlNotifications>(() => {
    const s = this.snap();
    const control = this.control();
    const p = this.profile();
    const ps = s?.currentProfileSnapshot?.name === p ? s.currentProfileSnapshot
      : s?.baseLayerSnapshot?.name === p ? s.baseLayerSnapshot : undefined;
    return {
      own: ps?.notifications?.[control] ?? [],
      every: s?.notifications?.[control] ?? [],
      show: s?.notificationShow?.[control] ?? DEFAULT_SHOW,
    };
  });
  /** Edits not yet back from the backend. */
  private readonly pending = signal<ControlNotifications | null>(null);
  readonly value = computed(() => this.pending() ?? this.saved());

  readonly show = computed(() => this.value().show);
  readonly hasShowChoice = computed(() => this.kind() !== 'onoff');
  readonly showChanged = computed(() => this.show().allInTurn || this.show().atOnce || (this.show().turnSeconds ?? DEFAULT_TURN_SECONDS) !== DEFAULT_TURN_SECONDS);
  readonly heading = computed(() => !this.hasShowChoice() ? 'NOTIFICATIONS'
    : this.show().allInTurn ? 'NOTIFICATIONS · ALL IN TURN' : 'NOTIFICATIONS · TOP ONE');

  readonly showOptions: SegmentOption<boolean>[] = [{ value: false, label: 'Top one' }, { value: true, label: 'All in turn' }];
  readonly stepOptions: SegmentOption<boolean>[] = [{ value: true, label: 'At once' }, { value: false, label: 'Flow' }];
  readonly effectOptions: SegmentOption<AlertEffect>[] = [
    { value: 'STEADY', label: 'Steady' }, { value: 'BLINK', label: 'Blink' }, { value: 'PULSE', label: 'Pulse' }];
  readonly onOffOptions: SegmentOption<AlertEffect>[] = [{ value: 'STEADY', label: 'On' }, { value: 'BLINK', label: 'Blink' }];
  readonly secondOptions: SegmentOption<boolean>[] = [{ value: false, label: 'Off' }, { value: true, label: 'Color' }];
  readonly brightnessOptions: SegmentOption<boolean>[] = [{ value: false, label: 'As the panel' }, { value: true, label: 'Own' }];

  /** What a display shows of a notification without its own text. */
  readonly appPlaceholder = '{{ notification.app }}';

  readonly showOpen = signal(false);
  readonly addOpen = signal<Block | null>(null);
  readonly expanded = signal<string | null>(null);
  readonly exceptOpen = signal<string | null>(null);

  /** The triggers this platform reads. */
  readonly addTriggers = computed(() => this.platform.os() === 'mac' ? TRIGGERS.filter(t => !NOT_ON_MAC.has(t.value)) : TRIGGERS);

  triggerOptions(alert: NotificationAlert): SelectOption<string>[] {
    return TRIGGERS.filter(t => this.addTriggers().includes(t) || t.value === alert.trigger).map(t => ({ value: t.value, label: t.label }));
  }

  triggerIcon(trigger: AlertTrigger): IconName { return TRIGGERS.find(t => t.value === trigger)?.icon ?? 'bell'; }

  /** "WhatsApp — Notification", "Any app — Microphone in use". */
  title(alert: NotificationAlert): string {
    const trigger = TRIGGERS.find(t => t.value === alert.trigger)?.short ?? alert.trigger;
    return `${alert.app ? this.appLabel(alert.app) : 'Any app'} — ${trigger}`;
  }

  /** An app by its name, without .exe and the like; a store app by the name before its publisher id. */
  private appLabel(app: string): string {
    const item = this.integrations.processItems().find(p => p.key.toLowerCase() === app.toLowerCase());
    const name = item?.label ?? app;
    const file = name.split(/[\\/]/).pop() ?? name;
    if (file.includes('_')) return file.split('_')[0].split('.').pop() || file;
    return file.split('.')[0] || file;
  }

  appOptions(alert: NotificationAlert): SelectOption<string>[] {
    const apps = this.integrations.processItems().map(p => ({ value: p.key, label: p.label }));
    if (alert.app && !apps.some(a => a.value.toLowerCase() === alert.app!.toLowerCase())) apps.unshift({ value: alert.app, label: alert.app });
    return alert.trigger === 'NOTIFICATION' || alert.trigger === 'TASKBAR_FLASH' ? apps : [{ value: '', label: 'Any app' }, ...apps];
  }

  readonly processItems = computed(() => this.integrations.processItems());
  refreshProcesses(): void { this.integrations.refreshProcesses(); }

  /** Notification senders the app has seen. */
  readonly sources = signal<string[]>([]);

  refreshSources(): void {
    this.http.get<string[]>('/api/alerts/notification-sources').subscribe({ next: s => this.sources.set(s ?? []), error: () => {} });
  }

  sourceOptions(alert: NotificationAlert): SelectOption<string>[] {
    const sources = [...this.sources()];
    if (alert.source && !sources.some(s => s.toLowerCase() === alert.source!.toLowerCase())) sources.unshift(alert.source);
    return [{ value: '', label: 'From the app name' }, ...sources.map(s => ({ value: s, label: s }))];
  }

  // ── status ────────────────────────────────────────────────────────────────

  status(alert: NotificationAlert): 'showing' | 'waiting' | null {
    if (!alert.id || this.pending()) return null;
    const lit = this.state.alertsLit();
    return lit.showing.includes(alert.id) ? 'showing' : lit.waiting.includes(alert.id) ? 'waiting' : null;
  }

  count(list: NotificationAlert[]): string {
    return list.length === 0 ? 'No notifications' : list.length === 1 ? '1 notification' : `${list.length} notifications`;
  }

  // ── the dot that plays how the light goes from one to the next ────────────

  private readonly dot = viewChild<ElementRef<HTMLElement>>('dot');
  /** The colors of the first two notifications that are on. */
  readonly dotColors = computed(() => [...this.value().own, ...this.value().every].filter(a => !a.disabled).slice(0, 2).map(a => a.color));
  readonly dotStill = computed(() => !this.show().allInTurn || this.dotColors().length < 2);

  private readonly dotAnimation = effect(onCleanup => {
    const el = this.dot()?.nativeElement;
    if (!el || this.dotStill()) return;
    const [a, b] = this.dotColors();
    const turn = (this.show().turnSeconds ?? DEFAULT_TURN_SECONDS) * 1000;
    const flow = Math.min(FLOW_MS, turn) / (2 * turn);
    const frames: Keyframe[] = this.show().atOnce
      ? [{ offset: 0, background: a }, { offset: 0.5, background: a }, { offset: 0.5, background: b }, { offset: 1, background: b }]
      : [{ offset: 0, background: b }, { offset: flow, background: a }, { offset: 0.5, background: a }, { offset: 0.5 + flow, background: b }, { offset: 1, background: b }];
    const animation = el.animate(frames, { duration: 2 * turn, iterations: Infinity });
    onCleanup(() => animation.cancel());
  });

  // ── editing ───────────────────────────────────────────────────────────────

  private saveTimer?: ReturnType<typeof setTimeout>;
  private flush?: () => void;

  constructor() {
    // notifications are only followed once something asks, so whether that works is known a moment later
    const limitsTimer = setTimeout(() => this.limits.reload(), 3000);
    inject(DestroyRef).onDestroy(() => {
      clearTimeout(limitsTimer);
      this.flushSave();
    });
  }

  /** On Linux, while a notification reads windows, which windows it can see. */
  readonly linuxWindows = computed(() => this.platform.os() === 'linux'
    && [...this.value().own, ...this.value().every].some(a => a.trigger === 'TASKBAR_FLASH' || a.trigger === 'WINDOW_TITLE'));

  /** Once the backend holds the edits, the page shows what it holds again (undo, another window). */
  private readonly caughtUp = effect(() => {
    const saved = this.saved();
    const pending = this.pending();
    if (pending && !this.saveTimer && same(saved, pending)) untracked(() => this.pending.set(null));
  });

  private update(change: (v: ControlNotifications) => ControlNotifications): void {
    const next = change(structuredClone(this.value()));
    const target = { serial: this.serial(), profile: this.profile(), control: this.control() };
    this.pending.set(next);
    this.flushSave();
    this.flush = () => this.http.put<void>(
      `/api/alerts/${encodeURIComponent(target.serial)}/profiles/${encodeURIComponent(target.profile)}/controls/${encodeURIComponent(target.control)}`,
      { profile: next.own, every: next.every, show: next.show }).subscribe({
      error: () => { this.toast.show('Could not save', { kind: 'error' }); this.pending.set(null); },
    });
    this.saveTimer = setTimeout(() => this.flushSave(), 350);
  }

  private flushSave(): void {
    clearTimeout(this.saveTimer);
    this.saveTimer = undefined;
    const flush = this.flush;
    this.flush = undefined;
    flush?.();
  }

  setShow(part: Partial<NotificationShow>): void {
    this.update(v => ({ ...v, show: { ...v.show, ...part } }));
  }

  setTurnSeconds(input: HTMLInputElement): void {
    const typed = Number(input.value);
    const seconds = Number.isFinite(typed) && input.value.trim() !== '' ? Math.min(60, Math.max(1, Math.round(typed))) : DEFAULT_TURN_SECONDS;
    input.value = String(seconds);
    this.setShow({ turnSeconds: seconds === DEFAULT_TURN_SECONDS ? undefined : seconds });
  }

  add(block: Block, trigger: AlertTrigger): void {
    this.addOpen.set(null);
    const id = crypto.randomUUID();
    const mic = trigger === 'MIC_IN_USE';
    const effect: AlertEffect = this.kind() === 'onoff' || !mic ? 'BLINK' : 'STEADY';
    const alert: NotificationAlert = {
      id, trigger, app: '', color: mic ? '#FF1A1A' : '#8A5CFF', effect, blink: effect === 'BLINK', disabled: false, stopAfterSeconds: 0,
    };
    this.update(v => ({ ...v, [block]: [...v[block], alert] }));
    this.expanded.set(id);
  }

  patch(block: Block, i: number, part: Partial<NotificationAlert>): void {
    this.update(v => ({ ...v, [block]: v[block].map((a, k) => k === i ? { ...a, ...part } : a) }));
  }

  remove(block: Block, i: number): void {
    this.update(v => ({ ...v, [block]: v[block].filter((_, k) => k !== i) }));
  }

  drop(event: CdkDragDrop<Block>): void {
    const from = event.previousContainer.data;
    const to = event.container.data;
    if (from === to && event.previousIndex === event.currentIndex) return;
    this.update(v => {
      if (from === to) moveItemInArray(v[to], event.previousIndex, event.currentIndex);
      else transferArrayItem(v[from], v[to], event.previousIndex, event.currentIndex);
      return v;
    });
  }

  toggleExpanded(alert: NotificationAlert): void {
    this.expanded.set(this.expanded() === alert.id ? null : alert.id ?? null);
  }

  effectOf(alert: NotificationAlert): AlertEffect {
    const effect = alert.effect ?? (alert.blink ? 'BLINK' : 'STEADY');
    return this.kind() === 'onoff' && effect === 'PULSE' ? 'BLINK' : effect;
  }

  /** The effect; {@code blink} follows it so an older version still blinks, and the time in effect is kept. */
  setEffect(block: Block, i: number, alert: NotificationAlert, effect: AlertEffect): void {
    this.patch(block, i, { effect, blink: effect === 'BLINK', periodMs: this.period(alert) });
  }

  /** The time per blink or pulse in effect, as the backend reads it. */
  period(alert: NotificationAlert): number { return alert.periodMs ?? (alert.effect == null && alert.blink ? 1000 : 1200); }

  setPeriod(block: Block, i: number, alert: NotificationAlert, input: HTMLInputElement): void {
    const previous = this.period(alert);
    const typed = input.value.trim() === '' ? NaN : Number(input.value);
    const periodMs = Number.isFinite(typed) ? Math.min(10000, Math.max(200, Math.round(typed))) : previous;
    input.value = String(periodMs);
    if (periodMs !== previous) this.patch(block, i, { periodMs });
  }

  setStopAfter(block: Block, i: number, input: HTMLInputElement): void {
    const typed = Math.round(Number(input.value));
    const seconds = Number.isFinite(typed) && typed > 0 ? typed : 0;
    input.value = seconds ? String(seconds) : '';
    this.patch(block, i, { stopAfterSeconds: seconds });
  }

  removeExcept(block: Block, i: number, alert: NotificationAlert, app: string): void {
    this.patch(block, i, { exceptApps: (alert.exceptApps ?? []).filter(a => a !== app) });
  }

  /** The display text, one entry per line; more lines than the display keeps the rest on its last line. */
  textLines(alert: NotificationAlert): string[] {
    const count = Math.max(1, this.lines());
    const parts = (alert.text ?? '').split('\n');
    return Array.from({ length: count }, (_, i) => i < count - 1 ? parts[i] ?? '' : parts.slice(i).join('\n'));
  }

  setTextLine(block: Block, i: number, alert: NotificationAlert, line: number, value: string): void {
    const lines = this.textLines(alert);
    lines[line] = value.replace(/\n/g, ' ');
    this.patch(block, i, { text: lines.join('\n').replace(/\n+$/, '') || undefined });
  }

  templateContext(alert: NotificationAlert): TemplateContext {
    return { serial: this.serial(), control: this.controlIndex(), slot: `notification:${alert.trigger}:${alert.id ?? ''}` };
  }

  preview(alert: NotificationAlert): void {
    if (!alert.id) return;
    this.http.post<void>(`/api/alerts/preview/${encodeURIComponent(alert.id)}`, {}).subscribe({
      error: () => this.toast.show('Could not show the notification', { kind: 'error' }),
    });
  }
}

/** Whether two sets of notifications say the same, whatever the backend leaves out of an empty or default field. */
function same(a: ControlNotifications, b: ControlNotifications): boolean {
  return JSON.stringify(normalize(a)) === JSON.stringify(normalize(b));
}

function normalize(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(normalize);
  if (value && typeof value === 'object') {
    return Object.fromEntries(Object.entries(value)
      .filter(([k, v]) => k !== 'target' && v != null && v !== false && v !== '' && v !== 0 && !(Array.isArray(v) && v.length === 0))
      .sort(([x], [y]) => x.localeCompare(y))
      .map(([k, v]) => [k, normalize(v)]));
  }
  return value;
}
