import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { IconComponent, IconName, SelectOption } from '../../ui';
import { TemplateContext } from '../../services/template.service';
import { LightTargetComponent } from '../lighting/light-target.component';
import { ShowFieldComponent } from './show-field.component';

/** What a ring or meter shows: a level (an expression), the sound of something (a meter), or neither, the default. */
export interface ShownLevel { level?: string; audioSource?: string; }

const NOTHING = '0';
const VALUE = '\u0000value';
const DARK = '\u0000nothing';

@Component({
  selector: 'pc-shows-level',
  standalone: true,
  imports: [IconComponent, ShowFieldComponent, LightTargetComponent],
  template: `
    <div class="head">
      <span [class]="caps() ? 'micro-label' : 'lbl'">{{ caps() ? 'SHOWS' : meter() ? 'Sound of' : 'Shows' }}</span>
      <button type="button" class="write" [class.on]="own()" title="Write it yourself" aria-label="Write it yourself" [attr.aria-pressed]="own()" (click)="toggleOwn()">
        <pc-icon name="sliders" [size]="14"></pc-icon></button>
    </div>
    @if (meter()) {
      <pc-light-target [label]="caps() ? 'Sound of' : ''" [followLabel]="fallback().name" [followIcon]="fallback().icon" followTag="DEFAULT" [extra]="extra" [value]="source()" (valueChange)="setSource($event)"></pc-light-target>
    }
    @if (!meter() || valued()) {
      <pc-show-field [level]="true" [label]="caps() || meter() ? 'Level' : ''" [value]="value().level ?? ''" [unset]="value().level == null && !writing()" [forceOwn]="writing()"
                     [fallback]="meter() ? null : fallback()" [nothing]="meter() ? null : nothing" [context]="context()" (reset)="set({})" (valueChange)="set({ level: $event })"></pc-show-field>
    }
  `,
  styles: [`
    :host { display: flex; flex-direction: column; gap: 8px; }
    .head { display: flex; align-items: center; justify-content: space-between; min-height: 26px; }
    .micro-label { margin: 0; }
    .lbl { font-size: 12px; color: var(--text-2); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ShowsLevelComponent {
  readonly value = input.required<ShownLevel>();
  readonly meter = input(false);
  readonly caps = input(false);
  /** What it shows while nothing is chosen. */
  readonly fallback = input.required<{ name: string; description?: string; icon: IconName }>();
  readonly context = input<TemplateContext | null>(null);
  readonly valueChange = output<ShownLevel>();

  readonly nothing = NOTHING;
  readonly extra: SelectOption<string>[] = [
    { value: 'defaultOutput', label: 'Default output', glyph: 'volume' }, { value: 'defaultInput', label: 'Default microphone', glyph: 'mic' },
    { value: DARK, label: 'Nothing', glyph: 'x' }, { value: VALUE, label: 'A level', glyph: 'gauge' }];
  readonly writing = signal(false);

  /** A level rather than a sound. */
  readonly valued = computed(() => this.writing() || this.value().level != null && this.value().level !== NOTHING);
  readonly source = computed(() => this.valued() ? VALUE : this.value().level === NOTHING ? DARK : this.value().audioSource ?? '');
  readonly own = computed(() => this.writing());

  toggleOwn(): void {
    this.writing.set(!this.writing());
    if (this.writing() && this.value().level == null) this.set({ level: '' }, true);
  }

  setSource(source: string): void {
    this.writing.set(false);
    if (source === DARK) this.set({ level: NOTHING });
    else if (source === VALUE) this.set({ level: 'panel.target.level' });
    else this.set(source ? { audioSource: source } : {});
  }

  set(value: ShownLevel, keepWriting = this.writing() && value.level != null): void {
    this.writing.set(keepWriting);
    this.valueChange.emit(value);
  }
}
