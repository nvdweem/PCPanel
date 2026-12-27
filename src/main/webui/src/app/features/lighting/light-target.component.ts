import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, untracked } from '@angular/core';
import { IconName, SelectComponent, SelectOption } from '../../ui';
import { SettingsService } from '../../services/settings.service';
import { IntegrationDataService } from '../commands/integration-data.service';

/** The value format the backend reads: '' follows the control, a device name, `app:<exe>`, a Voicemeeter strip/bus
 *  as `VoiceMeeter: Input|Output <n>, Mute`, or a state of a Stream Deck action as `StreamDeck: <id>, <n>` (n 1-based). */
export const APP_TARGET_PREFIX = 'app:';
const STREAM_DECK_PREFIX = 'StreamDeck: ';

const VM_MUTE_PARAM = /^(Strip|Bus)\[(\d+)]\.Mute$/i;

/** The mute target of a Voicemeeter strip or bus, from its `Strip[0].Mute`-style parameter. */
export function voicemeeterMuteTarget(param: string): string | null {
  const m = VM_MUTE_PARAM.exec(param);
  return m ? `VoiceMeeter: ${m[1].toLowerCase() === 'bus' ? 'Output' : 'Input'} ${+m[2] + 1}, Mute` : null;
}

/**
 * Picks what a light reacts to: the control's own target, an audio device (by name) or an app. Shared by the
 * muted color ("follows") and the audio-level light ("level of"), so both offer the same choices. With
 * `[states]` it also lists Voicemeeter's strips and buses, whose own Mute button is then followed, and the states of
 * the actions on Stream Deck's MCP Deck.
 */
@Component({
  selector: 'pc-light-target',
  standalone: true,
  imports: [SelectComponent],
  template: `
    <div class="lt">
      @if (label()) { <span class="lt-lbl">{{ label() }}</span> }
      <pc-select [options]="options()" [value]="value() ?? ''" [block]="true" [searchable]="true" [allowCustom]="true"
                 (valueChange)="valueChange.emit($any($event) ?? '')"></pc-select>
    </div>
  `,
  styles: [`
    .lt { display: flex; flex-direction: column; gap: 5px; }
    .lt-lbl { font-size: 11.5px; color: var(--text-2); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class LightTargetComponent {
  private readonly data = inject(IntegrationDataService);
  private readonly settings = inject(SettingsService);

  readonly label = input<string>('Follows');
  /** Caption of the "follow this control" choice. */
  readonly followLabel = input<string>('This control');
  /** Shown after that choice, such as DEFAULT. */
  readonly followTag = input<string>('');
  readonly followIcon = input<IconName | undefined>(undefined);
  readonly value = input<string | null | undefined>('');
  /** Also offer what is only on or off: Voicemeeter's strips and buses, and Stream Deck actions (for the muted color). */
  readonly states = input(false);
  /** Choices listed after the "follow this control" one, such as a meter's "A value". */
  readonly extra = input<SelectOption<string>[]>([]);
  readonly valueChange = output<string>();

  readonly options = computed<SelectOption<string>[]>(() => [
    { value: '', label: this.followLabel(), tag: this.followTag() || undefined, glyph: this.followIcon() },
    ...this.extra(),
    ...this.data.deviceItems().map(d => ({ value: d.label, label: d.label + (d.sub ? ` (${d.sub.toLowerCase()})` : '') })),
    ...this.data.processItems().map(p => ({ value: APP_TARGET_PREFIX + p.key, label: p.label + ' (app)' })),
    ...(this.states() ? [...this.voicemeeterItems(), ...this.streamDeckItems()] : []),
  ]);

  private readonly streamDeckOn = computed(() => this.states() && !!this.settings.current()?.streamDeckEnabled);
  private readonly _streamDeck = effect(() => {
    if (this.streamDeckOn()) untracked(() => this.data.refreshStreamDeck());
  });

  /** Each state of the actions that have several, then the chosen one while its action is not on the deck. */
  private streamDeckItems(): SelectOption<string>[] {
    const items = !this.streamDeckOn() ? [] : this.data.streamDeckActions().flatMap(a => a.states.map((state, i) =>
      ({ value: `${STREAM_DECK_PREFIX}${a.id}, ${i + 1}`, label: `Stream Deck ${a.name}: ${state}`, hint: i === a.state ? 'now' : undefined, icon: a.picture })));
    const chosen = this.value() ?? '';
    return !chosen.startsWith(STREAM_DECK_PREFIX) || items.some(i => i.value === chosen) ? items
      : [...items, { value: chosen, label: `Stream Deck action: State ${chosen.slice(chosen.lastIndexOf(' ') + 1)}` }];
  }

  private voicemeeterItems(): SelectOption<string>[] {
    return (this.data.vmAdvancedButtons.value() ?? []).flatMap(group => {
      const target = group.params.map(voicemeeterMuteTarget).find(t => !!t);
      return target ? [{ value: target, label: `Voicemeeter ${group.name}` }] : [];
    });
  }
}
