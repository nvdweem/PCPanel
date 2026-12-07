import { ChangeDetectionStrategy, Component, computed, effect, ElementRef, inject, signal, untracked, viewChild } from '@angular/core';
import { HistoryButtonsComponent } from '../../features/history/history-buttons.component';
import { Router } from '@angular/router';
import { DeviceStateService } from '../../services/device-state.service';
import { SelectedDeviceService } from '../../services/selected-device.service';
import { DeviceService } from '../../services/device.service';
import { SettingsService } from '../../services/settings.service';
import { IntegrationDataService } from '../../features/commands/integration-data.service';
import { PlatformService } from '../../services/platform.service';
import { DebugService } from '../../services/debug.service';
import { ReportService } from '../../services/report.service';
import {
  BottomBarComponent, ConnectionBadgeComponent, ConnState, IconComponent, ModalComponent,
  SpinnerComponent, StatusDotComponent, ToastService,
} from '../../ui';
import { AddDeviceModalComponent } from './add-device-modal.component';
import { DeviceRendererComponent } from '../../devices/visual/device-renderer.component';
import { ControlClick } from '../../devices/visual/control-click';
import { DeviceSnapshotDto } from '../../models/generated/backend.types';

/** Size of the device on the main stage when there is room for it. 1 = native, 1.5 = 50% larger. */
const MAX_DEVICE_ZOOM = 1.5;
/** Below this the controls get too small to use, so the stage scrolls instead of shrinking further. */
const MIN_DEVICE_ZOOM = 0.6;

interface IntegrationRow { name: string; dot: 'ok' | 'idle' | 'connecting'; stateLabel: string; connected: boolean; }

@Component({
  selector: 'app-home',
  standalone: true,
  imports: [HistoryButtonsComponent, 
    IconComponent, StatusDotComponent, ConnectionBadgeComponent, BottomBarComponent,
    SpinnerComponent, ModalComponent, DeviceRendererComponent, AddDeviceModalComponent,
  ],
  templateUrl: './home.component.html',
  styleUrl: './home.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HomeComponent {
  private readonly state = inject(DeviceStateService);
  private readonly facade = inject(SelectedDeviceService);
  private readonly deviceService = inject(DeviceService);
  private readonly settings = inject(SettingsService);
  private readonly integrations = inject(IntegrationDataService);
  private readonly platform = inject(PlatformService);
  private readonly debug = inject(DebugService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly report = inject(ReportService);

  readonly ready = this.state.ready;
  readonly devices = this.facade.devices;
  /** Real device presence, unless the debug "force no-device state" toggle overrides it to empty. */
  readonly hasDevices = computed(() => !this.debug.forceNoDevice() && this.facade.hasDevices());
  /** Backend host OS (or the debug OS override) — drives the platform-specific "not showing up?" hint. */
  readonly os = computed(() => this.debug.osOverride() || this.platform.os());
  readonly selected = this.facade.selected;
  readonly selectedSerial = this.facade.selectedSerial;

  private readonly stageEl = viewChild<ElementRef<HTMLElement>>('stage');
  private readonly deviceStageEl = viewChild<ElementRef<HTMLElement>>('deviceStage');
  private readonly hintEl = viewChild<ElementRef<HTMLElement>>('hint');
  /** Zoom that makes the device (plus the hint below it) fit the stage, capped at {@link MAX_DEVICE_ZOOM}. */
  readonly deviceZoom = signal(MAX_DEVICE_ZOOM);

  readonly editingName = signal(false);
  readonly newProfileOpen = signal(false);
  readonly newProfileName = signal('');
  readonly addDeviceOpen = signal(false);

  /** Whether the selected device can be removed from the UI: only manual-add
   *  (non-HID) providers like Deej and the PCPanel Maple. HID PCPanels are
   *  auto-detected over USB and are never removable here. */
  readonly selectedRemovable = computed(() => {
    const d = this.selected();
    return !!d && !this.isPcPanel(d);
  });

  readonly connState = computed<ConnState>(() => {
    if (this.state.reconnecting()) return 'reconnecting';
    if (!this.state.connected()) return 'connecting';
    return 'connected';
  });

  /** "Show control assignments in UI" setting — gates the device-visual chips. */
  readonly showAssignments = computed(() => this.settings.settings.value()?.mainUIIcons ?? true);

  /** Actual running app version (from the backend), not a hardcoded string. */
  readonly appVersion = computed(() => this.platform.version());

  /** Git branch for local (SNAPSHOT) builds — shown in the footer so running instances are distinguishable. */
  readonly buildBranch = computed(() => this.platform.branch());
  /** Short HEAD commit for local builds — shown next to the branch so the exact running build is identifiable. */
  readonly buildCommit = computed(() => this.platform.commit());

  readonly integrationRows = computed<IntegrationRow[]>(() => {
    const s = this.settings.settings.value();
    if (!s) return [];
    const rows: IntegrationRow[] = [];
    // Green "connected" only with positive evidence of a live connection; otherwise
    // an enabled integration is shown neutrally as "enabled" (never a false green).
    if (s.obsEnabled) rows.push(this.row('OBS Studio', this.integrations.obsConnected(), this.integrations.obsScenes.isLoading()));
    if (s.voicemeeterEnabled && this.platform.voicemeeterSupported()) rows.push(this.row('Voicemeeter', this.integrations.voicemeeterConnected(), this.integrations.vmAdvanced.isLoading()));
    if (this.platform.waveLinkSupported() && this.integrations.waveLinkSettings.value()?.enabled) {
      rows.push(this.row('Wave Link', this.integrations.waveLinkConnected(), this.integrations.waveLink.isLoading()));
    }
    if (s.oscEnabled) rows.push(this.row('OSC', this.integrations.oscListening(), this.integrations.oscStatus.isLoading()));
    if (s.mqtt?.enabled) rows.push(this.row('MQTT', this.integrations.mqttConnected(), this.integrations.mqttStatus.isLoading()));
    return rows;
  });

  private row(name: string, connected: boolean, loading: boolean): IntegrationRow {
    if (connected) return { name, dot: 'ok', stateLabel: 'connected', connected: true };
    if (loading) return { name, dot: 'connecting', stateLabel: 'connecting', connected: false };
    return { name, dot: 'idle', stateLabel: 'enabled', connected: false };
  }

  constructor() {
    // Refit whenever the window resizes the stage or the device's own size changes (another device
    // selected, assignment chips toggled). The device element exists only while one is selected.
    effect(onCleanup => {
      const stage = this.stageEl()?.nativeElement;
      const device = this.deviceStageEl()?.nativeElement;
      if (!stage || !device) return;
      const observer = new ResizeObserver(() => untracked(() => this.fitDevice(stage, device)));
      observer.observe(stage);
      observer.observe(device);
      onCleanup(() => observer.disconnect());
    });
  }

  private fitDevice(stage: HTMLElement, device: HTMLElement): void {
    const zoom = this.deviceZoom();
    const rect = device.getBoundingClientRect();
    if (!rect.width || !rect.height) return;
    const style = getComputedStyle(stage);
    const hint = this.hintEl()?.nativeElement;
    const hintHeight = hint ? hint.offsetHeight + parseFloat(getComputedStyle(hint).marginTop) : 0;
    const availableWidth = stage.clientWidth - parseFloat(style.paddingLeft) - parseFloat(style.paddingRight);
    const availableHeight = stage.clientHeight - parseFloat(style.paddingTop) - parseFloat(style.paddingBottom) - hintHeight;
    const fit = Math.min(availableWidth / (rect.width / zoom), availableHeight / (rect.height / zoom));
    const next = Math.max(MIN_DEVICE_ZOOM, Math.min(MAX_DEVICE_ZOOM, Math.floor(fit * 100) / 100));
    if (Math.abs(next - zoom) >= 0.01) this.deviceZoom.set(next);
  }

  /** Human label for a device row: its descriptor displayName (falls back to a
   *  friendly enum label for older snapshots without a descriptor). */
  deviceTypeLabel(d: DeviceSnapshotDto): string {
    return d.descriptor?.displayName || this.facade.friendlyType(d.deviceType);
  }

  private isPcPanel(d: DeviceSnapshotDto): boolean {
    return (d.descriptor?.providerId ?? 'pcpanel') === 'pcpanel';
  }

  // ── actions ────────────────────────────────────────────────────────────────
  select(serial: string): void { this.facade.select(serial); }

  openAddDevice(): void { this.addDeviceOpen.set(true); }

  removeSelected(): void {
    const d = this.selected();
    if (!d || this.isPcPanel(d)) return;
    const remove = d.descriptor?.providerId === 'maple' ? this.deviceService.removeMaple(d.serial) : this.deviceService.removeDeej(d.serial);
    remove.subscribe({
      next: () => this.toast.show('Device removed', { kind: 'success' }),
      error: () => this.toast.show('Could not remove device', { kind: 'error' }),
    });
  }

  statusFor(serial: string): 'ok' | 'idle' {
    // Every device in the live map is connected; offline ones are removed.
    return this.state.devices()[serial] ? 'ok' : 'idle';
  }

  startRename(): void { this.editingName.set(true); }

  commitRename(value: string): void {
    this.editingName.set(false);
    const serial = this.selectedSerial();
    const name = value.trim();
    if (!serial || !name || name === this.selected()?.displayName) return;
    this.deviceService.renameDevice(serial, name).subscribe({ error: () => this.toast.show('Rename failed', { kind: 'error' }) });
  }

  createProfile(): void {
    const serial = this.selectedSerial();
    const name = this.newProfileName().trim();
    this.newProfileOpen.set(false);
    this.newProfileName.set('');
    if (!serial || !name) return;
    this.deviceService.createProfile(serial, name).subscribe({
      next: () => {
        this.state.patchProfiles(serial, ps => ps.includes(name) ? ps : [...ps, name]);
        this.deviceService.switchProfile(serial, name).subscribe({
          error: () => this.toast.show('Profile created, but switching to it failed', { kind: 'error' }),
        });
      },
      error: () => this.toast.show('Could not create profile', { kind: 'error' }),
    });
  }

  onControlClick(e: ControlClick): void {
    const serial = this.selectedSerial();
    if (!serial) return;
    if (e.kind === 'logo') { this.router.navigate(['/lighting', serial]); return; }
    const queryParams: Record<string, string> = {};
    if (e.slot) queryParams['slot'] = e.slot;            // open a specific press/double-press tab
    if (e.profile) queryParams['profile'] = e.profile;   // edit the base-layer profile instead of the active one
    this.router.navigate(['/control', serial, e.index], Object.keys(queryParams).length ? { queryParams } : {});
  }

  openSettings(): void { this.router.navigate(['/settings']); }

  openReport(): void { this.report.open(); }
}
