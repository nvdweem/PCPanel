import { HttpClient, httpResource } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, DestroyRef, inject, input, output, signal } from '@angular/core';
import { Command, Commands, GlobalShortcut, ShortcutsDto } from '../../models/generated/backend.types';
import { DeviceStateService } from '../../services/device-state.service';
import { IntegrationDataService } from '../commands/integration-data.service';
import { safeResource } from '../../services/safe-resource';
import { TemplateContext } from '../../services/template.service';
import { IconComponent, IconName, KeyRecorderComponent, SelectComponent, SelectOption, ToastService } from '../../ui';
import { parseCombo } from '../../ui/key-recorder/key-combo';
import { COMMAND_BY_TYPE, CommandDef } from '../commands/command-catalog';
import { CommandFieldsComponent } from '../commands/command-fields.component';
import { CommandPickerComponent } from '../commands/command-picker.component';
import { commandTitle } from '../commands/describe-command';
import { commandIcon } from '../commands/command-rows';

const REFRESH_MS = 1500;

type Slot = 'pressed' | 'released';

/** Settings → Keyboard shortcuts: key combinations that run actions whichever program is in front. The page saves them. */
@Component({
  selector: 'app-shortcut-settings',
  imports: [IconComponent, KeyRecorderComponent, SelectComponent, CommandFieldsComponent, CommandPickerComponent],
  template: `
    @if (states.value()?.unavailable; as reason) { <p class="note">{{ reason }}</p> }
    @if (toAllow(); as desktop) {
      <div class="pc-card pad allow">
        <span>{{ desktop }} asks you before these shortcuts work.</span>
        <button class="pc-btn" (click)="allow()">Allow in {{ desktop }}</button>
      </div>
    }
    @for (shortcut of shortcuts(); track shortcut.id; let i = $index) {
      <div class="pc-card pad rule" data-picker-room>
        <div class="head">
          <span class="no">{{ i + 1 }}</span>
          <span class="title">Shortcut</span>
          <button class="del" title="Remove shortcut" aria-label="Remove shortcut" (click)="remove(shortcut.id)"><pc-icon name="trash" [size]="14"></pc-icon></button>
        </div>
        <pc-key-recorder [shortcut]="true" [value]="shortcut.keys ?? ''" (valueChange)="patch(shortcut.id, { keys: $event })"
                         (recordingChange)="recording($event)"></pc-key-recorder>
        @if (status(shortcut); as text) { <div class="status" [class.bad]="text.bad">{{ text.text }}</div> }

        @for (slot of slots; track slot.id) {
          <div class="block">
            <div class="label">{{ slot.label }}</div>
            @for (command of commands(shortcut, slot.id); track $index; let c = $index) {
              @let key = shortcut.id + slot.id + c;
              <div class="action" [class.expanded]="expanded() === key">
                <div class="a-head" (click)="expanded.set(expanded() === key ? null : key)">
                  <pc-icon class="a-icon" [name]="icon(command)" [size]="13"></pc-icon>
                  <span class="a-name">{{ title(command) }}</span>
                  <pc-icon class="a-chev" [name]="expanded() === key ? 'chevron-up' : 'chevron-down'" [size]="13"></pc-icon>
                  <button class="del" title="Remove" aria-label="Remove this action" (click)="$event.stopPropagation(); removeCommand(shortcut, slot.id, c)"><pc-icon name="trash" [size]="12"></pc-icon></button>
                </div>
                @if (expanded() === key && def(command); as d) {
                  <div class="a-body">
                    <pc-command-fields [def]="d" [command]="$any(command)" (commandChange)="setCommand(shortcut, slot.id, c, $event)"
                                       slotKind="button" [profiles]="profiles(shortcut)" [templateContext]="context(shortcut, slot.id)"></pc-command-fields>
                  </div>
                }
              </div>
            }
            <pc-command-picker kind="button" triggerLabel="Add action" variant="subtle" (pick)="addCommand(shortcut, slot.id, $event)"></pc-command-picker>
          </div>
        }

        <div class="block">
          <div class="label">For device</div>
          <pc-select [block]="true" [options]="deviceOptions()" [value]="shortcut.device ?? ''" (valueChange)="patch(shortcut.id, { device: $event })"></pc-select>
          <div class="sub">Counts for actions about a device, such as switching its profile.</div>
        </div>
      </div>
    } @empty {
      <div class="pc-card pad sub">No shortcuts yet.</div>
    }
    <button class="pc-btn ghost" (click)="add()"><pc-icon name="plus" [size]="14"></pc-icon> Add shortcut</button>
  `,
  styles: [`
    :host { display: flex; flex-direction: column; align-items: stretch; gap: 14px; }
    :host > .pc-btn { align-self: flex-start; }
    .note { margin: 0; font-size: 13px; color: var(--warn-text, var(--text-2)); }
    .allow { display: flex; align-items: center; justify-content: space-between; gap: 12px; font-size: 13px; }
    .allow .pc-btn { flex: none; }
    .rule { display: flex; flex-direction: column; gap: 14px; }
    .head { display: flex; align-items: center; gap: 10px; }
    .no { display: inline-flex; align-items: center; justify-content: center; width: 20px; height: 20px; border-radius: 6px; font-size: 11.5px; font-weight: 600; color: #000; background: var(--accent); }
    .title { flex: 1; font-size: 13px; font-weight: 500; color: var(--text-1); text-transform: uppercase; letter-spacing: 0.06em; }
    .del { background: none; border: none; color: var(--text-3); cursor: pointer; padding: 2px; display: inline-flex; flex: none; }
    .del:hover { color: var(--danger); }
    .status, .sub { font-size: 12.5px; color: var(--text-3); }
    .status { margin-top: -6px; }
    .status.bad { color: var(--err-text); }
    .block { display: flex; flex-direction: column; gap: 8px; }
    .label { font-size: 11.5px; color: var(--text-2); }
    .action { border: 1px solid var(--line); border-radius: 8px; background: var(--raised); overflow: hidden; }
    .action.expanded { border-color: var(--accent-fg); }
    .a-head { display: flex; align-items: center; gap: 9px; padding: 10px 12px; cursor: pointer; }
    .a-icon { color: var(--accent-fg); flex: none; }
    .a-name { flex: 1; font-size: 13px; font-weight: 500; color: var(--text-1); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .a-chev { color: var(--text-3); flex: none; }
    .a-body { padding: 12px; border-top: 1px solid var(--line-hair); background: var(--surface-1); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ShortcutSettingsComponent {
  private readonly http = inject(HttpClient);
  private readonly devices = inject(DeviceStateService);
  private readonly integrations = inject(IntegrationDataService);
  private readonly toast = inject(ToastService);

  readonly shortcuts = input.required<GlobalShortcut[]>();
  readonly shortcutsChange = output<GlobalShortcut[]>();

  readonly slots: { id: Slot; label: string }[] = [{ id: 'pressed', label: 'When pressed' }, { id: 'released', label: 'When released' }];
  readonly expanded = signal<string | null>(null);
  readonly states = safeResource(httpResource<ShortcutsDto>(() => '/api/shortcuts'));

  /** The desktop that still has to be asked about a shortcut; null when none has. */
  readonly toAllow = computed(() => {
    const s = this.states.value();
    return s?.desktop && !s.unavailable && s.states.some(state => state.status === 'NOT_ALLOWED') ? s.desktop : null;
  });

  readonly deviceOptions = computed<SelectOption<string>[]>(() => [
    { value: '', label: 'The device used last' },
    ...Object.values(this.devices.devices()).map(d => ({ value: d.serial, label: d.displayName })),
  ]);

  constructor() {
    const timer = setInterval(() => { if (!document.hidden) this.states.reload(); }, REFRESH_MS);
    inject(DestroyRef).onDestroy(() => clearInterval(timer));
  }

  status(shortcut: GlobalShortcut): { text: string; bad: boolean } | null {
    const state = this.states.value()?.states.find(s => s.id === shortcut.id);
    switch (state?.status) {
      case 'ACTIVE': return state.keys ? { text: `Works with ${state.keys}`, bad: false }
        : parseCombo(shortcut.keys ?? '').key ? null : { text: 'Counts when you let go, or once you hold them for a quarter of a second', bad: false };
      case 'INCOMPLETE': return !shortcut.keys ? null
        : { text: parseCombo(shortcut.keys).key ? 'Add Ctrl, Alt or Win to a key you also type with' : 'Add another key, or one more of Ctrl, Shift, Alt and Win', bad: true };
      case 'NEEDS_KEY': return { text: `Add another key: ${this.states.value()?.desktop} asks for one`, bad: true };
      case 'DUPLICATE': return { text: 'Another shortcut here has these keys', bad: true };
      case 'TAKEN': return { text: 'Another app uses these keys', bad: true };
      case 'NOT_ALLOWED': return { text: 'Not allowed yet', bad: true };
      case 'NO_KEY': return { text: `Choose its keys in the settings of ${this.states.value()?.desktop}`, bad: true };
      case 'UNAVAILABLE': return { text: 'This shortcut could not be set', bad: true };
      default: return null;
    }
  }

  commands(shortcut: GlobalShortcut, slot: Slot): Command[] { return shortcut[slot]?.commands ?? []; }
  title(command: Command): string { return commandTitle(command as any, this.integrations) || 'Action'; }
  icon(command: Command): IconName { return commandIcon(command as any) ?? 'keyboard' as IconName; }
  def(command: Command): CommandDef | undefined { return COMMAND_BY_TYPE.get((command as any)._type); }

  profiles(shortcut: GlobalShortcut): string[] {
    const all = this.devices.devices();
    const of = shortcut.device ? [all[shortcut.device]] : Object.values(all);
    return [...new Set(of.flatMap(d => d?.profiles ?? []))];
  }

  context(shortcut: GlobalShortcut, slot: Slot): TemplateContext {
    return { serial: shortcut.device || null, slot: slot === 'pressed' ? 'press' : 'release' };
  }

  add(): void {
    this.shortcutsChange.emit([...this.shortcuts(), { id: `s${Date.now().toString(36)}`, keys: '', device: '' }]);
  }

  remove(id: string): void { this.shortcutsChange.emit(this.shortcuts().filter(s => s.id !== id)); }

  patch(id: string, change: Partial<GlobalShortcut>): void {
    this.shortcutsChange.emit(this.shortcuts().map(s => s.id === id ? { ...s, ...change } : s));
  }

  addCommand(shortcut: GlobalShortcut, slot: Slot, def: CommandDef): void {
    const commands = [...this.commands(shortcut, slot), def.buildEmpty() as unknown as Command];
    this.setCommands(shortcut, slot, commands);
    this.expanded.set(shortcut.id + slot + (commands.length - 1));
  }

  setCommand(shortcut: GlobalShortcut, slot: Slot, index: number, command: unknown): void {
    this.setCommands(shortcut, slot, this.commands(shortcut, slot).map((c, i) => i === index ? command as Command : c));
  }

  removeCommand(shortcut: GlobalShortcut, slot: Slot, index: number): void {
    this.expanded.set(null);
    this.setCommands(shortcut, slot, this.commands(shortcut, slot).filter((_, i) => i !== index));
  }

  private setCommands(shortcut: GlobalShortcut, slot: Slot, commands: Command[]): void {
    this.patch(shortcut.id, { [slot]: { type: shortcut[slot]?.type ?? 'allAtOnce', commands } as Commands });
  }

  /** While keys are recorded no shortcut may take them. */
  recording(on: boolean): void { this.http.put<void>('/api/shortcuts/recording', { recording: on }).subscribe({ error: () => {} }); }

  allow(): void {
    this.http.post<void>('/api/shortcuts/allow', {}).subscribe({ error: () => this.toast.show('Could not ask for the shortcuts', { kind: 'error' }) });
  }
}
