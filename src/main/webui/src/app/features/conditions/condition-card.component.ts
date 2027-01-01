import { ChangeDetectionStrategy, Component, computed, inject, input, linkedSignal, output, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { OverlayModule } from '@angular/cdk/overlay';
import { AlertEffect, NotificationAlert } from '../../models/generated/backend.types';
import { AppFieldComponent, AppPickerComponent, ColorPickerComponent, IconComponent, PickerItem, SegmentedComponent, SegmentOption, SelectComponent, SelectOption, SliderComponent } from '../../ui';
import { TemplateContext } from '../../services/template.service';
import { IntegrationDataService } from '../commands/integration-data.service';
import { ListGroup, ListRow, RowListComponent } from '../commands/row-list.component';
import { LightTargetComponent } from '../lighting/light-target.component';
import { ShowsFaceComponent } from './shows-face.component';
import { ShowsLevelComponent } from './shows-level.component';
import { ShowsTextComponent } from './shows-text.component';
import { conditionOf, readable, readCondition, WHEN_ROWS, WhenChoice, WhenRow } from './value-rows';
import { WhenFieldsComponent } from './when-fields.component';
import { TemplateInputComponent } from './template-editor.component';

/** What the control shows its conditions with. */
export type ConditionKind = 'color' | 'onoff' | 'display' | 'level' | 'meter';

export const NOTIFICATION_GROUP: ListGroup = { id: 'notifications', label: 'Notifications', icon: 'bell' };
const OWN_ROW = WHEN_ROWS.find(r => r.form.kind === 'own' && !r.trigger)!;

/** The time per blink or pulse in effect, as the backend reads it. */
function periodOf(alert: NotificationAlert): number { return alert.periodMs ?? (alert.effect == null && alert.blink ? 1000 : 1200); }
export function effectOf(alert: NotificationAlert, kind: ConditionKind): AlertEffect {
  const effect = alert.effect ?? (alert.blink ? 'BLINK' : 'STEADY');
  return kind === 'onoff' && effect === 'PULSE' ? 'BLINK' : effect;
}

/** An open condition or notification: when it is so, and what the control shows then. */
@Component({
  selector: 'pc-condition-card',
  standalone: true,
  imports: [
    OverlayModule, IconComponent, SelectComponent, SegmentedComponent, ColorPickerComponent, SliderComponent, AppFieldComponent, AppPickerComponent, TemplateInputComponent,
    RowListComponent, WhenFieldsComponent, ShowsTextComponent, ShowsLevelComponent, ShowsFaceComponent, LightTargetComponent,
  ],
  templateUrl: './condition-card.component.html',
  styleUrl: './condition-card.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ConditionCardComponent {
  private readonly http = inject(HttpClient);
  private readonly integrations = inject(IntegrationDataService);

  readonly alert = input.required<NotificationAlert>();
  readonly kind = input.required<ConditionKind>();
  /** A button of a virtual device: what is on it can change too. */
  readonly face = input(false);
  readonly serial = input.required<string>();
  readonly controlIndex = input(0);
  readonly lines = input(1);
  /** Everything the list of conditions holds here. */
  readonly rows = input.required<ListRow[]>();
  /** What the control controls, for a line that follows whether that is muted. */
  readonly mutedLabel = input('What this control controls');
  readonly mutedState = input('muted');
  readonly startWriting = input(false);
  /** Not saved yet, so there is nothing to preview. */
  readonly saving = input(false);
  readonly change = output<Partial<NotificationAlert>>();
  readonly pickWhat = output<WhenRow>();
  readonly preview = output<void>();

  readonly notificationGroup = NOTIFICATION_GROUP;
  readonly notification = computed(() => this.alert().trigger !== 'CONDITION' && this.alert().trigger !== 'MUTED');
  readonly triggerRow = computed(() => WHEN_ROWS.find(r => r.trigger === this.alert().trigger));

  // ── when ──────────────────────────────────────────────────────────────────
  readonly writing = linkedSignal(() => this.startWriting());
  readonly condition = computed(() => this.alert().condition ?? '');
  readonly written = computed(() => readable(this.condition()));
  /** The condition as the list has it; null for one the list can't show. */
  readonly choice = computed<WhenChoice | null>(() => this.condition().trim() ? readCondition(this.condition()) : { row: OWN_ROW, args: {} });
  readonly asText = computed(() => this.writing() || !this.choice());

  setChoice(c: WhenChoice): void {
    if (c.row.form.kind === 'own') this.writing.set(true);
    else this.change.emit({ condition: conditionOf(c) });
  }

  toggleWriting(): void {
    const writing = !this.asText();
    this.writing.set(writing);
    // what marks a condition as unfinished is not part of the text
    if (writing && this.written() !== this.condition()) this.change.emit({ condition: this.written() });
  }

  onWhat(row: ListRow): void { this.pickWhat.emit(row as WhenRow); }

  readonly appOptions = computed<PickerItem[]>(() => {
    const alert = this.alert();
    const apps = [...this.integrations.knownApps()];
    if (alert.app && !apps.some(a => a.key.toLowerCase() === alert.app!.toLowerCase())) apps.unshift({ key: alert.app, label: alert.app });
    return alert.trigger === 'NOTIFICATION' || alert.trigger === 'TASKBAR_FLASH' ? apps : [{ key: '', label: 'Any app' }, ...apps];
  });
  readonly processItems = this.integrations.knownApps;
  refreshProcesses(): void { this.integrations.refreshKnownApps(); }
  readonly exceptOpen = signal(false);
  removeExcept(app: string): void { this.change.emit({ exceptApps: (this.alert().exceptApps ?? []).filter(a => a !== app) }); }

  /** Notification senders the app has seen. */
  private readonly sources = signal<string[]>([]);
  refreshSources(): void {
    this.http.get<string[]>('/api/alerts/notification-sources').subscribe({ next: s => this.sources.set(s ?? []), error: () => {} });
  }
  readonly sourceOptions = computed<SelectOption<string>[]>(() => {
    const chosen = this.alert().source;
    const sources = [...this.sources()];
    if (chosen && !sources.some(s => s.toLowerCase() === chosen.toLowerCase())) sources.unshift(chosen);
    return [{ value: '', label: 'From the app name' }, ...sources.map(s => ({ value: s, label: s }))];
  });

  // ── shows ─────────────────────────────────────────────────────────────────
  readonly effect = computed(() => effectOf(this.alert(), this.kind()));
  readonly lightOptions = computed<SelectOption<AlertEffect>[]>(() => this.kind() === 'color'
    ? [{ value: 'STEADY', label: 'On' }, { value: 'BLINK', label: 'Blinks' }, { value: 'PULSE', label: 'Pulses' }]
    : [{ value: 'STEADY', label: 'On', light: 'on' }, { value: 'BLINK', label: 'Blinks', light: 'blink' }, { value: 'OFF', label: 'Off', light: 'off' }]);
  readonly secondOptions: SegmentOption<boolean>[] = [{ value: false, label: 'Off' }, { value: true, label: 'Color' }];
  readonly brightnessOptions: SegmentOption<boolean>[] = [{ value: false, label: 'As the panel' }, { value: true, label: 'Own' }];
  readonly period = computed(() => periodOf(this.alert()));
  readonly context = computed<TemplateContext>(() => ({
    serial: this.serial(), control: this.controlIndex(), slot: this.notification() ? `notification:${this.alert().trigger}:${this.alert().id ?? ''}` : 'display',
  }));
  readonly faceContext = computed<TemplateContext>(() => ({ ...this.context(), slot: this.notification() ? this.context().slot : 'press' }));
  readonly conditionContext = computed<TemplateContext>(() => ({ serial: this.serial(), control: this.controlIndex(), slot: 'condition' }));
  readonly levelContext = computed<TemplateContext>(() => ({ serial: this.serial(), control: this.controlIndex(), slot: 'rotate' }));
  readonly textFallback = computed(() => this.notification() ? { name: 'Notification app', description: 'Who it comes from', icon: 'bell' as const, text: '{{ notification.app }}' }
    : { name: 'As otherwise', description: 'What the display shows otherwise', icon: 'letters' as const });
  readonly levelFallback = { name: 'As otherwise', description: 'What it shows otherwise', icon: 'gauge' as const };

  /** `blink` follows the effect so an older version still blinks, and the time in effect is kept. */
  setEffect(effect: AlertEffect): void { this.change.emit({ effect, blink: effect === 'BLINK', periodMs: this.period() }); }

  setPeriod(input: HTMLInputElement): void {
    const previous = this.period();
    const typed = input.value.trim() === '' ? NaN : Number(input.value);
    const periodMs = Number.isFinite(typed) ? Math.min(10000, Math.max(200, Math.round(typed))) : previous;
    input.value = String(periodMs);
    if (periodMs !== previous) this.change.emit({ periodMs });
  }

  setStopAfter(input: HTMLInputElement): void {
    const typed = Math.round(Number(input.value));
    const seconds = Number.isFinite(typed) && typed > 0 ? typed : 0;
    input.value = seconds ? String(seconds) : '';
    this.change.emit({ stopAfterSeconds: seconds });
  }
}
