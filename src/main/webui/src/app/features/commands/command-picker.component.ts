import { ChangeDetectionStrategy, Component, computed, inject, input, output, signal } from '@angular/core';
import { Commands } from '../../models/generated/backend.types';
import { ActionClipboardService, fitting } from './action-clipboard.service';
import { commandTitle } from './describe-command';
import { CommandDef, CommandKind } from './command-catalog';
import { COMMAND_ROWS, CommandRow } from './command-rows';
import { PlatformService } from '../../services/platform.service';
import { GroupStatusService } from './group-status.service';
import { IntegrationDataService } from './integration-data.service';
import { ListFrame, ListRow, RowListComponent } from './row-list.component';

/** The key of the row that adds the copied actions. */
const PASTE = 'paste';

/** Another slot of the same control, for actions of the other kind: found by searching, added there. */
export interface OtherSlot {
  /** The slot the picker adds to. */
  own: string;
  /** The slot the actions of the other kind go to. */
  name: string;
  glyph: string;
  /** The control, as its page names it. */
  control: string;
}

/**
 * The list of actions behind every "add action" button ({@link COMMAND_ROWS}). Searching also shows, with {@link other},
 * the actions that only fit the control's other slot in a frame, which {@link pickOther} emits. On a control with one kind
 * of slot that frame names what other controls of the device can do ({@link elsewhere}), to look at only. With
 * {@link pasteOn} the first row adds the actions last copied, which {@link paste} emits.
 */
@Component({
  selector: 'pc-command-picker',
  standalone: true,
  imports: [RowListComponent],
  template: `
    <pc-row-list [rows]="rows()" [top]="pasteRow()" [framed]="otherRows()" [frame]="frame()" [triggerLabel]="triggerLabel()" [variant]="variant()"
                 [side]="variant() === 'chip' ? 'end' : 'start'" (opened)="onOpen()" (pick)="onPick($event)" (pickFramed)="pickOther.emit(def($event))"></pc-row-list>
  `,
  styles: [':host { display: block; }'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class CommandPickerComponent {
  private readonly integrations = inject(IntegrationDataService);
  private readonly status = inject(GroupStatusService);
  private readonly platform = inject(PlatformService);
  private readonly clipboard = inject(ActionClipboardService);

  /** Which control slot the picker is choosing for: 'dial' (rotate) or 'button' (press / nested action). */
  readonly kind = input.required<CommandKind>();
  /** Command types to leave out here (a focus override can't target Brightness: it reads the live control position). */
  readonly exclude = input<string[]>([]);
  readonly triggerLabel = input<string>('Add action');
  /** 'subtle': a small dashed button (nested editors); 'chip': a dashed chip at the end of its row, with the list
   *  right-aligned under it (the control page's slots). */
  readonly variant = input<'subtle' | 'chip'>('subtle');
  /** The control's slot for actions of the other kind; without one, searching shows only what fits here. */
  readonly other = input<OtherSlot | null>(null);
  /** Without an {@link other} slot: the device has controls for actions of the other kind, which searching then names. */
  readonly elsewhere = input<boolean>(false);
  /** The device to paste copied actions on; null leaves that row out. */
  readonly pasteOn = input<string | null>(null);
  readonly pick = output<CommandDef>();
  /** The copied actions were picked. */
  readonly paste = output<Commands>();
  /** An action for the {@link other} slot. */
  readonly pickOther = output<CommandDef>();

  /** What was last copied, read whenever the list opens. */
  readonly copied = signal<Commands | null>(null);
  readonly pasteRow = computed<ListRow[]>(() => {
    if (!this.pasteOn()) return [];
    const copied = this.copied();
    const fit = copied ? fitting(copied, this.kind()) : [];
    const description = fit.length ? fit.map(c => commandTitle(c, this.integrations)).join(', ')
      : !copied?.commands.length ? 'Copy an action to add it here'
      : this.kind() === 'dial' ? 'The copied actions work when you press a button' : 'The copied actions work when you turn a knob or move a slider';
    return [{ key: PASTE, group: PASTE, name: 'From clipboard', words: 'paste copied', description, tooltip: description, icon: 'clipboard', unsupported: !fit.length }];
  });

  onPick(row: ListRow): void {
    if (row.key === PASTE) this.paste.emit(this.copied()!);
    else this.pick.emit(this.def(row));
  }

  /** Reads what is on Stream Deck's MCP Deck whenever a list with button actions shows. */
  onOpen(): void {
    const serial = this.pasteOn();
    if (serial) this.clipboard.read(serial).subscribe({ next: c => this.copied.set(c), error: () => this.copied.set(null) });
    if (this.kind() === 'button' || this.other() || this.elsewhere()) this.integrations.refreshStreamDeck();
  }

  def(row: ListRow): CommandDef { return (row as CommandRow).def; }

  /** The rows that fit here, integrations that are switched off left out. */
  readonly rows = computed(() => {
    const excluded = new Set(this.exclude());
    return this.listed(this.kind()).filter(r => !excluded.has(r.def.type));
  });
  /** The rows that fit only the other slot: an action both slots take is among the ones for here. */
  readonly otherRows = computed(() =>
    this.other() || this.elsewhere() ? this.listed(this.kind() === 'button' ? 'dial' : 'button').filter(r => !r.def.kinds.includes(this.kind())) : []);

  readonly frame = computed<ListFrame | null>(() => {
    const o = this.other();
    const dial = this.kind() === 'dial';
    if (o) {
      return {
        title: dial ? `These work when you press ${o.control}, not when you turn it` : `These work when you turn ${o.control}, not when you press it`,
        sub: `They are added to ${o.name}, not to ${o.own}`, label: `Added to ${o.name}`, glyph: o.glyph, add: `Add to ${o.name}`,
      };
    }
    const title = dial ? 'These work when you press a button' : 'These work when you turn a knob or move a slider';
    return { title, label: title, sub: dial ? 'Open a button to add them there' : 'Open a knob or slider to add them there' };
  });

  private listed(kind: CommandKind): (CommandRow & ListRow)[] {
    return COMMAND_ROWS[kind].filter(r => this.status.lists(r.group)).flatMap(r => r.def.type === 'streamdeck.action' ? this.deckRows(r) : r.def.type === 'display.brightness' && this.platform.os() === 'mac' ? [{ ...r, unsupported: true }] : [r]);
  }

  /** The keys on the MCP Deck in place of the one row that presses them; that row itself while there are none. */
  private deckRows(row: CommandRow): CommandRow[] {
    const actions = this.integrations.streamDeckActions();
    if (!actions.length) return [row];
    return actions.map(a => ({
      ...row,
      key: `${row.key}:${a.id}`,
      name: a.name,
      description: a.description || undefined,
      picture: a.picture || undefined,
      tooltip: a.position,
      def: { ...row.def, buildEmpty: () => ({ ...row.def.buildEmpty(), actionId: a.id, actionName: a.name }) },
    }));
  }
}
