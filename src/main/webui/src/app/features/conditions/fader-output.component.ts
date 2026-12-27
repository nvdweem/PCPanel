import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { OutputDefaultDto, OutputSetting } from '../../models/generated/backend.types';
import { SelectComponent, SelectOption, ToggleComponent } from '../../ui';
import { levelDefault } from './level-default';

/** What a motor fader moves with, and whether it goes to 0 while that is muted. */
@Component({
  selector: 'pc-fader-output',
  standalone: true,
  imports: [SelectComponent, ToggleComponent],
  template: `
    <div class="field">
      <span class="lbl">Moves with</span>
      <pc-select [block]="true" [options]="options()" [value]="setting().level === 'none' ? 'none' : ''" (valueChange)="settingChange.emit({ level: $event === 'none' ? 'none' : undefined })"></pc-select>
    </div>
    <div class="row">
      <span class="lbl">Go to 0 while {{ name() || 'what it controls' }} is muted</span>
      <pc-toggle [value]="!!setting().zeroWhenMuted" [disabled]="setting().level === 'none'" title="Go to 0 while muted" (valueChange)="settingChange.emit({ zeroWhenMuted: $event || undefined })"></pc-toggle>
    </div>
  `,
  styles: [`
    :host { display: flex; flex-direction: column; gap: 14px; border: 1px solid var(--line); border-radius: var(--r-lg); padding: 16px 18px; }
    .field { display: flex; flex-direction: column; gap: 7px; }
    .lbl { font-size: 12.5px; color: var(--text-2); }
    .row { display: flex; align-items: center; justify-content: space-between; min-height: 28px; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class FaderOutputComponent {
  readonly setting = input.required<OutputSetting>();
  readonly outputDefault = input<OutputDefaultDto | undefined>();
  /** What its action controls. */
  readonly name = input('');
  readonly settingChange = output<Partial<OutputSetting>>();

  readonly options = computed<SelectOption<string>[]>(() => {
    const own = levelDefault(this.outputDefault(), this.name());
    return [{ value: '', label: own.name, glyph: own.icon, tag: 'DEFAULT' }, { value: 'none', label: 'Nothing' }];
  });
}
