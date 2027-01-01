import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { SelectComponent, SelectOption } from '../../ui';
import { TemplateContext } from '../../services/template.service';
import { TEMPLATE_ICONS } from '../template-builder/template-icons';
import { TemplateInputComponent } from './template-editor.component';

/** What is on a button of a virtual device: an icon, else a text, else what it has otherwise. */
export interface ShownFace { icon?: string; text?: string; }

const TEXT = ':text';

/** Chooses what is on a button: one of the icons, or a text that can hold live values. */
@Component({
  selector: 'pc-shows-face',
  standalone: true,
  imports: [SelectComponent, TemplateInputComponent],
  template: `
    <span class="lbl">{{ label() }}</span>
    <pc-select [block]="true" [options]="options()" [value]="choice()" (valueChange)="choose($any($event))"></pc-select>
    @if (choice() === textChoice) {
      <pc-template-input mode="text" [live]="true" placeholder="Text on the button" [context]="context()" [value]="value().text ?? ''" (valueChange)="setText($event)"></pc-template-input>
    }
  `,
  styles: [`
    :host { display: flex; flex-direction: column; gap: 6px; min-width: 0; }
    .lbl { font-size: 12px; color: var(--text-2); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ShowsFaceComponent {
  readonly label = input('On the button');
  /** What it is without a choice: "As in the template". */
  readonly fallback = input.required<string>();
  readonly value = input.required<ShownFace>();
  readonly context = input<TemplateContext | null>(null);
  readonly valueChange = output<ShownFace>();

  readonly textChoice = TEXT;
  /** The control Text was chosen for; until something is typed there is nothing to save. */
  private readonly writing = signal<string | null>(null);
  private readonly control = computed(() => `${this.context()?.serial}|${this.context()?.control}`);
  readonly choice = computed(() => this.value().icon || (this.value().text?.trim() || this.writing() === this.control() ? TEXT : ''));
  readonly options = computed<SelectOption<string>[]>(() => [
    { value: '', label: this.fallback(), tag: 'DEFAULT' },
    { value: TEXT, label: 'Text', glyph: 'letters' },
    ...TEMPLATE_ICONS.map(([value, label]) => ({ value, label, glyph: value })),
  ]);

  choose(choice: string): void {
    this.writing.set(choice === TEXT ? this.control() : null);
    this.valueChange.emit(choice === TEXT || !choice ? {} : { icon: choice });
  }

  setText(text: string): void {
    this.writing.set(this.control());
    this.valueChange.emit({ text: text.trim() ? text : undefined });
  }
}

/** A button's icon by its name, for a title. */
export function iconLabel(icon: string): string {
  return TEMPLATE_ICONS.find(([name]) => name === icon)?.[1] ?? icon;
}
