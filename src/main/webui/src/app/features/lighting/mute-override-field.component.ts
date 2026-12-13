import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { ColorPickerComponent, ToggleComponent } from '../../ui';
import { LightTargetComponent } from './light-target.component';

/** Off is its own state: only a blank/absent color means off, so black (#000000) is a usable mute color. */
const isOff = (c: string | undefined): boolean => !c || !c.trim();

/**
 * The per-control "change color when muted" editor — an explicit on/off toggle plus a color picker
 * shown only when enabled. This is the single source of truth for mute-override editing, used by both
 * the per-control rail editor and the full lighting page, so the two can never diverge.
 *
 * Enabled/disabled is a separate state from the color: a blank color means off, while any explicit
 * color — including black — is honored. Enabling defaults to red rather than a confusing black swatch.
 * Binds via `[color]` / `(colorChange)`, and what it follows via `[target]` / `(targetChange)`.
 */
@Component({
  selector: 'pc-mute-override-field',
  standalone: true,
  imports: [ColorPickerComponent, ToggleComponent, LightTargetComponent],
  template: `
    <div class="mute-row">
      <span class="mute-lbl">Change color when muted</span>
      <pc-toggle [value]="on()" (valueChange)="setEnabled($event)"></pc-toggle>
    </div>
    @if (on()) {
      <pc-color-picker label="Muted color" [value]="color() || '#FF0000'" (valueChange)="colorChange.emit($event)"></pc-color-picker>
      <pc-light-target label="Muted when this is muted" followLabel="What this control controls" [voicemeeter]="true"
                       [value]="target()" (valueChange)="targetChange.emit($event)"></pc-light-target>
    }
  `,
  styles: [`
    :host { display: flex; flex-direction: column; gap: 8px; }
    .mute-row { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
    .mute-lbl { font-size: 11.5px; color: var(--text-2); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class MuteOverrideFieldComponent {
  /** Current muted color (blank/black = off). */
  readonly color = input<string>();
  /** Emits the new muted color: a hex when enabled, '' when disabled. */
  readonly colorChange = output<string>();
  /** What the muted color follows ('' = what this control controls). */
  readonly target = input<string | null>();
  readonly targetChange = output<string>();

  readonly on = computed(() => !isOff(this.color()));

  /** Enabling keeps an existing color (incl. black) or defaults to red; disabling clears the color. */
  setEnabled(enabled: boolean): void {
    const cur = this.color();
    this.colorChange.emit(enabled ? (isOff(cur) ? '#FF0000' : cur!) : '');
  }
}
