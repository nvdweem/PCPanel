import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { IconName } from '../../ui';
import { PlatformService } from '../../services/platform.service';
import { TemplateContext } from '../../services/template.service';
import { GroupStatusService } from '../commands/group-status.service';
import { ListRow, RowListComponent } from '../commands/row-list.component';
import { ArgFieldComponent } from './arg-field.component';
import { subjectOf } from './describe-value';
import { ValueOptionsService } from './value-options.service';
import { Args, ArgSpec, LEVEL_ROWS, NOTIFICATION_SHOWS, readValue, SHOW_ROWS, ShowRow, valueOf, withoutSigns } from './value-rows';
import { TemplateInputComponent } from './template-editor.component';

const DEFAULT = '.default';
const NOTHING = '.nothing';
const OWN = '.own';

/**
 * What one line of a display, or a ring or meter, shows: a value from the list with what it is of, nothing, the default,
 * or (a line) a text of one's own. A line holds the value as a text, `{{ media.title }}`; a level the expression.
 */
@Component({
  selector: 'pc-show-field',
  standalone: true,
  imports: [RowListComponent, ArgFieldComponent, TemplateInputComponent],
  template: `
    <div class="field" [class.wide]="!args().length && !own()">
      @if (label()) { <span class="lbl">{{ label() }}</span> }
      <pc-row-list variant="field" [ariaLabel]="label() || 'Shows'" [rows]="rows()" [top]="top()" [icon]="icon()" [triggerLabel]="shown()" [tag]="isDefault() ? 'DEFAULT' : ''"
                   (pick)="pick($event)"></pc-row-list>
    </div>
    @if (own()) {
      <div class="field">@if (label()) { <span class="lbl">&nbsp;</span> }
        <pc-template-input [mode]="level() ? 'level' : 'text'" [compact]="true" [live]="true" [placeholder]="level() ? 'A number from 0 to 100' : 'Your text'" [context]="context()" [value]="value()" (valueChange)="write($event)"></pc-template-input></div>
    } @else if (found(); as f) {
      @for (a of args(); track a.id) {
        <pc-arg-field class="field" [label]="a.label" [spec]="a" [specs]="args()" [args]="f.args" [serial]="context()?.serial ?? ''" (pick)="setArg(a, $event)"></pc-arg-field>
      }
    }
  `,
  styles: [`
    :host { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 14px 12px; align-items: start; }
    .field { display: flex; flex-direction: column; gap: 6px; min-width: 0; }
    .wide { grid-column: 1 / -1; }
    .lbl { font-size: 12px; color: var(--text-2); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ShowFieldComponent {
  private readonly names = inject(ValueOptionsService);
  private readonly status = inject(GroupStatusService);
  private readonly platform = inject(PlatformService);

  readonly label = input.required<string>();
  readonly value = input.required<string>();
  /** A number from 0 to 100 rather than a text. */
  readonly level = input(false);
  /** What it shows while nothing is chosen (`unset`); null where that is no choice. */
  readonly fallback = input<{ name: string; description?: string; icon: IconName } | null>(null);
  /** Whether nothing is chosen, so it shows the {@link fallback}. */
  readonly unset = input(false);
  /** Written out, also while it is just one value. */
  readonly forceOwn = input(false);
  /** The value that shows nothing; null where that is no choice. */
  readonly nothing = input<string | null>('');
  /** Whether it is the text of a notification, which can say what the notification says. */
  readonly notification = input(false);
  readonly context = input<TemplateContext | null>(null);
  readonly valueChange = output<string>();
  /** Back to the {@link fallback}. */
  readonly reset = output<void>();

  /** The text is being written: it stays a text of one's own, also while it is just one value. */
  private readonly writing = signal(false);
  private lastWritten: string | null = null;
  private readonly _changedElsewhere = effect(() => {
    const value = this.value();
    untracked(() => { if (this.writing() && value !== this.lastWritten) this.writing.set(false); });
  });

  readonly isDefault = computed(() => this.unset() && !!this.fallback() && !this.writing());
  readonly isNothing = computed(() => !this.isDefault() && this.nothing() !== null && (!this.value() || this.value() === this.nothing()) && !this.writing() && !this.forceOwn());
  readonly found = computed<{ row: ShowRow; args: Args } | null>(() => {
    if (this.writing() || this.forceOwn() || this.isDefault() || this.isNothing()) return null;
    const value = this.value();
    if (this.level()) return readValue(withoutSigns(value), LEVEL_ROWS);
    const bare = withoutSigns(value.replace(/\s*%\s*$/, ''));
    return bare === value ? null : readValue(bare, SHOW_ROWS);
  });
  readonly own = computed(() => !this.isDefault() && !this.isNothing() && !this.found());
  readonly args = computed<ArgSpec[]>(() => this.found()?.row.args ?? []);

  readonly rows = computed<ListRow[]>(() => {
    const mac = this.platform.os() === 'mac';
    return (this.level() ? LEVEL_ROWS : SHOW_ROWS).filter(r => this.status.lists(r.group) && !(r.notOnMac && mac) && (this.notification() || !NOTIFICATION_SHOWS.has(r.key)));
  });
  readonly top = computed<ListRow[]>(() => {
    const fallback = this.fallback();
    const rows: ListRow[] = fallback ? [{ key: DEFAULT, group: '', name: fallback.name, description: fallback.description, icon: fallback.icon, tag: 'DEFAULT' }] : [];
    if (this.nothing() !== null) rows.push({ key: NOTHING, group: '', name: 'Nothing', description: this.level() ? 'It stays dark' : 'An empty line', icon: 'x', words: 'empty off' });
    rows.push({ key: OWN, group: '', name: this.level() ? 'Own value' : 'Own text', description: this.level() ? 'Write or calculate it yourself' : 'Type it, with values in it', icon: 'quote', words: 'type write' });
    return rows;
  });
  readonly icon = computed<IconName | null>(() => this.isDefault() ? this.fallback()!.icon : this.isNothing() ? null : this.found()?.row.icon ?? 'quote');
  readonly shown = computed(() => {
    if (this.isDefault()) return this.fallback()!.name;
    if (this.isNothing()) return 'Nothing';
    const found = this.found();
    if (!found) return this.level() ? 'Own value' : 'Own text';
    if (found.row.args.length) return found.row.name;
    const subject = subjectOf(found.row, found.args, this.names, this.context()?.serial ?? '');
    return found.row.property ? `${subject} — ${found.row.property}` : subject;
  });

  pick(row: ListRow): void {
    this.writing.set(false);
    if (row.key === OWN) {
      this.write(this.value());
    } else if (row.key === DEFAULT) this.reset.emit();
    else if (row.key === NOTHING) this.valueChange.emit(this.nothing()!);
    else this.emit(row as ShowRow, {});
  }

  setArg(spec: ArgSpec, value: string): void {
    const { row, args } = this.found()!;
    const next = { ...args, [spec.id]: value };
    for (const later of row.args.slice(row.args.indexOf(spec) + 1)) delete next[later.id];
    this.emit(row, next);
  }

  /** A line that shows a level says so: "70 %". */
  private emit(row: ShowRow, args: Args): void {
    const expression = valueOf(row, args);
    this.valueChange.emit(this.level() ? expression : `{{ ${expression} }}${row.level ? ' %' : ''}`);
  }

  write(value: string): void {
    this.lastWritten = value;
    this.writing.set(true);
    this.valueChange.emit(value);
  }
}
