import { ChangeDetectionStrategy, Component, computed, effect, ElementRef, HostListener, inject, input, output, signal, untracked, viewChild } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { ConnectedPosition, OverlayModule } from '@angular/cdk/overlay';
import { A11yModule } from '@angular/cdk/a11y';
import { CommandDef, CommandKind, Integration } from './command-catalog';
import { COMMAND_ROWS, CommandRow, ROW_GROUPS, RowGroup, RowGroupId, searchRows } from './command-rows';
import { IntegrationDataService } from './integration-data.service';
import { PlatformService } from '../../services/platform.service';
import { SettingsService } from '../../services/settings.service';
import { IconComponent, PopupFitDirective, StatusDotComponent } from '../../ui';

type Status = 'ok' | 'idle' | 'connecting';
interface GroupStatus { status?: Status; statusText?: string; offline?: boolean; unsupported?: boolean; }
interface PickerGroup extends RowGroup, GroupStatus { rows: CommandRow[]; }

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

/** The list's width where it has the room, and what it keeps from the window's edges. */
const WIDTH = 660;
const EDGE = 16;
/** Below this width the column of groups is narrower. */
const NARROW = 600;

/**
 * The list of actions behind every "add action" button: the groups on the left, their actions on the right, each with
 * its icon and one line that explains it ({@link COMMAND_ROWS}). It opens on All, every group below each other; a click
 * on a group shows only that one. An integration's group shows its connection; one that is switched off is left out.
 * Searching shows the matches of every group in one flat list, and with {@link other} the actions that only fit the
 * control's other slot after them in a frame, which {@link pickOther} emits. On a control with one kind of slot that frame
 * names what other controls of the device can do ({@link elsewhere}), to look at only.
 *
 * The focus stays in the filter box: the arrows move through the rows, Enter picks and Esc closes. The list is as wide as
 * it needs, but no wider than the nearest `data-picker-room` around it.
 */
@Component({
  selector: 'pc-command-picker',
  standalone: true,
  imports: [NgTemplateOutlet, OverlayModule, A11yModule, IconComponent, PopupFitDirective, StatusDotComponent],
  template: `
    <button #trigger type="button" [class]="variant() === 'chip' ? 'pc-chip dashed chip-trigger' : 'pc-btn trigger'"
            cdkOverlayOrigin #trig="cdkOverlayOrigin" aria-haspopup="dialog" [attr.aria-expanded]="open()" (click)="toggle()">
      <pc-icon name="plus" [size]="variant() === 'chip' ? 12 : 13" [strokeWidth]="variant() === 'chip' ? 2 : 2.4"></pc-icon> {{ triggerLabel() }}
    </button>
    <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="trig" [cdkConnectedOverlayOpen]="open()"
                 [cdkConnectedOverlayHasBackdrop]="true" cdkConnectedOverlayBackdropClass="cdk-overlay-transparent-backdrop"
                 [cdkConnectedOverlayWidth]="place().width" [cdkConnectedOverlayPositions]="positions()"
                 (backdropClick)="close()" (detach)="close()">
      <div class="menu" role="dialog" [attr.aria-label]="triggerLabel()" [class.narrow]="place().width < narrow"
           cdkTrapFocus [cdkTrapFocusAutoCapture]="true" [pcPopupFit]="trig" [pcPopupFitOver]="true" (keydown)="onKey($event)">
        <div class="filter">
          <pc-icon name="search" [size]="13"></pc-icon>
          <input class="filter-in" placeholder="Filter…" aria-label="Filter actions" autocomplete="off" spellcheck="false"
                 role="combobox" aria-expanded="true" aria-autocomplete="list" [attr.aria-controls]="listId"
                 [attr.aria-activedescendant]="activeIndex() >= 0 ? listId + '-' + activeIndex() : null"
                 [value]="query()" (input)="search($any($event.target).value)">
        </div>
        <div class="body">
          @if (!searching()) {
            <div class="groups" role="group" aria-label="Groups">
              <button type="button" class="grp" [class.on]="!group()" [attr.aria-pressed]="!group()" (click)="show(null)">
                <span class="grp-icon"><pc-icon name="grid" [size]="14"></pc-icon></span>
                <span class="grp-title">All</span><span class="count">{{ total() }}</span>
              </button>
              @for (g of groups(); track g.id; let i = $index) {
                @if (g.integration && !groups()[i - 1]?.integration) { <div class="grp-label"><span class="grp-name">Integrations</span></div> }
                <button type="button" class="grp" [class.on]="group() === g.id" [class.offline]="g.offline || g.unsupported"
                        [attr.aria-pressed]="group() === g.id" (click)="show(g.id)">
                  <span class="grp-icon">
                    @if (g.icon) { <pc-icon [name]="g.icon" [size]="14"></pc-icon> } @else { <pc-status-dot [kind]="g.status ?? 'idle'" [size]="6"></pc-status-dot> }
                  </span>
                  <span class="grp-title">{{ g.label }}</span><span class="count">{{ g.rows.length }}</span>
                </button>
              }
            </div>
          }
          <div #list class="rows" role="listbox" [id]="listId" aria-label="Actions">
            @if (searching()) {
              @for (r of found(); track r.key) {
                <ng-container [ngTemplateOutlet]="rowTpl" [ngTemplateOutletContext]="{ $implicit: r, index: $index, other: false }"></ng-container>
              }
              @if (foundOther().length && other(); as o) {
                <div class="frame" role="group" [attr.aria-label]="'Added to ' + o.name">
                  <div class="frame-head">
                    <span class="glyph">{{ o.glyph }}</span>
                    <span class="frame-text">
                      <span class="frame-title">{{ kind() === 'button'
                        ? 'These work when you turn ' + o.control + ', not when you press it'
                        : 'These work when you press ' + o.control + ', not when you turn it' }}</span>
                      <span class="frame-sub">They are added to {{ o.name }}, not to {{ o.own }}</span>
                    </span>
                  </div>
                  @for (r of foundOther(); track r.key) {
                    <ng-container [ngTemplateOutlet]="rowTpl" [ngTemplateOutletContext]="{ $implicit: r, index: found().length + $index, other: true }"></ng-container>
                  }
                </div>
              }
              @if (foundOther().length && !other()) {
                <div class="frame" role="group" [attr.aria-label]="elsewhereTitle()">
                  <div class="frame-head">
                    <span class="frame-text">
                      <span class="frame-title">{{ elsewhereTitle() }}</span>
                      <span class="frame-sub">{{ kind() === 'dial' ? 'Open a button to add them there' : 'Open a knob or slider to add them there' }}</span>
                    </span>
                  </div>
                  @for (r of foundOther(); track r.key) {
                    <ng-container [ngTemplateOutlet]="rowTpl" [ngTemplateOutletContext]="{ $implicit: r, index: found().length + $index, other: true }"></ng-container>
                  }
                </div>
              }
              @if (!shown().length) { <div class="none">Nothing matches</div> }
            } @else {
              @for (g of shownGroups(); track g.id) {
                <div class="grp-label">
                  @if (g.status) { <pc-status-dot [kind]="g.status" [size]="6"></pc-status-dot> }
                  <span class="grp-name">{{ g.label }}</span>
                  @if (g.statusText) { <span class="grp-status">{{ g.statusText }}</span> }
                </div>
                @for (r of g.rows; track r.key) {
                  <ng-container [ngTemplateOutlet]="rowTpl" [ngTemplateOutletContext]="{ $implicit: r, index: offsets().get(g.id)! + $index, other: false }"></ng-container>
                }
              }
            }
          </div>
        </div>
      </div>
    </ng-template>
    <ng-template #rowTpl let-r let-index="index" let-other="other">
      @let at = statusOf(r);
      <button type="button" role="option" tabindex="-1" class="row" [id]="listId + '-' + index" [class.active]="activeIndex() === index"
              [attr.aria-selected]="activeIndex() === index" [class.offline]="at.offline || at.unsupported" [disabled]="!!at.unsupported || (other && !this.other())"
              [title]="r.tooltip ?? ''" (mousemove)="active.set(index)" (click)="choose(r, other)">
        @if (r.picture) { <img class="tile" [src]="r.picture" alt=""> } @else { <span class="tile"><pc-icon [name]="r.icon" [size]="14"></pc-icon></span> }
        <span class="row-main">
          <span class="row-name">{{ r.name }}</span>
          @if (r.description) { <span class="row-desc">{{ r.description }}</span> }
        </span>
        @if (other && activeIndex() === index) {
          <span class="row-add"><pc-icon name="plus" [size]="12"></pc-icon> Add to {{ this.other()?.name }}</span>
        } @else if (searching()) {
          <span class="row-group">{{ groupName(r) }}</span>
        }
      </button>
    </ng-template>
  `,
  styleUrl: './command-picker.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class CommandPickerComponent {
  private static count = 0;
  private readonly integrations = inject(IntegrationDataService);
  private readonly platform = inject(PlatformService);
  private readonly settings = inject(SettingsService);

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
  readonly pick = output<CommandDef>();
  /** An action for the {@link other} slot. */
  readonly pickOther = output<CommandDef>();

  readonly listId = `pc-actions-${CommandPickerComponent.count++}`;
  readonly narrow = NARROW;
  readonly open = signal(false);
  readonly query = signal('');
  readonly searching = computed(() => !!this.query().trim());
  /** The group picked; null shows them all. One that is no longer in the list counts as all. */
  private readonly pickedGroup = signal<RowGroupId | null>(null);
  readonly group = computed(() => this.groups().find(g => g.id === this.pickedGroup())?.id ?? null);
  /** The row the arrows or the pointer are on, by its place in {@link shown}; -1 for none. */
  readonly active = signal(-1);
  readonly activeIndex = computed(() => this.active() < this.shown().length ? this.active() : -1);

  private readonly trigger = viewChild.required<ElementRef<HTMLElement>>('trigger');
  private readonly list = viewChild<ElementRef<HTMLElement>>('list');
  readonly place = signal({ width: WIDTH, offsetX: 0 });
  /** Only under the button: with too little room there the list moves up over it (PopupFitDirective). */
  readonly positions = computed<ConnectedPosition[]>(() => {
    const side = this.variant() === 'chip' ? 'end' : 'start';
    return [{ originX: side, originY: 'bottom', overlayX: side, overlayY: 'top', offsetY: 6, offsetX: this.place().offsetX }];
  });

  /** Reads what is on Stream Deck's MCP Deck whenever a list with button actions shows. */
  private readonly _streamDeck = effect(() => {
    if (this.open() && (this.kind() === 'button' || this.other() || this.elsewhere())) untracked(() => this.integrations.refreshStreamDeck());
  });

  toggle(): void {
    if (this.open()) {
      this.close();
      return;
    }
    this.query.set('');
    this.pickedGroup.set(null);
    this.active.set(-1);
    this.fitRoom();
    this.integrations.refreshSonarStatus();
    this.open.set(true);
  }

  close(): void { this.open.set(false); }

  @HostListener('window:resize')
  onResize(): void { if (this.open()) this.fitRoom(); }

  /** Sizes the list to the room it has, and keeps it within that room's sides. */
  private fitRoom(): void {
    const button = this.trigger().nativeElement;
    const from = button.getBoundingClientRect();
    const room = button.closest('[data-picker-room]')?.getBoundingClientRect();
    const left = Math.max(EDGE, room?.left ?? 0);
    const right = Math.min(window.innerWidth - EDGE, room?.right ?? Infinity);
    const width = Math.min(WIDTH, right - left);
    const start = this.variant() === 'chip' ? from.right - width : from.left;
    this.place.set({ width, offsetX: Math.max(left, Math.min(start, right - width)) - start });
  }

  // ── what it lists ──────────────────────────────────────────────────────────
  private readonly statuses = computed(() => new Map<RowGroupId, GroupStatus>(
    ROW_GROUPS.filter(g => g.integration && this.enabled(g.integration)).map(g => [g.id, this.integrationStatus(g.integration!)])));

  /** The rows that fit here, integrations that are switched off left out. */
  private readonly rows = computed(() => {
    const excluded = new Set(this.exclude());
    return this.listed(this.kind()).filter(r => !excluded.has(r.def.type));
  });
  /** The rows that fit only the other slot: an action both slots take is among the ones for here. */
  private readonly otherRows = computed(() =>
    this.other() || this.elsewhere() ? this.listed(this.kind() === 'button' ? 'dial' : 'button').filter(r => !r.def.kinds.includes(this.kind())) : []);

  readonly groups = computed<PickerGroup[]>(() => ROW_GROUPS
    .map(g => ({ ...g, ...this.statuses().get(g.id), rows: this.rows().filter(r => r.group === g.id && !r.replaces) }))
    .filter(g => g.rows.length));
  readonly total = computed(() => this.groups().reduce((n, g) => n + g.rows.length, 0));
  readonly shownGroups = computed(() => this.group() ? this.groups().filter(g => g.id === this.group()) : this.groups());
  /** Where each shown group's rows start in {@link shown}. */
  readonly offsets = computed(() => {
    const offsets = new Map<RowGroupId, number>();
    let at = 0;
    for (const g of this.shownGroups()) {
      offsets.set(g.id, at);
      at += g.rows.length;
    }
    return offsets;
  });

  elsewhereTitle(): string { return this.kind() === 'dial' ? 'These work when you press a button' : 'These work when you turn a knob or move a slider'; }

  readonly found = computed(() => searchRows(this.rows(), this.query()));
  readonly foundOther = computed(() => searchRows(this.otherRows(), this.query()));
  /** Every row in view, in order. */
  readonly shown = computed(() => this.searching() ? [...this.found(), ...this.foundOther()] : this.shownGroups().flatMap(g => g.rows));

  private listed(kind: CommandKind): CommandRow[] {
    const statuses = this.statuses();
    return COMMAND_ROWS[kind]
      .filter(r => statuses.has(r.group) || !ROW_GROUPS.find(g => g.id === r.group)!.integration)
      .flatMap(r => r.def.type === 'streamdeck.action' ? this.deckRows(r) : [r]);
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

  statusOf(row: CommandRow): GroupStatus { return this.statuses().get(row.group) ?? {}; }

  groupName(row: CommandRow): string {
    const group = ROW_GROUPS.find(g => g.id === row.group)!;
    return group.short ?? group.label;
  }

  // ── using it ───────────────────────────────────────────────────────────────
  show(group: RowGroupId | null): void {
    this.pickedGroup.set(group);
    this.active.set(-1);
    this.scrollToTop();
  }

  /** The first match is ready for Enter. */
  search(query: string): void {
    this.query.set(query);
    this.active.set(this.searching() ? this.next(-1, 1) : -1);
    this.scrollToTop();
  }

  onKey(event: KeyboardEvent): void {
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      const to = this.next(this.activeIndex(), event.key === 'ArrowDown' ? 1 : -1);
      if (to < 0) return;
      this.active.set(to);
      document.getElementById(`${this.listId}-${to}`)?.scrollIntoView({ block: 'nearest' });
    } else if (event.key === 'Enter' && event.target instanceof HTMLInputElement) {
      event.preventDefault();
      const at = this.activeIndex();
      if (at >= 0) this.choose(this.shown()[at], this.searching() && at >= this.found().length);
    }
  }

  /** The next row that can be picked from {@code at}, or {@code at} itself at the end of the list. */
  private next(at: number, by: 1 | -1): number {
    const rows = this.shown();
    for (let i = at + by; i >= 0 && i < rows.length; i += by) if (this.canPick(rows[i], i)) return i;
    return at;
  }

  private canPick(row: CommandRow, at: number): boolean {
    return !this.statusOf(row).unsupported && (!this.searching() || at < this.found().length || !!this.other());
  }

  private scrollToTop(): void {
    const list = this.list()?.nativeElement;
    if (list) list.scrollTop = 0;
  }

  choose(row: CommandRow, other: boolean): void {
    if (this.statusOf(row).unsupported || other && !this.other()) return;
    this.close();
    (other ? this.pickOther : this.pick).emit(row.def);
  }

  /** Whether the user has switched an integration on (Home Assistant: has a server). Unknown while its settings
   *  load, which counts as on, so a group does not flash out and back in. */
  private enabled(integration: Integration): boolean {
    const s = this.settings.current();
    switch (integration) {
      case 'obs': return s?.obsEnabled ?? true;
      case 'voicemeeter': return s?.voicemeeterEnabled ?? true;
      case 'homeassistant': return s ? s.homeAssistantServers.some(server => server.enabled) : true;
      case 'wavelink': return this.integrations.waveLinkSettings.hasValue() ? this.integrations.waveLinkSettings.value().enabled : true;
      case 'discord': return this.integrations.discordStatus.hasValue() ? this.integrations.discordStatus.value().enabled : true;
      case 'sonar': return this.integrations.sonarStatus.hasValue() ? this.integrations.sonarStatus.value().enabled : true;
      case 'streamdeck': return s?.streamDeckEnabled ?? true;
      default: return true;
    }
  }

  /** Live connection status for an integration, shown once on its group header. */
  private integrationStatus(integration: Integration): GroupStatus {
    if ((integration === 'voicemeeter' && !this.platform.voicemeeterSupported())
      || (integration === 'wavelink' && !this.platform.waveLinkSupported())
      || (integration === 'sonar' && !this.platform.sonarSupported())
      || (integration === 'streamdeck' && !this.platform.streamDeckSupported())) {
      return { offline: false, unsupported: true, statusText: 'unavailable' };
    }
    if (integration === 'streamdeck') {
      switch (this.integrations.streamDeck.value()?.state) {
        case 'ready': return { status: 'ok', statusText: 'connected', offline: false };
        case 'deckOff': return { status: 'idle', statusText: 'MCP Deck is off', offline: true };
        case 'notInstalled': return { status: 'idle', statusText: 'not installed', offline: true };
        case 'notRunning': return { status: 'idle', statusText: 'not running', offline: true };
        default: return { status: 'idle', statusText: 'not connected', offline: true };
      }
    }
    const connected = integration === 'obs' ? this.integrations.obsConnected()
      : integration === 'homeassistant' ? this.integrations.haConnected()
        : integration === 'discord' ? this.integrations.discordConnected()
          : integration === 'sonar' ? this.integrations.sonarConnected()
            : integration === 'voicemeeter' ? this.integrations.voicemeeterConnected()
              : this.integrations.waveLinkConnected();
    const loading = integration === 'obs' ? this.integrations.obsScenes.isLoading()
      : integration === 'homeassistant' ? this.integrations.haStatus.isLoading()
        : integration === 'discord' ? this.integrations.discordStatus.isLoading()
          : integration === 'sonar' ? this.integrations.sonarLoading()
            : integration === 'voicemeeter' ? this.integrations.vmAdvanced.isLoading()
              : this.integrations.waveLink.isLoading();
    if (loading) return { status: 'connecting', statusText: 'connecting…', offline: false };
    return connected ? { status: 'ok', statusText: 'connected', offline: false } : { status: 'idle', statusText: 'not connected', offline: true };
  }
}
