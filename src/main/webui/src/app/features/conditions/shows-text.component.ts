import { ChangeDetectionStrategy, Component, computed, inject, input, output, signal } from '@angular/core';
import { IconComponent, IconName } from '../../ui';
import { TemplateContext } from '../../services/template.service';
import { ShowFieldComponent } from './show-field.component';
import { runsOverLines } from './value-rows';
import { TemplateInputComponent } from './template-editor.component';

/** Shows nothing on the first line, where an empty text means the default. */
const BLANK = "{{ '' }}";

/** What a display shows by itself; `text` is how one would write it, to go on from. */
export interface TextFallback { name: string; description?: string; icon: IconName; text?: string; }

/** What a display shows: a choice per line, or written out as one text. */
@Component({
  selector: 'pc-shows-text',
  standalone: true,
  imports: [IconComponent, ShowFieldComponent, TemplateInputComponent],
  template: `
    <div class="head">
      <span [class]="caps() ? 'micro-label' : 'lbl'">{{ title() }}</span>
      <button type="button" class="write" [class.on]="written()" [attr.aria-pressed]="written()" [disabled]="uncuttable()"
              [attr.title]="uncuttable() ? 'An {' + '{#if}} runs over more than one line' : 'Write it yourself'" aria-label="Write it yourself" (click)="writing.set(!writing())">
        <pc-icon name="quote" [size]="14"></pc-icon></button>
    </div>
    @if (written()) {
      <pc-template-input mode="text" [lines]="lines()" [live]="true" [placeholder]="fallback()?.name ?? ''" [context]="context()" [value]="unset() ? fallback()?.text ?? '' : text() ?? ''"
                         (valueChange)="emit($event)"></pc-template-input>
    } @else {
      <div class="lines" [class.side]="side() && lines() > 1">
        @for (line of parts(); track $index) {
          <pc-show-field [label]="lines() > 1 ? 'Line ' + ($index + 1) : 'Shows'" [value]="line" [notification]="notification()" [context]="context()"
                         [unset]="unset() && ($index === 0 || everyLine())" [fallback]="$index === 0 || everyLine() ? fallback() : null"
                         [nothing]="$index === 0 && emptyIsDefault() ? blank : ''" (reset)="reset($index)" (valueChange)="setLine($index, $event)"></pc-show-field>
        }
      </div>
    }
  `,
  styles: [`
    :host { display: flex; flex-direction: column; gap: 10px; }
    .head { display: flex; align-items: center; justify-content: space-between; min-height: 26px; }
    .micro-label { margin: 0; }
    .lbl { font-size: 12px; color: var(--text-2); }
    .lines { display: flex; flex-direction: column; gap: 14px; }
    .lines.side { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 14px 12px; align-items: start; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ShowsTextComponent {
  readonly title = input('Text');
  readonly caps = input(false);
  /** The lines next to each other. */
  readonly side = input(false);
  /** The text, a line per line; without one it shows the {@link fallback}. */
  readonly text = input<string | null | undefined>();
  readonly lines = input(1);
  readonly fallback = input<TextFallback | null>(null);
  /** The fallback is a text of every line rather than of the first one. */
  readonly everyLine = input(false);
  /** An empty text is the default, so a display that shows nothing needs saying so. */
  readonly emptyIsDefault = input(false);
  readonly notification = input(false);
  readonly context = input<TemplateContext | null>(null);
  readonly textChange = output<string | undefined>();

  readonly blank = BLANK;
  readonly writing = signal(false);
  readonly unset = computed(() => this.text() == null || this.emptyIsDefault() && !this.text()!.trim());
  readonly uncuttable = computed(() => runsOverLines(this.text() ?? '') || (this.text() ?? '').split('\n').length > this.lines());
  readonly written = computed(() => this.writing() || this.uncuttable());
  readonly parts = computed(() => {
    const parts = (this.text() ?? '').split('\n');
    return Array.from({ length: this.lines() }, (_, i) => parts[i] ?? '');
  });

  setLine(index: number, value: string): void {
    const lines = [...this.parts()];
    lines[index] = value.replace(/\n/g, ' '); // a line break in a line would push the lines below it down
    this.emit(lines.join('\n'));
  }

  /** The first line's default goes with the others as they are; a text of only that is no text. */
  reset(index: number): void {
    if (this.everyLine()) this.textChange.emit(undefined);
    else this.setLine(index, '');
  }

  emit(text: string): void {
    const trimmed = text.replace(/\n+$/, '');
    this.textChange.emit(this.emptyIsDefault() && !trimmed.trim() ? undefined : trimmed);
  }
}
