import {
  ChangeDetectionStrategy, Component, computed, DestroyRef, effect, ElementRef, inject, input, linkedSignal, output, signal, TemplateRef, untracked, viewChild,
} from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { RouterLink } from '@angular/router';
import { HttpClient, httpResource } from '@angular/common/http';
import { CdkDrag, CdkDragDrop, CdkDragHandle, CdkDropList, CdkDropListGroup, moveItemInArray, transferArrayItem } from '@angular/cdk/drag-drop';
import { OverlayModule } from '@angular/cdk/overlay';
import {
  ColorPickerComponent, IconComponent, IconName, PopupFitDirective, SegmentedComponent, SegmentOption, SelectComponent, SelectOption, StatusDotComponent,
  ToastService, ToggleComponent,
} from '../../ui';
import { AlertTrigger, CopiedLook, NotificationAlert, NotificationShow, OutputDefaultDto, OutputSetting, PlatformLimitsDto } from '../../models/generated/backend.types';
import { DeviceStateService } from '../../services/device-state.service';
import { GnomeFocusService } from '../../services/gnome-focus.service';
import { HistoryService } from '../../services/history.service';
import { PlatformService } from '../../services/platform.service';
import { safeResource } from '../../services/safe-resource';
import { SettingsService } from '../../services/settings.service';
import { TemplateContext, TemplateService } from '../../services/template.service';
import { screenColors } from '../template-builder/template-model';
import { GroupStatusService } from '../commands/group-status.service';
import { commandTitle } from '../commands/describe-command';
import { IntegrationDataService } from '../commands/integration-data.service';
import { ListRow, RowListComponent } from '../commands/row-list.component';
import { ConditionCardComponent, ConditionKind, effectOf, NOTIFICATION_GROUP } from './condition-card.component';
import { describeCondition, describeLevel, describeText, OWN_MUTED } from './describe-value';
import { followed, followedCondition } from './followed-state';
import { levelDefault } from './level-default';
import { LookClipboardService, NEW_COLOR, pastedLines } from './look-clipboard.service';
import { ShownLevel, ShowsLevelComponent } from './shows-level.component';
import { iconLabel, ShownFace, ShowsFaceComponent } from './shows-face.component';
import { ShowsTextComponent, TextFallback } from './shows-text.component';
import { conditionOf, readCondition, startOf, WHEN_ROWS, WhenRow, withoutSigns } from './value-rows';
import { ValueOptionsService } from './value-options.service';

export type { ConditionKind } from './condition-card.component';

type Block = 'every' | 'own';
interface Lines { every: NotificationAlert[]; own: NotificationAlert[]; show: NotificationShow; }

/** A color's own settings, for when none of the conditions is so. */
export interface OtherwiseColor {
  title: string;
  /** A CSS background. */
  swatch: string;
  /** Nothing chosen: the base layer decides. */
  inherited: boolean;
}

const DEFAULT_SHOW: NotificationShow = { allInTurn: false, atOnce: false };
const DEFAULT_TURN_SECONDS = 2;
const FLOW_MS = 800;
const MUTED_COLOR = '#FF0000';
const OTHERWISE = 'otherwise';
const PASTE = 'clipboard';

const TRIGGER_WORDS: Partial<Record<AlertTrigger, string>> = {
  NOTIFICATION: 'Shows a notification', TASKBAR_FLASH: 'Flashes in the taskbar', WINDOW_TITLE: 'Window title contains', MIC_IN_USE: 'Uses the microphone',
};

/**
 * The conditions of one control: what it shows while something is so, the top line that applies first. Those of every
 * profile come before those of the edited profile, which ends with "Is muted", where the control's action has such a state,
 * and with what it shows otherwise. Without a condition there is no list: only what the control shows, with "Is muted" as a
 * switch below it. Both lists are saved together, so a line can be dragged from one to the other.
 */
@Component({
  selector: 'pc-control-conditions',
  standalone: true,
  imports: [
    RouterLink,
    NgTemplateOutlet, OverlayModule, CdkDropListGroup, CdkDropList, CdkDrag, CdkDragHandle, PopupFitDirective, IconComponent, SegmentedComponent, SelectComponent,
    StatusDotComponent, ToggleComponent, ColorPickerComponent, RowListComponent, ConditionCardComponent, ShowsTextComponent, ShowsLevelComponent, ShowsFaceComponent,
  ],
  templateUrl: './control-conditions.component.html',
  styleUrl: './control-conditions.component.scss',
  host: { '[style.--display-background]': 'screen()?.background', '[style.--display-text]': 'screen()?.text' },
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ControlConditionsComponent {
  private readonly http = inject(HttpClient);
  private readonly state = inject(DeviceStateService);
  private readonly toast = inject(ToastService);
  readonly platform = inject(PlatformService);
  private readonly gnomeFocus = inject(GnomeFocusService);
  private readonly settings = inject(SettingsService);
  private readonly status = inject(GroupStatusService);
  private readonly integrations = inject(IntegrationDataService);
  private readonly names = inject(ValueOptionsService);
  private readonly templates = inject(TemplateService);

  readonly serial = input.required<string>();
  /** The control's name in the save: knob:<n>, slider:<n>, logo or control:<index>. */
  readonly control = input.required<string>();
  readonly profile = input.required<string>();
  readonly kind = input.required<ConditionKind>();
  /** The control's index on the device, for what a text can use. */
  readonly controlIndex = input<number>(0);
  /** A display's lines. */
  readonly lines = input<number>(1);
  /** A button of a virtual device: what is on it can change along with its light. */
  readonly face = input(false);
  /** The panel shows one light over all its controls: only notifications count, and the control has nothing of its own. */
  readonly notificationsOnly = input(false);
  /** For a color: its settings, and what they come down to. */
  readonly body = input<TemplateRef<unknown> | null>(null);
  readonly color = input<OtherwiseColor | null>(null);
  /** For an output: what it is set to, and what decides while it isn't. */
  readonly setting = input<OutputSetting>({});
  readonly outputDefault = input<OutputDefaultDto | undefined>();
  /** What a display is about without a text: "Fader". */
  readonly nameOf = input<string>('');
  readonly settingChange = output<Partial<OutputSetting>>();

  /** The colors of the display itself, which a text shown as it stands there takes. */
  readonly screen = computed(() => {
    const item = this.kind() === 'display' ? this.snap()?.descriptor?.layout?.items.find(i => `control:${i.index}` === this.control()) : undefined;
    const colors = item && screenColors(item);
    return colors ? { background: `light-dark(${colors.light.background}, ${colors.dark.background})`, text: `light-dark(${colors.light.text}, ${colors.dark.text})` } : null;
  });

  readonly limits = safeResource(httpResource<PlatformLimitsDto>(() => '/api/platform/limits'));
  private readonly snap = this.state.snapshotFor(this.serial);
  private readonly profileSnapshot = computed(() => {
    const s = this.snap();
    return s?.currentProfileSnapshot?.name === this.profile() ? s?.currentProfileSnapshot : s?.baseLayerSnapshot?.name === this.profile() ? s?.baseLayerSnapshot : undefined;
  });

  // ── the lines ─────────────────────────────────────────────────────────────
  private readonly mutedId = computed(() => `muted|${this.serial()}|${this.control()}`);
  /** Whether "Is muted" is a line of its own: on every colored light of a control, and on a light that follows its action. */
  readonly hasMuted = computed(() => (this.kind() === 'color' && this.control() !== 'logo' || this.kind() === 'onoff' && this.outputDefault()?.by === 'action') && !this.notificationsOnly());

  /** The lines as the backend holds them, with "Is muted" last while nobody touched it. */
  private readonly saved = computed<Lines>(() => {
    const control = this.control();
    const s = this.snap();
    return this.withMuted({
      own: this.profileSnapshot()?.notifications?.[control] ?? [],
      every: s?.notifications?.[control] ?? [],
      show: s?.notificationShow?.[control] ?? DEFAULT_SHOW,
    });
  });
  /** Edits not yet back from the backend. */
  readonly pending = signal<Lines | null>(null);
  readonly value = computed(() => this.pending() ?? this.saved());
  readonly muted = computed(() => this.value().own.find(isMuted));

  /** The lines a block shows: over a light for the whole panel only notifications count. */
  shown(block: Block): NotificationAlert[] {
    const list = this.value()[block];
    return this.notificationsOnly() ? list.filter(isNotification) : list;
  }
  /** Nothing but "Is muted" as it comes, or for a light with a choice of its own: the control shows its own settings, without a list. */
  readonly simple = computed(() => !this.notificationsOnly() && this.value().every.length === 0
    && this.value().own.every(a => isMuted(a) && !a.source && (this.kind() === 'onoff' ? !a.disabled || !!this.setting().condition && this.setting().condition !== PRESSED.value : effectOf(a, this.kind()) === 'STEADY' && a.brightness == null)));

  private withMuted(v: Lines): Lines {
    return !this.hasMuted() || v.own.some(isMuted) ? v : { ...v, own: [...v.own, this.defaultMuted()] };
  }
  private defaultMuted(): NotificationAlert {
    return { id: this.mutedId(), trigger: 'MUTED', color: MUTED_COLOR, effect: 'STEADY', blink: false, disabled: false };
  }
  /** Whether a line is what the control's action gives it, which isn't saved. */
  isDefaultMuted(a: NotificationAlert): boolean { return isMuted(a) && !a.source; }

  /** The lines name their apps as the desktop does. */
  private readonly _apps = effect(() => {
    if ([...this.value().own, ...this.value().every].some(a => !isMuted(a) || a.source)) this.integrations.wantInstalledApps();
  });

  /** The rows of both "add" buttons and of a card's What. */
  readonly rows = computed<ListRow[]>(() => {
    const mac = this.platform.os() === 'mac';
    return WHEN_ROWS.filter(r => (r.trigger ? true : !this.notificationsOnly() && this.status.lists(r.group)) && !(r.notOnMac && mac));
  });
  readonly notificationGroup = NOTIFICATION_GROUP;

  // ── what the control goes by ──────────────────────────────────────────────
  /** What the control's actions control, "" while they have nothing that can be muted. */
  private readonly target = signal<{ name: string; mutes: boolean }>({ name: '', mutes: false });
  private readonly _target = effect(onCleanup => {
    this.profileSnapshot();
    this.outputDefault();
    if (!this.hasMuted()) return;
    const context: TemplateContext = { serial: this.serial(), control: this.controlIndex(), slot: this.kind() === 'onoff' ? 'press' : 'rotate' };
    const asked = this.templates.preview('{{ name }}\n{{ muted }}', context).subscribe({
      next: p => {
        const [name, muted] = (p.output ?? '').split('\n');
        // an app that isn't running has no such state now, but its volume action is about it all the same
        const volume = this.profileSnapshot()?.dialData?.[this.controlIndex()]?.commands?.some(c => String((c as { _type?: string })._type).startsWith('volume.'));
        this.target.set({ name: name.trim(), mutes: !!muted?.trim() || !!volume });
      }, error: () => {},
    });
    onCleanup(() => asked.unsubscribe());
  });
  /** What "Is muted" follows and the state it waits for. */
  readonly followed = computed(() => {
    const d = this.outputDefault();
    const { name, mutes } = this.target();
    if (this.kind() === 'onoff' && d?.by === 'action') {
      // "Mute Spotify" is about Spotify
      const muted = /^(?:un)?mute (.+)$/i.exec(commandTitle(d.action, this.integrations))?.[1];
      return followed(d.action, muted ?? (name || 'its action'), d.follows);
    }
    return { subject: mutes && name ? name : 'this control', state: 'muted' };
  });
  readonly followedLabel = computed(() => capital(this.followed().subject));

  title(a: NotificationAlert): string {
    if (isMuted(a)) return a.source ? `${this.sourceLabel(a.source)} — Is muted` : `${this.followedLabel()} — Is ${this.followed().state}`;
    if (a.trigger === 'CONDITION') return describeCondition(a.condition, this.names, this.serial(), this.nameOf() || undefined);
    const needsApp = a.trigger === 'NOTIFICATION' || a.trigger === 'TASKBAR_FLASH';
    if (!a.app && needsApp) return WHEN_ROWS.find(r => r.trigger === a.trigger)?.name ?? '';
    return `${a.app ? this.appLabel(a.app) : 'Any app'} — ${TRIGGER_WORDS[a.trigger]}`;
  }
  /** What a display, ring or meter shows for a line, under its title. */
  shows(a: NotificationAlert): string {
    if (this.kind() === 'display') return a.text?.trim() ? describeText(a.text, this.names, this.serial()) : isNotification(a) ? 'Notification app' : 'As otherwise';
    if (this.face()) return this.faceTitle(a);
    if (this.kind() !== 'level' && this.kind() !== 'meter') return '';
    if (a.audioSource) return this.soundOf(a.audioSource);
    return a.level?.trim() ? describeLevel(a.level, this.names, this.serial()) ?? withoutSigns(a.level) : 'As otherwise';
  }
  private faceTitle(face: ShownFace): string {
    return face.icon ? `Icon: ${iconLabel(face.icon)}` : face.text?.trim() ? describeText(face.text, this.names, this.serial()) : '';
  }
  private soundOf(source: string): string {
    return `${this.sourceLabel(source === 'defaultInput' ? 'Default microphone' : source === 'defaultOutput' ? 'Default output' : source)}, sound`;
  }
  cardIcon(a: NotificationAlert): IconName {
    if (isMuted(a)) return a.source || this.followed().state === 'muted' ? 'volume-x' : 'lightbulb';
    if (a.trigger === 'CONDITION') return readCondition(a.condition ?? '')?.row.icon ?? (OWN_MUTED.test(a.condition?.trim() ?? '') ? 'volume-x' : 'split');
    return WHEN_ROWS.find(r => r.trigger === a.trigger)?.icon ?? 'bell';
  }
  light(a: NotificationAlert): 'on' | 'blink' | 'off' {
    const effect = effectOf(a, 'onoff');
    return effect === 'STEADY' ? 'on' : effect === 'OFF' ? 'off' : 'blink';
  }

  private sourceLabel(source: string): string {
    return source.startsWith('app:') ? this.appLabel(source.slice(4)) : source.replace(/, Mute$/, '');
  }
  /** An app by its name, without .exe and the like; a store app by the name before its publisher id. */
  private appLabel(app: string): string {
    const item = this.integrations.knownApps().find(p => p.key.toLowerCase() === app.toLowerCase());
    const name = item?.label ?? app;
    const file = name.split(/[\\/]/).pop() ?? name;
    if (file.includes('_')) return file.split('_')[0].split('.').pop() || file;
    return file.split('.')[0] || file;
  }

  // ── otherwise ─────────────────────────────────────────────────────────────
  /** What an output shows by itself, in words, and as the template that gives the same. */
  readonly fallback = computed<TextFallback>(() => {
    const d = this.outputDefault();
    const base = { name: 'As in the base layer', description: 'What the base layer shows here' };
    const kind = this.kind();
    if (kind === 'display') {
      const icon: IconName = 'letters';
      // an action that names what it acts on: the selected Discord member
      const named = d?.action ? "{{ discord.selected.name ?: '—' }}" : '';
      switch (d?.by) {
        case 'baseLayer': return { ...base, icon };
        case 'time': return { name: 'Time — With seconds', description: 'Hours, minutes and seconds', icon: 'clock', text: '{{ time.clockWithSeconds }}' };
        case 'nothing': return { name: 'Nothing', icon };
        case 'bank': return { name: 'Bank and name', description: 'The active bank, and what it controls', icon, text: '{{ bank.control }}' + (named && `\n${named}`) };
        default: return { name: this.nameOf() ? `${this.nameOf()} — Name` : 'Name', description: 'What its action controls', icon, text: named || '{{ name }}' };
      }
    }
    if (kind === 'meter') return { name: this.nameOf() ? `${this.nameOf()} — Sound` : 'Default output — Sound', description: 'What its action controls', icon: 'volume' };
    return levelDefault(d, this.nameOf());
  });

  readonly lightOptions = computed<SelectOption<string>[]>(() => {
    const d = this.outputDefault();
    const label = d?.by === 'baseLayer' ? 'As in the base layer' : d?.by === 'action' ? 'Off' : PRESSED.label;
    return [{ value: '', label, tag: 'DEFAULT', light: d?.by === 'action' ? 'off' : 'on' },
      { value: 'on', label: 'On', light: 'on' }, { value: 'off', label: 'Off', light: 'off' }, { value: 'blink', label: 'Blinks', light: 'blink' },
      ...(this.pressedByDefault() ? [] : [PRESSED])];
  });
  private readonly pressedByDefault = computed(() => { const by = this.outputDefault()?.by; return by !== 'action' && by !== 'baseLayer'; });
  readonly lightValue = computed(() => {
    const condition = this.setting().condition ?? '';
    return condition === PRESSED.value && this.pressedByDefault() ? '' : condition;
  });

  /** A light with a fixed state no longer follows its action, until it is back to its default. */
  setLight(value: string): void {
    this.settingChange.emit({ condition: value || undefined });
    if (!value) this.update(v => ({ ...v, own: v.own.map(a => this.isDefaultMuted(a) ? { ...a, disabled: false } : a) }));
  }

  /** Without a list, a light that follows its action: what it does while that is so, and what otherwise. */
  readonly whileOptions = lightStates('on');
  readonly otherwiseOptions: SelectOption<Otherwise>[] = [...lightStates('off'), PRESSED];
  readonly otherwiseFixed = computed(() => (this.setting().condition || 'off') as Otherwise);
  readonly whileLight = computed<LightState>(() => {
    const muted = this.muted();
    return !muted ? 'on' : muted.disabled ? this.otherwiseFixed() as LightState : this.light(muted);
  });
  setLights(whileSo: LightState, otherwise: Otherwise): void {
    const effect = whileSo === 'on' ? 'STEADY' : whileSo === 'off' ? 'OFF' : 'BLINK';
    if (otherwise !== this.otherwiseFixed()) this.settingChange.emit({ condition: otherwise === 'off' ? undefined : otherwise });
    this.update(v => ({ ...v, own: v.own.map(a => this.isDefaultMuted(a) ? { ...a, effect, blink: effect === 'BLINK', disabled: false } : a) }));
  }

  /** What is on a button while its action's state is on, and otherwise. */
  readonly whileFace = computed<ShownFace>(() => faceOf(this.muted()?.disabled ? this.setting() : this.muted() ?? {}));
  readonly otherwiseFace = computed<ShownFace>(() => faceOf(this.setting()));
  readonly faceContext = computed<TemplateContext>(() => ({ serial: this.serial(), control: this.controlIndex(), slot: 'press' }));
  setFace(face: ShownFace): void { this.settingChange.emit({ icon: face.icon, text: face.text }); }
  setWhileFace(face: ShownFace): void {
    const light = this.whileLight();
    const effect = light === 'on' ? 'STEADY' : light === 'off' ? 'OFF' : 'BLINK';
    this.update(v => ({ ...v, own: v.own.map(a => this.isDefaultMuted(a) ? { ...a, effect, blink: effect === 'BLINK', disabled: false, icon: face.icon, text: face.text } : a) }));
  }

  readonly displayContext = computed<TemplateContext>(() => ({ serial: this.serial(), control: this.controlIndex(), slot: 'display' }));
  readonly levelContext = computed<TemplateContext>(() => ({ serial: this.serial(), control: this.controlIndex(), slot: 'rotate' }));
  readonly shownLevel = computed<ShownLevel>(() => {
    const s = this.setting();
    if (s.level === 'value') return { level: s.levelValue ?? '' };
    return s.level === 'none' ? { level: '0' } : s.audioSource ? { audioSource: s.audioSource } : {};
  });
  setLevel(v: ShownLevel): void {
    this.settingChange.emit(v.level === '0' && this.kind() === 'level' ? { level: 'none', levelValue: undefined }
      : v.level != null ? { level: 'value', levelValue: v.level, audioSource: undefined } : { level: undefined, levelValue: undefined, audioSource: v.audioSource });
  }

  readonly otherwiseDefault = computed(() => {
    const s = this.setting();
    switch (this.kind()) {
      case 'color': return !!this.color()?.inherited;
      case 'onoff': return !s.condition && !s.icon && !s.text?.trim();
      case 'display': return !s.text?.trim();
      default: return Object.keys(this.shownLevel()).length === 0;
    }
  });
  readonly otherwiseTitle = computed(() => {
    const s = this.setting();
    const fallback = lowerSecond(this.fallback().name);
    switch (this.kind()) {
      case 'color': return this.color()?.title ?? '';
      case 'onoff': return [this.lightOptions().find(o => o.value === this.lightValue())?.label ?? 'Own condition', this.face() ? this.faceTitle(s) : ''].filter(t => t).join(', ');
      case 'display': return s.text?.trim() ? describeText(s.text, this.names, this.serial()) : fallback;
      default: {
        const { level, audioSource } = this.shownLevel();
        if (level === '0') return 'Nothing';
        if (level != null) return describeLevel(level, this.names, this.serial()) ?? withoutSigns(level);
        return audioSource ? this.soundOf(audioSource) : fallback;
      }
    }
  });
  readonly otherwiseIcon = computed<IconName>(() => {
    switch (this.kind()) {
      case 'color': return 'palette';
      case 'onoff': return 'lightbulb';
      case 'display': return 'letters';
      default: return this.otherwiseDefault() ? this.fallback().icon : 'gauge';
    }
  });
  readonly otherwiseLight = computed(() => this.lightOptions().find(o => o.value === this.lightValue())?.light ?? 'on');

  // ── status ────────────────────────────────────────────────────────────────
  /** Whether the edited profile is the one running, so its lines are the ones worked out. */
  private readonly running = computed(() => this.snap()?.connected !== false && this.snap()?.currentProfileSnapshot?.name === this.profile());

  statusOf(a: NotificationAlert): 'showing' | 'waiting' | null {
    if (!a.id || a.disabled || this.pending() || !this.running() && this.value().own.includes(a)) return null;
    return this.state.alertsLit().showing.includes(a.id) ? 'showing' : 'waiting';
  }
  readonly otherwiseStatus = computed<'showing' | 'waiting' | null>(() => {
    if (this.pending() || !this.running()) return null;
    const showing = this.state.alertsLit().showing;
    return [...this.value().every, ...this.value().own].some(a => a.id && showing.includes(a.id)) ? 'waiting' : 'showing';
  });

  count(block: Block): string {
    const what = block === 'every' || this.notificationsOnly() ? 'notification' : 'condition';
    const n = this.shown(block).filter(a => !isMuted(a)).length;
    return n === 0 ? `No ${what}s` : n === 1 ? `1 ${what}` : `${n} ${what}s`;
  }

  // ── more than one at a time ───────────────────────────────────────────────
  readonly show = computed(() => this.value().show);
  readonly showOpen = signal(false);
  readonly showChanged = computed(() => this.show().allInTurn || this.show().atOnce || (this.show().turnSeconds ?? DEFAULT_TURN_SECONDS) !== DEFAULT_TURN_SECONDS);
  readonly heading = computed(() => `${this.notificationsOnly() ? 'NOTIFICATIONS' : 'CONDITIONS'} · ${this.show().allInTurn ? 'ALL IN TURN' : 'TOP ONE'}`);
  readonly showOptions: SegmentOption<boolean>[] = [{ value: false, label: 'Top one' }, { value: true, label: 'All in turn' }];
  readonly stepOptions: SegmentOption<boolean>[] = [{ value: true, label: 'At once' }, { value: false, label: 'Flow' }];

  /** The dot that plays how the light goes from one line to the next, in the colors of the first two that are on. */
  private readonly dot = viewChild<ElementRef<HTMLElement>>('dot');
  readonly dotColors = computed(() => [...this.shown('every'), ...this.shown('own')].filter(a => !a.disabled).slice(0, 2).map(a => a.color));
  readonly dotShown = computed(() => this.kind() === 'color' && this.show().allInTurn && this.dotColors().length === 2);
  private readonly _dotAnimation = effect(onCleanup => {
    const el = this.dot()?.nativeElement;
    if (!el) return;
    const [a, b] = this.dotColors();
    const turn = (this.show().turnSeconds ?? DEFAULT_TURN_SECONDS) * 1000;
    const flow = Math.min(FLOW_MS, turn) / (2 * turn);
    const frames: Keyframe[] = this.show().atOnce
      ? [{ offset: 0, background: a }, { offset: 0.5, background: a }, { offset: 0.5, background: b }, { offset: 1, background: b }]
      : [{ offset: 0, background: b }, { offset: flow, background: a }, { offset: 0.5, background: a }, { offset: 0.5 + flow, background: b }, { offset: 1, background: b }];
    const animation = el.animate(frames, { duration: 2 * turn, iterations: Infinity });
    onCleanup(() => animation.cancel());
  });

  setShow(part: Partial<NotificationShow>): void { this.update(v => ({ ...v, show: { ...v.show, ...part } })); }
  setTurnSeconds(input: HTMLInputElement): void {
    const typed = Number(input.value);
    const seconds = Number.isFinite(typed) && input.value.trim() !== '' ? Math.min(60, Math.max(1, Math.round(typed))) : DEFAULT_TURN_SECONDS;
    input.value = String(seconds);
    this.setShow({ turnSeconds: seconds === DEFAULT_TURN_SECONDS ? undefined : seconds });
  }

  // ── editing ───────────────────────────────────────────────────────────────
  readonly otherwise = OTHERWISE;
  readonly blocks: Block[] = ['every', 'own'];
  readonly expanded = linkedSignal<string, string | null>({ source: () => this.serial() + this.control() + this.profile(), computation: () => null });
  /** The line whose condition is to be written, as it was picked. */
  readonly startWriting = signal<string | null>(null);

  private readonly history = inject(HistoryService);
  private saveTimer?: ReturnType<typeof setTimeout>;
  private flush?: (done?: (saved: boolean) => void) => void;

  constructor() {
    const destroy = inject(DestroyRef);
    destroy.onDestroy(this.history.registerPending(() => new Promise(resolve => this.flush ? this.flushSave(resolve) : resolve(false))));
    // notifications are only followed once something asks, so whether that works is known a moment later
    const limitsTimer = setTimeout(() => this.limits.reload(), 3000);
    destroy.onDestroy(() => {
      clearTimeout(limitsTimer);
      this.flushSave();
    });
    // an undo shows what the backend holds again
    effect(() => {
      this.history.applied();
      untracked(() => { if (!this.saveTimer) this.pending.set(null); });
    });
    // on another control or profile: the edit made here is sent
    effect(() => {
      this.serial(); this.control(); this.profile();
      untracked(() => { this.flushSave(); this.pending.set(null); });
    });
  }

  /** What this PC lacks to follow notifications, while a line is about one. */
  readonly notificationsNote = computed(() =>
    [...this.shown('own'), ...this.shown('every')].some(a => a.trigger === 'NOTIFICATION') ? this.limits.value()?.notifications : undefined);

  /** On Linux, while a line reads windows, which windows it can see and what lets it see them all. */
  readonly linuxWindows = computed(() => {
    const lines = [...this.shown('own'), ...this.shown('every')];
    const titles = lines.some(a => a.trigger === 'WINDOW_TITLE');
    if (this.platform.os() !== 'linux' || !titles && !lines.some(a => a.trigger === 'TASKBAR_FLASH')) return '';
    if (!this.platform.listsWindows()) {
      return 'On Linux a taskbar flash is a window asking for attention, and window titles are read from the same windows. That works on X11, and on Wayland '
        + 'for apps that run through XWayland (Electron apps such as Discord usually do).';
    }
    const setting = this.gnomeFocus.problem() ? 'Focused app on GNOME' : titles && !this.settings.current()?.windowTitles ? 'Titles of all windows' : '';
    if (!setting) return '';
    const waits = this.gnomeFocus.waitsForLogin() ? 'log out and in again' : `switch on “${setting}”`;
    return `On Wayland this sees the windows of apps that run through XWayland (Electron apps such as Discord usually do). To see every window, ${waits}.`;
  });

  /** Once the backend holds the edits, the page shows what it holds again (undo, another window). */
  private readonly caughtUp = effect(() => {
    const saved = this.saved();
    const pending = this.pending();
    if (pending && !this.saveTimer && this.same(saved, pending)) untracked(() => this.pending.set(null));
  });

  private update(change: (v: Lines) => Lines): void {
    const next = change(structuredClone(this.value()));
    const own = this.toSave(next.own);
    const url = `/api/alerts/${encodeURIComponent(this.serial())}/profiles/${encodeURIComponent(this.profile())}/controls/${encodeURIComponent(this.control())}`;
    this.pending.set(this.withMuted(next));
    clearTimeout(this.saveTimer);
    this.flush = done => this.http.put<void>(url, { profile: own, every: next.every, show: next.show }).subscribe({
      next: () => done?.(true),
      error: () => { this.toast.show('Could not save', { kind: 'error' }); this.pending.set(null); done?.(false); },
    });
    this.saveTimer = setTimeout(() => this.flushSave(), 350);
  }

  /** Adding, removing and moving a line is an undo step of its own. */
  private step(change: (v: Lines) => Lines): void {
    void this.history.endEdit();
    this.update(change);
  }

  private flushSave(done?: (saved: boolean) => void): void {
    clearTimeout(this.saveTimer);
    this.saveTimer = undefined;
    const flush = this.flush;
    this.flush = undefined;
    flush?.(done);
  }

  /** "Is muted" as it comes from the action, last, is not saved. */
  private toSave(own: NotificationAlert[]): NotificationAlert[] {
    const last = own.at(-1);
    return last && this.same1(last, this.defaultMuted()) ? own.slice(0, -1) : own;
  }

  private same(a: Lines, b: Lines): boolean { return JSON.stringify(normalize(a)) === JSON.stringify(normalize(b)); }
  private same1(a: NotificationAlert, b: NotificationAlert): boolean { return JSON.stringify(normalize({ ...a, id: '' })) === JSON.stringify(normalize({ ...b, id: '' })); }

  add(block: Block, picked: ListRow): void {
    const row = picked as WhenRow;
    const id = crypto.randomUUID();
    const mic = row.trigger === 'MIC_IN_USE';
    const blinks = !!row.trigger && !(mic && this.kind() !== 'onoff');
    const alert: NotificationAlert = {
      id, color: mic ? '#FF1A1A' : NEW_COLOR, effect: blinks ? 'BLINK' : 'STEADY', blink: blinks, disabled: false, stopAfterSeconds: 0, ...about(row),
    };
    this.startWriting.set(row.form.kind === 'own' && !row.trigger ? id : null);
    this.step(v => ({ ...v, [block]: withLines(v[block], [alert]) }));
    this.expanded.set(id);
  }

  // ── copy and paste ────────────────────────────────────────────────────────
  private readonly clipboard = inject(LookClipboardService);
  private readonly copied = signal<CopiedLook | null>(null);

  /** Only lines are copied, as pasting adds them. */
  readonly copyable = computed(() => this.shown('every').length + this.shown('own').length > 0);

  copyLine(a: NotificationAlert): void { this.copy([a], this.title(a)); }
  copyAll(): void { this.copy([...this.shown('every'), ...this.shown('own')], 'all conditions and notifications'); }
  /** "Is muted" of the control's action is copied as a condition about the same thing, which can be changed where it is pasted. */
  private asCondition(a: NotificationAlert): NotificationAlert {
    const d = this.outputDefault();
    const i = this.controlIndex();
    const s = this.profileSnapshot();
    const actions = this.kind() === 'onoff' ? [d?.action]
      : s?.banks?.[i] ? [] : [...s?.dialData?.[i]?.commands ?? [], ...s?.buttonData?.[i]?.commands ?? []];
    return { ...a, trigger: 'CONDITION', condition: followedCondition(actions.filter(c => !!c), d?.follows) };
  }

  private copy(lines: NotificationAlert[], what: string): void {
    this.clipboard.copy({ kind: this.kind(), lines: lines.map(a => this.isDefaultMuted(a) ? this.asCondition(a) : a) }).subscribe({
      next: () => this.toast.show(`Copied ${what}`, { sub: 'add condition or add notification → From clipboard', kind: 'success' }),
      error: () => this.toast.show('Could not copy', { kind: 'error' }),
    });
  }

  readClipboard(): void {
    this.clipboard.read().subscribe({ next: look => this.copied.set(look), error: () => this.copied.set(null) });
  }

  private fitting(block: Block): NotificationAlert[] {
    const look = this.copied();
    return look ? pastedLines(look, { kind: this.kind(), own: block === 'own', notificationsOnly: this.notificationsOnly() }) : [];
  }

  /** What was copied, on top of the list a block adds from. */
  readonly pasteRows = computed<Record<Block, ListRow[]>>(() => ({ own: this.pasteRow('own'), every: this.pasteRow('every') }));
  private pasteRow(block: Block): ListRow[] {
    const parts = this.fitting(block).map(a => this.title(a));
    const description = parts.length ? parts.join(', ') : this.copied()?.lines.length ? 'What you copied goes on another kind of control, or under Only this profile' : 'Copy a condition or notification to add it here';
    return [{ key: PASTE, group: PASTE, name: 'From clipboard', words: 'paste copied', description, tooltip: description, icon: 'clipboard', unsupported: !parts.length }];
  }

  pick(block: Block, row: ListRow): void {
    if (row.key === PASTE) this.paste(block); else this.add(block, row);
  }

  private paste(block: Block): void {
    const lines = this.fitting(block);
    if (!lines.length) return;
    this.step(v => ({ ...v, [block]: withLines(v[block], lines) }));
    this.expanded.set(lines.length === 1 ? lines[0].id ?? null : null);
  }

  /** Makes a line about something else, keeping what it shows. */
  setWhat(alert: NotificationAlert, row: WhenRow): void {
    this.startWriting.set(row.form.kind === 'own' && !row.trigger ? alert.id ?? null : null);
    this.patch(alert, {
      app: row.trigger ? alert.app : undefined, source: undefined, pattern: undefined, exceptApps: undefined,
      stopAfterSeconds: row.trigger ? alert.stopAfterSeconds : 0, condition: undefined, ...about(row),
    });
  }

  patch(alert: NotificationAlert, part: Partial<NotificationAlert>): void {
    const change = (list: NotificationAlert[]) => list.map(a => a.id === alert.id ? { ...a, ...part } : a);
    this.update(v => ({ ...v, every: change(v.every), own: change(v.own) }));
  }

  /** Taking "Is muted" away puts it back as it comes from the action. */
  remove(alert: NotificationAlert): void {
    this.step(v => ({ ...v, every: v.every.filter(a => a.id !== alert.id), own: v.own.filter(a => a.id !== alert.id) }));
  }

  /** "Is muted" comes from the profile's action, so it stays in the profile. */
  readonly takes = (drag: CdkDrag<NotificationAlert>, list: CdkDropList<Block>): boolean => list.data !== 'every' || !isMuted(drag.data);

  drop(event: CdkDragDrop<Block>): void {
    const from = event.previousContainer.data;
    const to = event.container.data;
    if (from === to && event.previousIndex === event.currentIndex) return;
    this.step(v => {
      // over a light for the whole panel the lines left out keep their place after the others
      const lists: Record<Block, NotificationAlert[]> = { every: [...this.part(v.every, true)], own: [...this.part(v.own, true)] };
      if (from === to) moveItemInArray(lists[to], event.previousIndex, event.currentIndex);
      else transferArrayItem(lists[from], lists[to], event.previousIndex, event.currentIndex);
      return { ...v, every: [...lists.every, ...this.part(v.every, false)], own: [...lists.own, ...this.part(v.own, false)] };
    });
  }
  private part(list: NotificationAlert[], shown: boolean): NotificationAlert[] {
    return list.filter(a => shown === (!this.notificationsOnly() || isNotification(a)));
  }

  toggle(id: string | undefined): void {
    void this.history.endEdit();
    this.expanded.set(this.expanded() === id ? null : id ?? null);
  }

  preview(alert: NotificationAlert): void {
    if (!alert.id) return;
    this.http.post<void>(`/api/alerts/preview/${encodeURIComponent(alert.id)}`, {}).subscribe({
      error: () => this.toast.show('Could not show it', { kind: 'error' }),
    });
  }
}

type LightState = 'on' | 'off' | 'blink';
type Otherwise = LightState | 'pressed';
/** What a light without a state to follow does by itself, and any light can do otherwise. */
const PRESSED: SelectOption<'pressed'> = { value: 'pressed', label: 'On while pressed', light: 'on' };
function lightStates(byDefault: LightState): SelectOption<LightState>[] {
  const all: SelectOption<LightState>[] = [{ value: 'on', label: 'On', light: 'on' }, { value: 'off', label: 'Off', light: 'off' }, { value: 'blink', label: 'Blinks', light: 'blink' }];
  return all.map(o => o.value === byDefault ? { ...o, tag: 'DEFAULT' } : o);
}

function faceOf(from: ShownFace): ShownFace { return { icon: from.icon, text: from.text }; }

function isMuted(a: NotificationAlert): boolean { return a.trigger === 'MUTED'; }
/** The list with new lines on top of what would otherwise hide them: "Is muted". */
function withLines(list: NotificationAlert[], added: NotificationAlert[]): NotificationAlert[] {
  const muted = list.findIndex(isMuted);
  return muted < 0 ? [...list, ...added] : [...list.slice(0, muted), ...added, ...list.slice(muted)];
}
function isNotification(a: NotificationAlert): boolean { return a.trigger !== 'MUTED' && a.trigger !== 'CONDITION'; }

function about(row: WhenRow): Pick<NotificationAlert, 'trigger' | 'condition'> {
  return row.trigger ? { trigger: row.trigger } : { trigger: 'CONDITION', condition: conditionOf(startOf(row)) };
}

function capital(text: string): string { return text.charAt(0).toUpperCase() + text.slice(1); }
/** "Default output — Volume" inside a title: "Default output, volume". */
function lowerSecond(name: string): string { return name.replace(/ — (.)/, (_, c: string) => `, ${c.toLowerCase()}`); }

/** Whatever the backend leaves out of an empty or default field; an empty text or level says something. */
function normalize(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(normalize);
  if (value && typeof value === 'object') {
    return Object.fromEntries(Object.entries(value)
      .filter(([k, v]) => k !== 'target' && v != null && v !== false && (v !== '' || k === 'text' || k === 'level') && v !== 0 && !(Array.isArray(v) && v.length === 0))
      .sort(([x], [y]) => x.localeCompare(y))
      .map(([k, v]) => [k, normalize(v)]));
  }
  return value;
}
