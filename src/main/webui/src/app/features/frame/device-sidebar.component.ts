import { ChangeDetectionStrategy, Component, computed, inject, signal, effect, untracked, OnDestroy } from '@angular/core';
import { Router } from '@angular/router';
import { DeviceStateService } from '../../services/device-state.service';
import { isVirtual } from '../../services/virtual-devices';
import { SelectedDeviceService } from '../../services/selected-device.service';
import { SettingsService } from '../../services/settings.service';
import { AgentService } from '../../services/agent.service';
import { PlatformService } from '../../services/platform.service';
import { IntegrationDataService } from '../commands/integration-data.service';
import { DeviceService } from '../../services/device.service';
import { IconComponent, StatusDotComponent, ToastService } from '../../ui';
import { AddDeviceModalComponent } from '../../pages/home/add-device-modal.component';
import { DeviceSnapshotDto } from '../../models/generated/backend.types';
import { CdkDrag, CdkDragDrop, CdkDropList, moveItemInArray } from '@angular/cdk/drag-drop';
import { OverlayModule } from '@angular/cdk/overlay';
import { DeviceGearComponent } from '../midi-device/device-gear.component';
import { MidiStatusService } from '../midi-device/midi-status.service';
import { SIDEBAR_RAIL, SIDEBAR_SNAP, SidebarLayoutService } from './sidebar-layout.service';

/** `tab` is the integration's section in Settings, which a click on the row opens. */
interface IntegrationRow { name: string; tab: string; dot: 'ok' | 'idle' | 'connecting'; stateLabel: string; connected: boolean; }

/** Longest label a collapsed tile or integration row shows: the start of the name, as fits the 84px rail. */
const SHORT_LABEL = 4;

/**
 * The Home screen's left sidebar: devices, the enabled integrations and the version. It can be dragged wider or
 * narrower by its right border and collapses to a rail of device tiles; both are remembered.
 */
@Component({
  selector: 'app-device-sidebar',
  standalone: true,
  imports: [IconComponent, StatusDotComponent, AddDeviceModalComponent, OverlayModule, CdkDropList, CdkDrag, DeviceGearComponent],
  template: `
    <aside class="sidebar" [class.collapsed]="collapsed()" [class.resizing]="resizing()"
           [style.width.px]="collapsed() ? railWidth : layout.width()">
      @if (!collapsed()) {
        <div class="dev-head">
          <span class="micro-label">DEVICES</span>
          <span class="count">{{ devices().length }}</span>
          <span class="spacer"></span>
          <button class="add-dev" title="Add a device" aria-label="Add a device" (click)="layout.addDeviceOpen.set(true)">
            <pc-icon name="plus" [size]="14" [strokeWidth]="2.2"></pc-icon>
          </button>
        </div>

        <div class="dev-list" cdkDropList (cdkDropListDropped)="moveDevice($event)">
          @for (d of devices(); track d.serial) {
            @let geared = d.serial === selectedSerial() && isMidi(d);
            <div class="dev-item" cdkOverlayOrigin #row="cdkOverlayOrigin" cdkDrag cdkDragLockAxis="y" [cdkDragDisabled]="devices().length < 2"
                 (cdkDragStarted)="movedDevice = true" (cdkDragEnded)="deviceDropped()">
            <button class="dev-row" [class.active]="d.serial === selectedSerial()" [class.offline]="!d.connected" [class.geared]="geared"
                    (click)="select(d.serial)">
              <span class="dev-icon"><pc-status-dot [kind]="d.connected ? 'ok' : 'idle'" [size]="7"></pc-status-dot></span>
              <span class="dev-meta">
                <span class="dev-name" [attr.title]="d.displayName">{{ d.displayName }}</span>
                <span class="dev-type">{{ typeLine(d) }}</span>
              </span>
            </button>
            @if (isMidi(d)) { <pc-device-gear class="dev-gear" [device]="d" [anchor]="row" [showGear]="geared"></pc-device-gear> }
            </div>
          }
          @if (!devices().length) {
            <div class="dev-empty">Your devices show up here.</div>
          }
        </div>
      } @else {
        <div class="dev-head rail-head"></div>
        <div class="dev-list rail-list" cdkDropList (cdkDropListDropped)="moveDevice($event)">
          @for (d of devices(); track d.serial) {
            <div class="dev-item" cdkOverlayOrigin #row="cdkOverlayOrigin" cdkDrag cdkDragLockAxis="y" [cdkDragDisabled]="devices().length < 2"
                 (cdkDragStarted)="movedDevice = true" (cdkDragEnded)="deviceDropped()">
            <button class="dev-row tile" [class.active]="d.serial === selectedSerial()" [class.offline]="!d.connected" (click)="select(d.serial)"
                    [attr.title]="d.displayName + (d.connected ? ' · Connected' : ' · Not connected')" [attr.aria-label]="d.displayName">
              <span class="dev-icon tile-icon">
                <span class="code">{{ shortLabel(d.displayName) }}</span>
                <span class="tile-dot"><pc-status-dot [kind]="d.connected ? 'ok' : 'idle'" [size]="7"></pc-status-dot></span>
              </span>
            </button>
            @if (isMidi(d)) { <pc-device-gear class="dev-gear" [device]="d" [anchor]="row" [showGear]="false"></pc-device-gear> }
            </div>
          }
        </div>
      }

      <span class="spacer"></span>

      @if (integrationRows().length) {
        <div class="integrations">
          @if (!collapsed()) { <span class="micro-label">INTEGRATIONS</span> }
          <div class="int-list">
            @for (r of integrationRows(); track r.name) {
              <button type="button" class="int-row" [attr.title]="collapsed() ? r.name + ' · ' + r.stateLabel : r.name + ' settings'"
                      (click)="openSettings(r.tab)">
                <pc-status-dot [kind]="r.dot" [size]="collapsed() ? 7 : 6"></pc-status-dot>
                @if (collapsed()) {
                  <span class="code">{{ shortLabel(r.name) }}</span>
                } @else {
                  <span class="int-name">{{ r.name }}</span>
                  <span class="int-state" [class.ok]="r.connected">{{ r.stateLabel }}</span>
                }
              </button>
            }
          </div>
        </div>
      }

      <div class="foot">
        <div class="ver mono" [attr.title]="collapsed() ? fullVersion() : null">{{ collapsed() ? (appVersion() ? 'v' + appVersion() : '') : fullVersion() }}</div>
        @if (buildBranch() && !collapsed()) {
          <div class="branch-badge mono" [title]="'Local build · branch ' + buildBranch() + (buildCommit() ? ' · commit ' + buildCommit() : '')">⎇ {{ buildBranch() }}@if (buildCommit()) { · {{ buildCommit() }} }</div>
        }
      </div>

      <!-- The right border: drag to resize, or narrower than the snap point to collapse; the handle in its middle
           drags the same way, and a click on it toggles. -->
      <div class="edge can-resize" (pointerdown)="startResize($event)">
        <button class="handle" (click)="handleClick()"
                [attr.title]="collapsed() ? 'Expand sidebar' : 'Collapse sidebar'"
                [attr.aria-label]="collapsed() ? 'Expand sidebar' : 'Collapse sidebar'">
          <pc-icon [name]="collapsed() ? 'chevrons-right' : 'chevrons-left'" [size]="12" [strokeWidth]="2.2"></pc-icon>
        </button>
      </div>
    </aside>

    <app-add-device-modal [open]="layout.addDeviceOpen()" (dismiss)="layout.addDeviceOpen.set(false)"></app-add-device-modal>
  `,
  styles: [`
    :host { display: flex; flex: none; }
    .sidebar {
      position: relative; flex: none; background: var(--sidebar); border-right: 1px solid var(--line-soft);
      display: flex; flex-direction: column; min-height: 0;
    }
    .dev-head {
      height: 56px; flex: none; box-sizing: border-box; display: flex; align-items: center; gap: 8px;
      padding: 0 18px 0 24px; margin-bottom: 10px; border-bottom: 1px solid var(--line-soft);
    }
    .dev-head .count { font-family: var(--font-mono); font-size: 10px; color: var(--text-3); }
    .rail-head { justify-content: center; padding: 0; }
    .spacer { flex: 1; }
    .add-dev {
      display: flex; align-items: center; justify-content: center; width: 24px; height: 24px;
      border-radius: var(--r-sm); border: 1px solid var(--line); background: var(--panel);
      color: var(--text-2); cursor: pointer; padding: 0;
    }
    .add-dev:hover { color: var(--text-1); border-color: var(--line-2); }

    .dev-list { padding: 0 12px; display: flex; flex-direction: column; gap: 6px; overflow-y: auto; min-height: 0; }
    .dev-row {
      display: flex; align-items: center; gap: 12px; padding: 12px; border-radius: var(--r-lg);
      background: transparent; border: 1px solid transparent; cursor: pointer; text-align: left; width: 100%;
    }
    .dev-row:hover { background: var(--hover); }
    .dev-row.active { background: var(--accent-tint); border-color: var(--accent-border); }
    .dev-icon { width: 36px; height: 36px; border-radius: var(--r-md); background: var(--panel); border: 1px solid var(--line); display: flex; align-items: center; justify-content: center; flex: none; }
    .dev-row.active .dev-icon { border-color: var(--raised-line); }
    .dev-meta { display: flex; flex-direction: column; min-width: 0; }
    .dev-name { font-size: 13.5px; font-weight: 500; color: var(--text-soft); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .dev-row.active .dev-name { color: var(--accent-text); }
    .dev-type { font-size: 11px; color: var(--text-3); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .dev-empty { padding: 10px 12px; color: var(--text-3); font-size: 12.5px; line-height: 1.5; }

    .rail-head { justify-content: center; padding: 0; }
    .rail-list { padding: 0 10px; }
    .tile { position: relative; justify-content: center; padding: 8px; }
    .tile-icon { position: relative; width: 44px; height: 36px; }
    .tile-dot { position: absolute; top: 4px; right: 4px; display: inline-flex; }
    .code { font-family: var(--font-mono); font-size: 9px; letter-spacing: .04em; color: var(--text-2); overflow: hidden; white-space: nowrap; max-width: 100%; }
    .tile.active .code { color: var(--accent-text); }
    .integrations { padding: 14px 14px 4px; }
    .integrations .micro-label { display: block; padding: 0 4px 10px; }
    .int-list { display: flex; flex-direction: column; gap: 2px; }
    .int-row {
      display: flex; align-items: center; gap: 9px; padding: 7px 10px; border-radius: 8px; width: 100%;
      background: transparent; border: none; color: inherit; font: inherit; text-align: left; cursor: pointer;
    }
    .int-row:hover { background: var(--hover); }
    .int-row:hover .int-name { color: var(--text-1); }
    .int-name { font-size: 12.5px; color: var(--text-soft); flex: 1; }
    .int-state { font-family: var(--font-mono); font-size: 9.5px; color: var(--text-3); }
    .int-state.ok { color: var(--ok-text); }
    .collapsed .integrations { padding: 10px 10px 4px; border-top: 1px solid var(--line-soft); }
    .collapsed .int-row { justify-content: flex-start; gap: 6px; padding: 7px 4px 7px 12px; }

    /* Aligned to the main bottom bar (74px) so the two read as one bar; min-height so it can grow. */
    .foot {
      min-height: 74px; flex: none; box-sizing: border-box; display: flex; flex-direction: row; flex-wrap: wrap; align-items: center;
      justify-content: center; gap: 4px 8px; padding: 12px 18px; border-top: 1px solid var(--line-soft); background: var(--bar);
    }
    .collapsed .foot { padding: 12px 0; }
    .ver { font-size: 10.5px; color: var(--text-3); white-space: nowrap; }
    .collapsed .ver { font-size: 9.5px; max-width: 100%; overflow: hidden; text-overflow: ellipsis; padding: 0 4px; box-sizing: border-box; }
    .dev-item { position: relative; }
    .cdk-drag-preview { background: var(--sidebar); border-radius: var(--r-lg); box-shadow: var(--sh-menu); }
    .cdk-drag-placeholder { opacity: .35; }
    .cdk-drag-animating, .dev-list.cdk-drop-list-dragging .dev-item:not(.cdk-drag-placeholder) { transition: transform 200ms cubic-bezier(0, 0, .2, 1); }
    .dev-row.geared { padding-right: 40px; }
    .dev-gear { position: absolute; right: 10px; top: 50%; transform: translateY(-50%); }
    .dev-row.offline .dev-name, .dev-row.offline .code { opacity: 0.7; }
    .branch-badge {
      font-size: 10.5px; line-height: 1; color: var(--accent-text);
      background: var(--accent-tint-strong); border: 1px solid var(--accent-tint-strong);
      border-radius: var(--r-sm, 5px); padding: 3px 7px; max-width: 100%;
      overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
    }

    /* Right border: a 7px hit area over the 1px line, with the collapse handle in its middle. */
    .edge { position: absolute; top: 0; bottom: 0; right: -4px; width: 7px; z-index: 20; }
    .edge.can-resize { cursor: col-resize; }
    .edge::before { content: ''; position: absolute; top: 0; bottom: 0; left: 2px; width: 3px; background: transparent; transition: background .12s; }
    .edge.can-resize:hover::before { background: var(--line-2); left: 3px; width: 1px; }
    .resizing .edge::before, .resizing .edge.can-resize:hover::before { background: var(--accent); left: 2px; width: 3px; }
    .handle {
      position: absolute; top: 50%; left: -7px; transform: translateY(-50%); width: 22px; height: 44px; padding: 0;
      display: flex; align-items: center; justify-content: center; border-radius: 11px; border: 1px solid var(--line-2);
      background: var(--panel); color: var(--text-1); cursor: pointer; box-shadow: 0 2px 8px var(--shade);
      opacity: 0; transition: opacity .12s;
    }
    .sidebar:hover .handle, .handle:focus-visible { opacity: 1; }
    .handle:hover { border-color: var(--text-3); }
    .resizing .handle { opacity: 0; }
  `],
  host: { '(window:focus)': 'recheck(true)' },
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DeviceSidebarComponent implements OnDestroy {
  private readonly state = inject(DeviceStateService);
  private readonly facade = inject(SelectedDeviceService);
  private readonly settings = inject(SettingsService);
  private readonly integrations = inject(IntegrationDataService);
  private readonly platform = inject(PlatformService);
  private readonly agents = inject(AgentService);
  private readonly deviceService = inject(DeviceService);
  private readonly toast = inject(ToastService);
  readonly layout = inject(SidebarLayoutService);
  private readonly router = inject(Router);

  private readonly midiStatus = inject(MidiStatusService);

  isMidi(d: DeviceSnapshotDto): boolean {
    return d.descriptor?.providerId === 'midi' || d.serial.startsWith('midi:');
  }

  /** The row's second line: the device's type, or what is going on with it. */
  typeLine(d: DeviceSnapshotDto): string {
    if (this.midiStatus.status()[d.serial]?.disconnected) return 'Disconnected';
    if (isVirtual(d.serial)) return 'Virtual device';
    return this.typeLabel(d) + (d.connected ? '' : ' · not connected');
  }

  readonly railWidth = SIDEBAR_RAIL;
  readonly devices = this.facade.devices;
  readonly selectedSerial = this.facade.selectedSerial;
  readonly collapsed = this.layout.collapsed;
  readonly resizing = signal(false);

  readonly appVersion = computed(() => this.platform.version());
  /** Git branch and commit of a local (SNAPSHOT) build, so several running instances can be told apart. */
  readonly buildBranch = computed(() => this.platform.branch());
  readonly buildCommit = computed(() => this.platform.commit());
  readonly fullVersion = computed(() => 'PCPanel Editor' + (this.appVersion() ? ' · v' + this.appVersion() : ''));

  private readonly streamDeckOn = computed(() => this.platform.streamDeckSupported() && !!this.settings.current()?.streamDeckEnabled);
  private readonly _streamDeck = effect(() => {
    if (this.streamDeckOn()) untracked(() => this.integrations.refreshStreamDeck());
  });

  /** The backend has not said yet which integrations are connected. */
  private readonly waiting = computed(() => !this.integrations.statusKnown());

  /**
   * Home Assistant and Stream Deck only tell whether they are there when asked: on coming back to this page, and
   * now and then while one does not answer.
   */
  recheck(all: boolean): void {
    if (document.hidden) return;
    if (this.settings.current()?.homeAssistantServers.some(server => server.enabled) && (all || !this.integrations.haConnected())) this.integrations.haStatus.reload();
    if (this.streamDeckOn() && (all || !this.integrations.streamDeckConnected())) this.integrations.refreshStreamDeck();
  }

  private readonly recheckTimer = setInterval(() => this.recheck(false), 10_000);

  ngOnDestroy(): void { clearInterval(this.recheckTimer); }

  readonly integrationRows = computed<IntegrationRow[]>(() => {
    const s = this.settings.current();
    if (!s) return [];
    const rows: IntegrationRow[] = [];
    // Green "connected" only with positive evidence of a live connection; otherwise
    // an enabled integration is shown neutrally as "not connected" (never a false green).
    if (s.obsEnabled) rows.push(row('OBS Studio', 'obs', this.integrations.obsConnected(), this.waiting()));
    if (s.voicemeeterEnabled && this.platform.voicemeeterSupported()) rows.push(row('Voicemeeter', 'voicemeeter', this.integrations.voicemeeterConnected(), this.waiting()));
    if (this.platform.waveLinkSupported() && this.integrations.waveLinkSettings.value()?.enabled) {
      rows.push(row('Wave Link', 'wavelink', this.integrations.waveLinkConnected(), this.waiting()));
    }
    if (this.integrations.discordStatus.value()?.enabled) {
      rows.push(row('Discord', 'discord', this.integrations.discordConnected(), this.waiting()));
    }
    if (s.oscEnabled) rows.push(row('OSC', 'osc', this.integrations.oscListening(), this.waiting()));
    if (s.mqtt?.enabled) rows.push(row('MQTT', 'mqtt', this.integrations.mqttConnected(), this.waiting()));
    if (s.homeAssistantServers.some(server => server.enabled)) rows.push(row('Home Assistant', 'homeassistant', this.integrations.haConnected(), this.integrations.haStatus.isLoading()));
    if (this.platform.sonarSupported() && this.integrations.sonarStatus.value()?.enabled) {
      rows.push(row('SteelSeries Sonar', 'sonar', this.integrations.sonarConnected(), this.waiting()));
    }
    if (this.streamDeckOn()) {
      rows.push(row('Stream Deck', 'streamdeck', this.integrations.streamDeckConnected(), this.integrations.streamDeck.status() === 'loading'));
    }
    if (this.agents.state.value()?.enabled) rows.push(row('Agents (MCP)', 'agents', this.integrations.agentConnected(), this.waiting()));
    return rows;
  });

  /** The click that ends a drag selects nothing. */
  protected movedDevice = false;

  deviceDropped(): void { setTimeout(() => this.movedDevice = false); }

  moveDevice(event: CdkDragDrop<unknown>): void {
    if (event.previousIndex === event.currentIndex) return;
    const before = this.state.deviceOrder();
    const serials = this.devices().map(d => d.serial);
    moveItemInArray(serials, event.previousIndex, event.currentIndex);
    this.state.deviceOrder.set(serials);
    this.deviceService.orderDevices(serials).subscribe({
      error: () => {
        this.state.deviceOrder.set(before);
        this.toast.show('Could not change the order of the devices', { kind: 'error' });
      },
    });
  }

  select(serial: string): void {
    if (!this.movedDevice) this.facade.select(serial);
  }

  openSettings(tab: string): void { this.router.navigate(['/settings', tab]); }

  typeLabel(d: DeviceSnapshotDto): string {
    return d.descriptor?.displayName || this.facade.friendlyType(d.deviceType);
  }

  /** The start of a name, uppercase, as a collapsed tile shows it. */
  shortLabel(name: string): string {
    const words = name.trim().split(/\s+/);
    // "PCPanel Mini" → "MINI": a name that starts with the brand is told apart by what follows it.
    const word = words.length > 1 && /^pcpanel$/i.test(words[0]) ? words[1] : words[0];
    return (word ?? '').slice(0, SHORT_LABEL).toUpperCase();
  }

  /** Set by a drag that moved, so the click ending it on the handle does not toggle as well. */
  private dragged = false;

  handleClick(): void {
    if (this.dragged) return;
    this.layout.toggleCollapsed();
  }

  startResize(ev: PointerEvent): void {
    if (ev.button !== 0) return;
    ev.preventDefault();
    const startX = ev.clientX;
    const expandedWidth = this.layout.width();
    const startWidth = this.collapsed() ? SIDEBAR_RAIL : expandedWidth;
    this.dragged = false;
    const prevCursor = document.body.style.cursor;
    const move = (e: PointerEvent) => {
      if (!this.dragged) {
        if (Math.abs(e.clientX - startX) < 3) return;
        this.dragged = true;
        this.resizing.set(true);
        document.body.style.cursor = 'col-resize';
      }
      const width = startWidth + e.clientX - startX;
      const collapse = width < SIDEBAR_SNAP;
      this.layout.setCollapsed(collapse);
      // Collapsing keeps the width from before the drag, so expanding again returns to it.
      this.layout.setWidth(collapse ? expandedWidth : width);
    };
    const up = () => {
      window.removeEventListener('pointermove', move);
      window.removeEventListener('pointerup', up);
      document.body.style.cursor = prevCursor;
      this.resizing.set(false);
      // The click that may follow on the handle comes before this timer, so it still sees the drag.
      setTimeout(() => this.dragged = false);
      this.layout.commitWidth();
    };
    window.addEventListener('pointermove', move);
    window.addEventListener('pointerup', up);
  }
}

function row(name: string, tab: string, connected: boolean, loading: boolean): IntegrationRow {
  if (connected) return { name, tab, dot: 'ok', stateLabel: 'connected', connected: true };
  if (loading) return { name, tab, dot: 'connecting', stateLabel: 'connecting', connected: false };
  return { name, tab, dot: 'idle', stateLabel: 'not connected', connected: false };
}
