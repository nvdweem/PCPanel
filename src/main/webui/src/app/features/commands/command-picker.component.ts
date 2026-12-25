import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { ConnectedPosition, OverlayModule } from '@angular/cdk/overlay';
import { A11yModule } from '@angular/cdk/a11y';
import { CommandCategory, CommandDef, CommandKind, COMMANDS, categoryLabel, Integration } from './command-catalog';
import { IntegrationDataService } from './integration-data.service';
import { PlatformService } from '../../services/platform.service';
import { SettingsService } from '../../services/settings.service';
import { IconComponent, PopupFitDirective, StatusDotComponent } from '../../ui';

type Status = 'ok' | 'idle' | 'connecting';
interface PickerGroup { label: string; status?: Status; statusText?: string; offline: boolean; unsupported?: boolean; rows: CommandDef[]; }

/**
 * The single filterable command picker, shared by every place that lets the user choose a command (the
 * control page's "Add action" and the stepped-switch band editor). Generic commands are grouped by
 * category (Audio, Device & System); integration commands are grouped by integration (OBS, Voicemeeter,
 * Wave Link, Discord, Home Assistant, Sonar, Stream Deck) with the live connection status shown once on the group header. Emits the
 * chosen {@link CommandDef}; for an action of Stream Deck's MCP Deck one that starts with that action filled in. Reusing it keeps those affordances (and their behavior) in one place.
 *
 * <p>{@code inline}: the list is always shown under a heading instead of opening from a button (the control
 * page's add column, where it has room); the nested editors keep the small button.
 */
@Component({
  selector: 'pc-command-picker',
  standalone: true,
  imports: [NgTemplateOutlet, OverlayModule, A11yModule, IconComponent, PopupFitDirective, StatusDotComponent],
  template: `
    @if (inline()) {
      <div class="inline">
        <div class="micro-label inline-head">{{ triggerLabel() }}</div>
        <ng-container [ngTemplateOutlet]="menu"></ng-container>
      </div>
    } @else {
      <button #trigBtn [class]="variant() === 'chip' ? 'pc-chip dashed chip-trigger' : 'pc-btn trigger'"
              [class.primary]="variant() === 'primary'" [class.subtle]="variant() === 'subtle'"
              cdkOverlayOrigin #trig="cdkOverlayOrigin" (click)="toggle(trigBtn)">
        <pc-icon name="plus" [size]="variant() === 'chip' ? 12 : variant() === 'subtle' ? 13 : 16" [strokeWidth]="variant() === 'chip' ? 2 : 2.4"></pc-icon> {{ triggerLabel() }}
      </button>
      <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="trig" [cdkConnectedOverlayOpen]="open()"
                   [cdkConnectedOverlayHasBackdrop]="true" cdkConnectedOverlayBackdropClass="cdk-overlay-transparent-backdrop"
                   [cdkConnectedOverlayWidth]="menuWidth()" [cdkConnectedOverlayPositions]="positions()"
                   (backdropClick)="open.set(false)" (detach)="open.set(false)">
        <div class="popup" cdkTrapFocus [cdkTrapFocusAutoCapture]="true" [pcPopupFit]="trig">
          <ng-container [ngTemplateOutlet]="menu"></ng-container>
        </div>
      </ng-template>
    }
    <ng-template #menu>
      <div class="menu">
        <div class="filter">
          <pc-icon name="search" [size]="13"></pc-icon>
          <input class="filter-in" placeholder="Filter…" [value]="query()" (input)="query.set($any($event.target).value)">
        </div>
        <div class="rows">
          @for (g of menuGroups(); track g.label) {
            <div class="grp-label">
              @if (g.status) { <pc-status-dot [kind]="g.status" [size]="6"></pc-status-dot> }
              <span class="grp-name">{{ g.label }}</span>
              @if (g.statusText) { <span class="grp-status">{{ g.statusText }}</span> }
            </div>
            @for (def of g.rows; track def.type + def.label + (def.tooltip ?? '')) {
              <button class="row" [class.offline]="g.offline || g.unsupported" [disabled]="g.unsupported" [title]="def.tooltip ?? ''" (click)="choose(def)">
                @if (def.picture) { <img class="row-pic" [src]="def.picture" alt=""> }
                <span class="row-main">{{ rowLabel(def) }}@if (def.description) { <span class="row-desc">{{ def.description }}</span> }</span>
              </button>
            }
          } @empty {
            <div class="none">Nothing matches.</div>
          }
        </div>
      </div>
    </ng-template>
  `,
  styles: [`
    :host { display: block; }
    .trigger { padding: 11px; }
    .chip-trigger { font: inherit; font-size: 12px; white-space: nowrap; }
    .chip-trigger:hover { border-color: var(--accent); color: var(--text-1); }
    .trigger.primary { width: 100%; }
    /* Subtle variant: a small, low-emphasis "+ Add action" used inside dense editors (stepped-switch
       bands) so the actions themselves stay the focus, not the add button. */
    .trigger.subtle { width: auto; padding: 6px 10px; background: transparent; border: 1px dashed var(--line); color: var(--text-2); font-size: 12px; box-shadow: none; }
    .trigger.subtle:hover { border-color: var(--accent, #FFB020); color: var(--text-1); }
    /* Rendered in the global cdk-overlay container, so it is never clipped by a scrolling/overflow
       ancestor (e.g. a nested .ai-body action body). Width is matched to the trigger via the overlay. */
    .menu { width: 100%; box-sizing: border-box; background: var(--popover); border: 1px solid var(--raised-line); border-radius: var(--r-lg); padding: 8px; display: flex; flex-direction: column; min-height: 0; }
    .rows { overflow: auto; min-height: 0; }
    /* The popup's height is capped at the room below the trigger (PopupFitDirective); the rows scroll within it. */
    /* Fills the overlay pane: a menu narrower than its pane leaves a strip that is neither menu nor backdrop. */
    .popup { display: flex; flex-direction: column; width: 100%; }
    .popup .menu { box-shadow: var(--sh-pop); }
    /* Inline: fills its column; the filter stays put and the rows scroll. */
    :host(.inline-host) { height: 100%; }
    .inline { display: flex; flex-direction: column; gap: 8px; height: 100%; min-height: 0; }
    .inline .menu { flex: 1; }
    .none { padding: 8px 9px; font-size: 12px; color: var(--text-3); }
    .filter { display: flex; align-items: center; gap: 8px; background: var(--input); border: 1px solid var(--line); border-radius: 8px; padding: 8px 11px; margin-bottom: 6px; color: var(--text-3); }
    .filter-in { flex: 1; min-width: 0; background: transparent; border: none; outline: none; color: var(--text-1); font-size: 12px; }
    .grp-label { display: flex; align-items: center; gap: 6px; font-family: var(--font-mono); font-size: 9px; letter-spacing: 0.12em; color: var(--text-3); padding: 10px 9px 3px; }
    .grp-name { text-transform: uppercase; }
    .grp-status { margin-left: auto; letter-spacing: 0.06em; text-transform: uppercase; }
    .row { display: flex; align-items: center; gap: 7px; width: 100%; text-align: left; border: none; background: transparent; color: var(--text-soft); font-size: 12.5px; padding: 7px 9px 7px 18px; border-radius: var(--r-sm); cursor: pointer; }
    .row-main { min-width: 0; }
    .row-pic { width: 22px; height: 22px; border-radius: 5px; flex: none; }
    .row-desc { display: block; font-size: 11px; color: var(--text-3); margin-top: 2px; }
    .row:hover { background: var(--accent-tint-soft); color: var(--accent-text); }
    .row.offline { color: var(--text-3); }
    .row:disabled { cursor: not-allowed; }
    .row:disabled:hover { background: transparent; color: var(--text-3); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '[class.inline-host]': 'inline()' },
})
export class CommandPickerComponent {
  private readonly integrations = inject(IntegrationDataService);
  private readonly platform = inject(PlatformService);
  private readonly settings = inject(SettingsService);

  /** Which control slot the picker is choosing for: 'dial' (rotate) or 'button' (press / band action). */
  readonly kind = input.required<CommandKind>();
  /** Command types to hide here (e.g. Focus Override can't target Brightness — it reads the live control
   *  position, not a fed value — so it's excluded there while staying available on the control page). */
  readonly exclude = input<string[]>([]);
  readonly triggerLabel = input<string>('Add action');
  /** 'primary' = the prominent full-width CTA (control page); 'subtle' = a small dashed button (band editor). */
  /** chip: a small dashed "add action" chip whose menu opens right-aligned under it (the control page's slot rows). */
  readonly variant = input<'primary' | 'subtle' | 'chip'>('primary');
  readonly positions = computed<ConnectedPosition[]>(() => this.variant() === 'chip'
    ? [{ originX: 'end', originY: 'bottom', overlayX: 'end', overlayY: 'top', offsetY: 6 }, { originX: 'end', originY: 'top', overlayX: 'end', overlayY: 'bottom', offsetY: -6 }]
    : [{ originX: 'start', originY: 'bottom', overlayX: 'start', overlayY: 'top', offsetY: 6 }, { originX: 'start', originY: 'top', overlayX: 'start', overlayY: 'bottom', offsetY: -6 }]);
  /** Always show the list under a {@link triggerLabel} heading instead of a button that opens it. */
  readonly inline = input(false);
  readonly pick = output<CommandDef>();

  readonly query = signal('');
  readonly open = signal(false);
  /** Overlay width, matched to the trigger so the dropdown lines up under the button. */
  readonly menuWidth = signal(300);

  /** Reads what is on Stream Deck's MCP Deck whenever a list of button actions shows. */
  private readonly _streamDeck = effect(() => {
    if (this.kind() === 'button' && (this.inline() || this.open())) untracked(() => this.integrations.refreshStreamDeck());
  });

  /** Toggle the picker, sizing the overlay to the trigger button's current width. */
  toggle(trigger: HTMLElement): void {
    if (!this.open()) {
      this.menuWidth.set(this.variant() === 'chip' ? 340 : Math.max(240, Math.round(trigger.getBoundingClientRect().width)));
      this.integrations.refreshSonarStatus();
    }
    this.open.set(!this.open());
  }

  /** Integration groups, in display order; each gets its own status-chip header. */
  private static readonly INTEGRATIONS: { id: Integration; label: string }[] = [
    { id: 'obs', label: 'OBS' },
    { id: 'voicemeeter', label: 'Voicemeeter' },
    { id: 'wavelink', label: 'Wave Link' },
    { id: 'discord', label: 'Discord' },
    { id: 'homeassistant', label: 'Home Assistant' },
    { id: 'sonar', label: 'SteelSeries Sonar' },
    { id: 'streamdeck', label: 'Stream Deck' },
  ];

  readonly menuGroups = computed<PickerGroup[]>(() => {
    const kind = this.kind();
    const q = this.query().trim().toLowerCase();
    const excluded = new Set(this.exclude());
    const fits = (d: CommandDef) => d.kinds.includes(kind) && !excluded.has(d.type);
    const found = (d: CommandDef) => !q || d.label.toLowerCase().includes(q);
    const match = (d: CommandDef) => fits(d) && found(d);
    const groups: PickerGroup[] = [];
    // Generic command categories first — no integration, so no status chip.
    for (const cat of ['audio', 'system'] as CommandCategory[]) {
      const rows = COMMANDS.filter(d => d.category === cat && match(d));
      if (rows.length) groups.push({ label: categoryLabel(cat), offline: false, rows });
    }
    // Then one group per enabled integration, with the live connection status on the group header.
    for (const ig of CommandPickerComponent.INTEGRATIONS) {
      if (!this.enabled(ig.id)) continue;
      const defs = COMMANDS.filter(d => d.category === 'integration' && d.integration === ig.id && fits(d));
      const rows = ig.id !== 'streamdeck' ? defs.filter(found)
        : ig.label.toLowerCase().includes(q) ? this.withDeckActions(defs) : this.withDeckActions(defs).filter(found);
      if (rows.length) groups.push({ label: ig.label, rows, ...this.integrationStatus(ig.id) });
    }
    return groups;
  });

  /** The actions on the MCP Deck in place of the one command that presses them; that command itself while there are none. */
  private withDeckActions(defs: CommandDef[]): CommandDef[] {
    const actions = this.integrations.streamDeckActions();
    if (!actions.length) return defs;
    return defs.flatMap(def => actions.map(a => ({
      ...def,
      label: a.name,
      description: a.description,
      picture: a.picture,
      tooltip: a.position,
      buildEmpty: () => ({ ...def.buildEmpty(), actionId: a.id, actionName: a.name }),
    })));
  }

  /** The command's name as it reads under its group's header: "Discord — join voice" is "Join voice" there. */
  rowLabel(def: CommandDef): string {
    const at = def.category === 'integration' ? def.label.indexOf(' — ') : -1;
    if (at < 0) return def.label;
    const name = def.label.slice(at + 3);
    return name.charAt(0).toUpperCase() + name.slice(1);
  }

  choose(def: CommandDef): void {
    this.pick.emit(def);
    this.open.set(false);
    this.query.set('');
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
  private integrationStatus(integration: Integration): { status?: Status; statusText?: string; offline: boolean; unsupported?: boolean } {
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
