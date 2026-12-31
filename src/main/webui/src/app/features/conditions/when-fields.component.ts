import { ChangeDetectionStrategy, Component, computed, inject, input, output } from '@angular/core';
import { AppFieldComponent, SelectComponent, SelectOption } from '../../ui';
import { ListGroup, ListRow, RowListComponent } from '../commands/row-list.component';
import { ArgFieldComponent } from './arg-field.component';
import { WEEK } from './describe-value';
import { asItems, ValueOptionsService } from './value-options.service';
import { ArgSpec, Op, SEVERAL, severalOf, WHEN_ROWS, WhenChoice } from './value-rows';

/** What a condition is about, and when it is so: the fields of a condition from the list. */
@Component({
  selector: 'pc-when-fields',
  standalone: true,
  imports: [AppFieldComponent, SelectComponent, RowListComponent, ArgFieldComponent],
  template: `
    @let c = choice();
    <div class="fields">
      @if (allRows().length) {
        <div class="field" [class.wide]="!!c.row.args.length || form().kind === 'time' || form().kind === 'days'">
          <span class="lbl">What</span>
          <pc-row-list variant="field" ariaLabel="What" [rows]="allRows()" [firstGroup]="notificationGroup" [icon]="c.row.icon" [triggerLabel]="whatLabel()" (pick)="pickRow.emit($event)"></pc-row-list>
        </div>
      }
      @for (a of c.row.args; track a.id) {
        <pc-arg-field class="field" [class.wide]="a.many" [label]="a.label" [spec]="a" [specs]="c.row.args" [args]="c.args" [serial]="serial()" (pick)="setArg(a, $event)"></pc-arg-field>
      }
      @switch (form().kind) {
        @case ('state') {
          <div class="field" [class.wide]="several()"><span class="lbl">{{ several() ? 'Running' : 'Is' }}</span>
            <pc-select [block]="true" [options]="states()" [value]="stateKey()" (valueChange)="setState($any($event))"></pc-select></div>
        }
        @case ('oneOf') {
          <div class="field"><span class="lbl">Is</span>
            @if (ofApps()) {
              <pc-app-field [items]="appItems()" [value]="c.value ?? ''" (opened)="refresh()" (valueChange)="patch({ value: $event })"></pc-app-field>
            } @else {
              <pc-select [block]="true" [options]="values()" [value]="c.value ?? ''" [searchable]="values().length > 8" [allowCustom]="$any(form()).custom"
                         placeholder="Choose one" (openChange)="$event && refresh()" (valueChange)="patch({ value: $any($event) })"></pc-select>
            }
          </div>
        }
        @case ('number') {
          <div class="field"><span class="lbl">Is</span>
            <pc-select [block]="true" [options]="numberOps" [value]="c.op ?? '>'" (valueChange)="patch({ op: $any($event) })"></pc-select></div>
          <div class="field"><span class="lbl">Value</span>
            <span class="num"><input class="pc-input mono" type="number" step="any" aria-label="Value" [value]="c.value ?? ''" (change)="setNumber($any($event.target))">
              @if (unit()) { <span class="unit">{{ unit() }}</span> }</span></div>
        }
        @case ('compare') {
          <div class="field"><span class="lbl">Is</span>
            <pc-select [block]="true" [options]="compareOps" [value]="c.op ?? '=='" (valueChange)="setCompare($any($event))"></pc-select></div>
          <div class="field"><span class="lbl">Value</span>
            <input class="pc-input mono" [type]="c.op === '==' ? 'text' : 'number'" step="any" aria-label="Value" [value]="c.value ?? ''"
                   (change)="c.op === '==' ? patch({ value: $any($event.target).value }) : setNumber($any($event.target))"></div>
        }
        @case ('time') {
          <div class="field"><span class="lbl">From</span>
            <input class="pc-input mono" type="time" [value]="times()[0]" (change)="setTime(0, $any($event.target).value)"></div>
          <div class="field"><span class="lbl">Until</span>
            <input class="pc-input mono" type="time" [value]="times()[1]" (change)="setTime(1, $any($event.target).value)"></div>
        }
        @case ('days') {
          <div class="field wide"><span class="lbl">Is</span>
            <span class="days">@for (d of week; track d.value) {
              <button type="button" class="pc-chip day" [class.on]="days().includes(d.value)" [attr.aria-pressed]="days().includes(d.value)" (click)="toggleDay(d.value)">{{ d.label }}</button>
            }</span></div>
        }
      }
    </div>
  `,
  styles: [`
    :host { display: block; }
    .fields { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 14px 12px; }
    .field { display: flex; flex-direction: column; gap: 6px; min-width: 0; }
    .wide { grid-column: 1 / -1; }
    .lbl { font-size: 12px; color: var(--text-2); }
    .pc-input { padding: 10px 13px; border-radius: var(--r-md); background: var(--panel); box-sizing: border-box; }
    .num { display: flex; align-items: center; gap: 8px; }
    .unit { color: var(--text-2); font-size: 13px; }
    .days { display: flex; flex-wrap: wrap; gap: 6px; }
    .day { cursor: pointer; font: inherit; font-size: 12.5px; color: var(--text-2); }
    .day.on { border-color: var(--accent-fg); background: var(--accent-tint); color: var(--accent-text); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class WhenFieldsComponent {
  private readonly names = inject(ValueOptionsService);

  readonly choice = input.required<WhenChoice>();
  readonly serial = input<string>('');
  /** What it can be about; without them only its parts show. */
  readonly allRows = input<ListRow[]>([]);
  readonly pickRow = output<ListRow>();
  readonly choiceChange = output<WhenChoice>();

  readonly form = computed(() => this.choice().row.form);
  readonly numberOps: SelectOption<Op>[] = [{ value: '>', label: 'Higher than' }, { value: '<', label: 'Lower than' }];
  readonly compareOps: SelectOption<Op>[] = [{ value: '==', label: 'Is' }, ...this.numberOps];
  readonly week = WEEK;
  readonly notificationGroup: ListGroup = { id: 'notifications', label: 'Notifications', icon: 'bell' };

  /** The states of what this is about: those of every row of the same subject, each also turned around. */
  private readonly stateRows = computed(() => {
    const { row } = this.choice();
    return row.args.length ? [row] : WHEN_ROWS.filter(r => r.group === row.group && r.subject === row.subject && !r.args.length && r.form.kind === 'state');
  });
  readonly several = computed(() => severalOf(this.choice().row, this.choice().args).length > 1);
  readonly states = computed<SelectOption<string>[]>(() => {
    if (this.several()) {
      const key = `${this.choice().row.key}|${this.choice().state ?? 0}`;
      return [{ value: `${key}||`, label: SEVERAL.all }, { value: `${key}||any`, label: SEVERAL.any }, { value: `${key}|!|`, label: SEVERAL.none }, { value: `${key}|!|any`, label: SEVERAL.notAll }];
    }
    const all = this.stateRows().flatMap(r => r.form.kind === 'state' ? r.form.states.map((s, i) => ({ r, s, i })) : []);
    return [...all.map(({ r, s, i }) => ({ value: `${r.key}|${i}||`, label: s.is })), ...all.map(({ r, s, i }) => ({ value: `${r.key}|${i}|!|`, label: s.not }))];
  });
  readonly stateKey = computed(() => `${this.choice().row.key}|${this.choice().state ?? 0}|${this.choice().not ? '!' : ''}|${this.several() && this.choice().any ? 'any' : ''}`);
  readonly values = computed(() => {
    const { row, args, value } = this.choice();
    const options = this.names.oneOf(row, args, this.serial());
    return !value || options.some(o => o.value === value) ? options : [{ value, label: value }, ...options];
  });
  readonly ofApps = computed(() => {
    const { form } = this.choice().row;
    return form.kind === 'oneOf' && (form.from === 'apps' || form.from === 'players');
  });
  readonly appItems = computed(() => asItems(this.values()));
  readonly unit = computed(() => this.names.unitOf(this.choice()));
  readonly times = computed(() => (this.choice().value ?? '22:00-06:00').split('-'));
  readonly days = computed(() => (this.choice().value ?? '').split(',').filter(Boolean));
  readonly whatLabel = computed(() => {
    const { row } = this.choice();
    if (row.args.length) return row.name;
    if (row.form.kind === 'number' && row.property) return `${row.subject} — ${row.property}`;
    return row.subject || row.name;
  });

  patch(part: Partial<WhenChoice>): void { this.choiceChange.emit({ ...this.choice(), ...part }); }

  setArg(spec: ArgSpec, value: string): void {
    const { row } = this.choice();
    const args = { ...this.choice().args, [spec.id]: value };
    // what was chosen inside another channel or entity is not in this one
    for (const later of row.args.slice(row.args.indexOf(spec) + 1)) delete args[later.id];
    this.patch({ args });
  }

  setState(key: string): void {
    const [row, state, not, any] = key.split('|');
    this.patch({ row: this.stateRows().find(r => r.key === row)!, state: +state, not: not === '!', any: !!any });
  }

  setNumber(input: HTMLInputElement): void {
    const typed = Number(input.value);
    if (input.value.trim() === '' || !Number.isFinite(typed)) input.value = this.choice().value ?? '';
    else this.patch({ value: String(typed) });
  }

  setCompare(op: Op): void {
    const { value } = this.choice();
    this.patch({ op, value: op === '==' || Number.isFinite(Number(value || NaN)) ? value : '50' });
  }

  setTime(at: number, value: string): void {
    if (!value) return;
    const times = [...this.times()];
    times[at] = value;
    this.patch({ value: times.join('-') });
  }

  toggleDay(day: string): void {
    const days = this.days();
    this.patch({ value: WEEK.map(d => d.value).filter(d => d === day ? !days.includes(d) : days.includes(d)).join(',') });
  }

  refresh(): void {
    const { row, args } = this.choice();
    if (row.form.kind === 'oneOf') this.names.refresh(row.form.from, args, row.args, this.serial());
  }
}
