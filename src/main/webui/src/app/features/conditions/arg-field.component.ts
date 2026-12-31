import { ChangeDetectionStrategy, Component, computed, DestroyRef, effect, inject, input, output, untracked } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { AppFieldComponent, IconComponent, SelectComponent } from '../../ui';
import { AppChipsComponent } from '../commands/app-chips.component';
import { ControlPointerService } from './control-pointer.service';
import { Args, ArgSpec, severalOf } from './value-rows';
import { asItems, ValueOptionsService } from './value-options.service';

/** One part of a condition or value to choose: the app, the channel, the sensor; a control is chosen by pointing at it. */
@Component({
  selector: 'pc-arg-field',
  standalone: true,
  imports: [NgTemplateOutlet, AppFieldComponent, SelectComponent, IconComponent, AppChipsComponent],
  template: `
    @if (label()) { <span class="lbl">{{ label() }}</span> }
    @switch (spec().from) {
      @case ('controls') {
        <button type="button" class="point" [class.on]="pointing()" (click)="point()" (keydown.escape)="stop()">
          @if (pointing()) {
            <span class="text ask">Click a control on the device, or move it</span>
          } @else {
            <span class="text" [class.ask]="!args()[spec().id]">{{ chosen() || 'Point at a control' }}</span>
            <pc-icon name="pointer" [size]="14"></pc-icon>
          }
        </button>
      }
      @case ('topic') {
        <input class="pc-input mono" type="text" placeholder="home/desk/temperature" spellcheck="false" [value]="args()[spec().id] ?? ''" (change)="pick.emit($any($event.target).value.trim())">
      }
      @case ('apps') {
        @if (spec().many) {
          <pc-app-chips [value]="chosenMany()" [items]="appItems()" (valueChange)="pick.emit($event.join('\n'))"></pc-app-chips>
        } @else {
          <pc-app-field [items]="oneAppItems()" [value]="args()[spec().id] ?? ''" [placeholder]="'Choose ' + noun()" (opened)="refresh()" (valueChange)="pick.emit($event)"></pc-app-field>
        }
      }
      @default { <ng-container [ngTemplateOutlet]="list"></ng-container> }
    }
    <ng-template #list>
        <pc-select [block]="true" [options]="options()" [value]="args()[spec().id] ?? ''" [searchable]="true"
                   [placeholder]="'Choose ' + noun()" (openChange)="$event && refresh()" (valueChange)="pick.emit($any($event))"></pc-select>
    </ng-template>
  `,
  styles: [`
    :host { display: flex; flex-direction: column; gap: 6px; min-width: 0; }
    .lbl { font-size: 12px; color: var(--text-2); }
    .pc-input { padding: 10px 13px; border-radius: var(--r-md); background: var(--panel); }
    .point {
      display: flex; align-items: center; gap: 9px; width: 100%; box-sizing: border-box; min-height: 38px; padding: 8px 13px; text-align: left; cursor: pointer;
      background: var(--panel); border: 1px solid var(--raised-line); border-radius: var(--r-md); color: var(--text-1); font: inherit; font-size: 13px;
    }
    .point:hover { border-color: var(--line-2); }
    .point.on, .point:focus-visible { border-color: var(--accent-fg); outline: none; }
    .point pc-icon { color: var(--text-2); }
    .text { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .ask { color: var(--text-2); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ArgFieldComponent {
  private readonly names = inject(ValueOptionsService);
  private readonly pointer = inject(ControlPointerService);

  readonly spec = input.required<ArgSpec>();
  readonly specs = input.required<ArgSpec[]>();
  readonly args = input.required<Args>();
  readonly serial = input<string>('');
  readonly label = input<string>('');
  readonly pick = output<string>();

  readonly noun = computed(() => /^which$/i.test(this.spec().label) ? 'one' : (/^[aeiou]/i.test(this.spec().label) ? 'an ' : 'a ') + this.spec().label.toLowerCase());
  readonly options = computed(() => this.names.argOptions(this.spec(), this.args(), this.specs(), this.serial()));
  readonly oneAppItems = computed(() => asItems(this.options()));
  readonly chosenMany = computed(() => severalOf({ args: this.specs() }, this.args()));
  readonly appItems = computed(() => this.names.appItems());
  readonly chosen = computed(() => this.names.argLabel(this.spec(), this.args(), this.specs(), this.serial()));
  readonly pointing = computed(() => this.pointer.isOwner(this));

  constructor() {
    inject(DestroyRef).onDestroy(() => this.stop());
    // a control still to be chosen is asked for at once
    effect(() => {
      if (this.spec().from === 'controls' && !this.args()[this.spec().id]) untracked(() => this.point());
    });
  }

  refresh(): void { this.names.refresh(this.spec(), this.args(), this.specs(), this.serial()); }
  stop(): void { this.pointer.stop(this); }

  point(): void {
    this.pointer.start(this.serial(), this, index => {
      const id = this.names.controls(this.serial()).find(c => c.index === index)?.id;
      if (id) this.pick.emit(id);
    });
  }
}
