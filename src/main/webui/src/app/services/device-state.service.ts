import { computed, inject, Injectable, OnDestroy, Signal, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { DeviceDto, DeviceSnapshotDto, ProfileSnapshotDto, WsAssignmentChangedEvent, WsBanksChangedEvent, WsControlSettingChangedEvent, WsOutputChangedEvent, WsEvent, WsEventUnion } from '../models/generated/backend.types';
import { ToastService } from '../ui/toast/toast.service';
import { PlatformService } from './platform.service';
import { UpdateService } from './update.service';
import { VersionGuardService } from './version-guard.service';
import { AuthStateService } from './auth-state.service';
import { AgentService } from './agent.service';
import { SettingsService } from './settings.service';

/** Result of an on-demand update check (POST /api/system/checkforupdate). */
interface UpdateCheckResult { updateAvailable: boolean; version?: string; url?: string; }

type DeviceMap = Record<string, DeviceSnapshotDto>;

/**
 * Single source of truth for all connected device state.
 *
 * Populated entirely from WebSocket events — no HTTP reads needed for display.
 * HTTP is used only for mutations (save, rename, switch profile, etc.) which
 * trigger patch events from the backend that update this service automatically.
 */
@Injectable({providedIn: 'root'})
export class DeviceStateService implements OnDestroy {
  private readonly toasts = inject(ToastService);
  private readonly platform = inject(PlatformService);
  private readonly updates = inject(UpdateService);
  private readonly versionGuard = inject(VersionGuardService);
  private readonly auth = inject(AuthStateService);
  private readonly agents = inject(AgentService);
  private readonly settings = inject(SettingsService);
  private readonly http = inject(HttpClient);
  private readonly _devices = signal<DeviceMap>({});
  private socket: WebSocket | null = null;
  private reconnectTimer?: ReturnType<typeof setTimeout>;
  private destroyed = false;
  /** Version already announced this session, so reconnect replays don't re-toast it. */
  private announcedVersion: string | null = null;

  /** All currently connected devices as a readonly signal. */
  readonly devices = this._devices.asReadonly();
  /** The order the user gave the devices, by serial; devices it doesn't name come after those it does. */
  readonly deviceOrder = signal<string[]>([]);
  readonly deviceCount = computed(() => Object.keys(this.devices()).length);

  /**
   * True once at least one full device state event has been received.
   * Components can use this to decide whether to show a loading state.
   */
  readonly ready = signal(false);

  /** Bumped when a device's whole state is (re)sent: a connect, or a rebuild after undo, redo or a restore. */
  readonly connectEpoch = signal(0);

  /** What can be undone or redone, as the backend last announced it. */
  readonly history = signal<{ canUndo: boolean; canRedo: boolean } | null>(null);
  /** The most recent physical button press or release, for pages that follow the panel live (the panel test). */
  readonly lastButton = signal<{ serial: string; button: number; pressed: boolean; at: number } | null>(null);
  /** The most recent physical move of a fader, knob or wheel, for pages that follow which control is used. */
  readonly lastAnalog = signal<{ serial: string; index: number; at: number } | null>(null);
  /** The steps each control that sends steps (a jog wheel, an encoder) turned since the page loaded, by device and control. */
  readonly turned = signal<Record<string, Record<number, number>>>({});
  /** The notifications showing now (or having a turn), and those waiting under one that shows, by id. */
  readonly alertsLit = signal<{ showing: string[]; waiting: string[] }>({ showing: [], waiting: [] });

  /** Whether each integration that holds a connection has one now, by its settings tab's name; null until the backend said. */
  readonly integrationStatus = signal<Record<string, boolean> | null>(null);

  readonly connected = signal(false);
  readonly reconnecting = signal(false);
  readonly lastError = signal<string | null>(null);

  constructor() {
    this.connect();
  }

  snapshotFor(serial: () => (string | null | undefined)): Signal<DeviceSnapshotDto | null> {
    return computed(() => {
      const s = serial();
      return s ? this._devices()[s] : null;
    });
  }

  /**
   * Optimistically update a device's profile list. The backend has no
   * "profiles changed" WS event, so create/delete mutations patch the local
   * snapshot directly to keep the UI in sync immediately.
   */
  patchProfiles(serial: string, fn: (profiles: string[]) => string[]): void {
    this._devices.update(patch(serial, d => ({ ...d, profiles: fn(d.profiles ?? []) })));
  }

  /** Optimistically reflect a profile rename: update the list and the current-profile pointer. */
  patchProfileRename(serial: string, oldName: string, newName: string): void {
    this._devices.update(patch(serial, d => ({
      ...d,
      profiles: (d.profiles ?? []).map(p => p === oldName ? newName : p),
      currentProfile: d.currentProfile === oldName ? newName : d.currentProfile,
    })));
  }

  // Own the websocket lifecycle to avoid missing early events before subscription.
  private connect(): void {
    if (this.destroyed) return;

    if (this.reconnectTimer) {
      clearTimeout(this.reconnectTimer);
      this.reconnectTimer = undefined;
    }

    this.reconnecting.set(this.socket !== null);
    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
    const url = `${protocol}//${window.location.host}/ws/events`;
    this.socket = new WebSocket(url);

    this.socket.onopen = () => {
      this.connected.set(true);
      this.reconnecting.set(false);
      this.lastError.set(null);
      // If the backend came back on a new version (e.g. after an auto-update), reload to swap the stale
      // frontend bundle for the matching one instead of running the old UI against the new backend.
      void this.versionGuard.checkOnConnect();
      // Devices arrive on this socket as one snapshot per connected device, so with none connected (no panel
      // plugged in, or on Linux one that can't be opened without its udev rule) nothing ever arrives. Ask once,
      // so the page shows its "no devices yet" help instead of loading forever.
      this.http.get<DeviceDto[]>('/api/devices').subscribe({
        next: devices => {
          if (!devices.some(d => d.connected)) this.ready.set(true);
        },
        error: () => { /* the socket's own reconnect and the auth gate handle a failing backend */ },
      });
    };

    this.socket.onmessage = (event) => {
      if (typeof event.data !== 'string') {
        this.lastError.set('Received non-text websocket payload');
        return;
      }

      const parsed = this.tryParseEvent(event.data);
      if (parsed) {
        this.apply(parsed);
      }
    };

    this.socket.onclose = () => {
      this.connected.set(false);
      if (this.destroyed) return;
      // Already locked out: stop the reconnect loop — the socket will only be refused again until the
      // page is reloaded (the auth gate tells the user to reopen from the tray, which reloads).
      if (this.auth.unauthenticated()) return;

      this.reconnecting.set(true);
      // The UI is populated entirely from this socket, so a rejected handshake would otherwise spin
      // forever with no HTTP request to trip the auth gate. Probe the session explicitly to tell a
      // stale-cookie rejection (→ gate) apart from the backend merely restarting (→ keep reconnecting).
      this.verifySessionAfterDisconnect();
      this.reconnectTimer = setTimeout(() => this.connect(), 3000);
    };

    this.socket.onerror = () => {
      this.lastError.set('WebSocket transport error');
      this.socket?.close();
    };
  }

  /**
   * When the event socket closes we can't tell from the WebSocket alone whether the backend is
   * restarting or has rejected our session (the upgrade is refused at the HTTP layer, so the browser
   * only sees a failed socket). Probe a gated endpoint: a 401 is turned into the auth gate by the HTTP
   * interceptor; a network error (server down) or 200 is left to the normal reconnect.
   */
  private verifySessionAfterDisconnect(): void {
    this.http.get('/api/auth/status', { responseType: 'text' })
      .subscribe({ error: () => { /* the 401 interceptor raises the gate; nothing to do here */ } });
  }

  private tryParseEvent(raw: string): WsEventUnion | null {
    try {
      const data: unknown = JSON.parse(raw);
      if (this.isWsEvent(data)) return data as WsEventUnion;
      this.lastError.set('Received malformed websocket event payload');
      return null;
    } catch {
      this.lastError.set('Failed to parse websocket event JSON');
      return null;
    }
  }

  private isWsEvent(value: unknown): value is WsEvent {
    if (!value || typeof value !== 'object') return false;
    const event = value as Record<string, unknown>;
    if (typeof event['type'] !== 'string') return false;

    switch (event['type'] as WsEventUnion['type'] | true) {// Makes this fallthrough with undefined but fail on adding new items
      case 'device_connected':
      case 'device_snapshot':
      case 'device_disconnected':
      case 'device_removed':
      case 'device_order':
      case 'knob_rotate':
      case 'control_position':
      case 'virtual_function':
      case 'button_press':
      case 'device_renamed':
      case 'profile_switched':
      case 'lighting_changed':
      case 'visual_colors_changed':
      case 'assignment_changed':
      case 'banks_changed':
      case 'output_changed':
      case 'output_levels':
      case 'output_following':
      case 'bank_changed':
      case 'control_setting_changed':
      case 'new_version_available':
      case 'history_changed':
      case 'alerts_lit':
      case 'integration_status':
      case 'agent_requests':
      case 'settings_changed':
      case 'brightness_owner':
        return true;
      case true:
        return false;
    }
  }

  // ── Event application ──────────────────────────────────────────────────────

  private apply(event: WsEventUnion): boolean {
    switch (event.type) {
      case 'device_connected':
        this.updateDevice(event.deviceSnapshot);
        this.connectEpoch.update(n => n + 1);
        return true;
      case 'device_snapshot':
        this.updateDevice(event);
        return true;
      case 'device_disconnected': // it stays listed; the offline snapshot that follows draws it from its save
        this._devices.update(patch(event.serial, d => ({...d, connected: false, analogValues: d.analogValues.map(() => 0), outputLevels: {}, outputLights: {}, outputTexts: {}, outputFaces: {}})));
        return true;
      case 'device_removed':
        this._devices.update(ds => {
          const c = {...ds};
          delete c[event.serial];
          return c;
        });
        return true;

      case 'device_order':
        this.deviceOrder.set(event.serials);
        return true;

      case 'device_renamed':
        this._devices.update(patch(event.serial, d => ({...d, displayName: event.displayName})));
        return true;

      case 'profile_switched':
        this._devices.update(patch(event.serial, d => ({
          ...d,
          currentProfile: event.profileName,
          currentProfileSnapshot: event.profileSnapshot,
          baseLayerSnapshot: event.baseLayerSnapshot,
          activeBank: event.activeBank,
          lightingConfig: event.lightingConfig,
          dialColors: event.dialColors,
          sliderLabelColors: event.sliderLabelColors,
          sliderColors: event.sliderColors,
          logoColor: event.logoColor,
        })));
        return true;

      case 'lighting_changed':
        this._devices.update(patch(event.serial, d => ({
          ...d,
          lightingConfig: event.lightingConfig,
          dialColors: event.dialColors,
          sliderLabelColors: event.sliderLabelColors,
          sliderColors: event.sliderColors,
          logoColor: event.logoColor,
        })));
        return true;

      case 'visual_colors_changed':
        this._devices.update(patch(event.serial, d => ({
          ...d,
          dialColors: event.dialColors,
          sliderLabelColors: event.sliderLabelColors,
          sliderColors: event.sliderColors,
          logoColor: event.logoColor,
        })));
        return true;

      case 'output_levels':
        this._devices.update(patch(event.serial, d => ({...d, outputLevels: event.levels, outputLights: event.lights ?? {}, outputTexts: event.texts ?? {}, outputFaces: event.faces ?? {}})));
        return true;

      case 'bank_changed':
        this._devices.update(patch(event.serial, d => ({...d, activeBank: event.activeBank})));
        return true;

      case 'virtual_function':
        this._devices.update(patch(event.serial, d => ({...d, function: event.function})));
        return true;

      case 'output_following':
        this._devices.update(patch(event.serial, d => ({...d, outputFollowing: event.outputs ?? []})));
        return true;

      case 'banks_changed':
      case 'output_changed':
        this._devices.update(patch(event.serial, d => ({
          ...d,
          currentProfileSnapshot: event.profile === d.currentProfile ? patchControlExtras(d.currentProfileSnapshot, event) : d.currentProfileSnapshot,
          baseLayerSnapshot: d.baseLayerSnapshot && event.profile === d.baseLayerSnapshot.name
            ? patchControlExtras(d.baseLayerSnapshot, event) : d.baseLayerSnapshot,
        })));
        return true;

      case 'assignment_changed':
        // Patch whichever snapshot the change belongs to: the active profile and/or the base layer
        // (a base-layer command can be edited in place from its fallback chip).
        this._devices.update(patch(event.serial, d => ({
          ...d,
          currentProfileSnapshot: event.profile === d.currentProfile ? applyAssignment(d.currentProfileSnapshot, event) : d.currentProfileSnapshot,
          baseLayerSnapshot: d.baseLayerSnapshot && event.profile === d.baseLayerSnapshot.name
            ? applyAssignment(d.baseLayerSnapshot, event) : d.baseLayerSnapshot,
        })));
        return true;

      case 'knob_rotate':
        let analogValues = this.devices()[event.serial]?.analogValues;
        analogValues = analogValues ? [...analogValues] : [];
        analogValues[event.knob] = event.value;
        this._devices.update(patch(event.serial, d => ({
          ...d,
          analogValues,
        })));
        this.lastAnalog.set({ serial: event.serial, index: event.knob, at: Date.now() });
        if (event.ticks) {
          const ticks = event.ticks;
          this.turned.update(t => ({ ...t, [event.serial]: { ...t[event.serial], [event.knob]: (t[event.serial]?.[event.knob] ?? 0) + ticks } }));
        }
        return true;
      case 'control_position': // nobody moved it, so it isn't followed as an input
        this._devices.update(patch(event.serial, d => {
          const analogValues = [...d.analogValues];
          analogValues[event.index] = event.value;
          return { ...d, analogValues };
        }));
        return true;

      case 'control_setting_changed':
        this._devices.update(patch(event.serial, d => ({
          ...d,
          currentProfileSnapshot: event.profile === d.currentProfile ? applyKnobSetting(d.currentProfileSnapshot, event) : d.currentProfileSnapshot,
          baseLayerSnapshot: d.baseLayerSnapshot && event.profile === d.baseLayerSnapshot.name
            ? applyKnobSetting(d.baseLayerSnapshot, event) : d.baseLayerSnapshot,
        })));
        return true;

      case 'brightness_owner':
        this._devices.update(patch(event.serial, d => ({...d, brightnessOwner: event.owner})));
        return true;

      case 'new_version_available':
        this.announceNewVersion(event.version, event.url);
        return true;

      case 'history_changed':
        this.history.set({ canUndo: event.canUndo, canRedo: event.canRedo });
        return false;

      case 'integration_status':
        this.integrationStatus.set(event.connected);
        return false;

      case 'settings_changed':
        this.settings.settings.reload();
        return false;

      case 'agent_requests':
        this.agents.requests.set(event.requests);
        return false;

      case 'alerts_lit':
        this.alertsLit.set({ showing: event.showing ?? [], waiting: event.waiting ?? [] });
        return false;

      case 'button_press':
        this.lastButton.set({ serial: event.serial, button: event.button, pressed: event.pressed, at: Date.now() });
        return false;
    }
  }

  private updateDevice(event: DeviceSnapshotDto) {
    this._devices.update(ds => ({
      ...ds,
      [event.serial]: event,
    }));
    this.ready.set(true);
  }

  /**
   * Show the sticky "new version available" popup. On an installed Windows build the app can update
   * itself (the action runs the self-updater); elsewhere the action links to the download page.
   * Deduped by version per session so socket-reconnect replays don't re-toast — `force` bypasses that
   * (used by the manual debug check so it triggers every time).
   */
  announceNewVersion(version: string, url: string, force = false): void {
    if (!force && this.announcedVersion === version) {
      return;
    }
    this.announcedVersion = version;
    const canAutoUpdate = this.platform.autoUpdate();
    this.toasts.show('A new version is available', {
      sub: version,
      kind: 'info',
      timeout: 0,
      action: canAutoUpdate ? 'Update & restart' : 'Download',
      href: canAutoUpdate ? undefined : url,
      onAction: canAutoUpdate ? () => this.updates.updateToLatest() : undefined,
    });
  }

  /**
   * Debug: run an update check on demand. Surfaces the same new-version popup when a newer release
   * exists (forced, so repeated checks always show it), otherwise confirms the app is up to date.
   */
  async checkForUpdates(): Promise<void> {
    const pending = this.toasts.show('Checking for updates…', { kind: 'info', timeout: 0 });
    try {
      const result = await firstValueFrom(this.http.post<UpdateCheckResult>('/api/system/checkforupdate', {}));
      this.toasts.dismiss(pending);
      if (result.updateAvailable && result.version) {
        this.announceNewVersion(result.version, result.url ?? '', true);
      } else {
        this.toasts.show("You're on the latest version", { kind: 'success', timeout: 4000 });
      }
    } catch {
      this.toasts.dismiss(pending);
      this.toasts.show('Update check failed', { sub: 'Could not reach GitHub.', kind: 'error', timeout: 6000 });
    }
  }

  ngOnDestroy(): void {
    this.destroyed = true;

    if (this.reconnectTimer) {
      clearTimeout(this.reconnectTimer);
      this.reconnectTimer = undefined;
    }

    this.socket?.close();
    this.socket = null;
    this.connected.set(false);
    this.reconnecting.set(false);
  }
}

function patch(
  serial: string,
  updater: (d: DeviceSnapshotDto) => DeviceSnapshotDto,
): (devices: DeviceMap) => DeviceMap {
  return devices => devices[serial] ? {
    ...devices,
    [serial]: updater(devices[serial]),
  } : devices;
}

function applyAssignment(
  snapshot: ProfileSnapshotDto,
  event: WsAssignmentChangedEvent,
): ProfileSnapshotDto {
  switch (event.kind) {
    case 'dial':
      return {...snapshot, dialData: {...snapshot.dialData, [event.index]: event.commands}};
    case 'button':
      return {...snapshot, buttonData: {...snapshot.buttonData, [event.index]: event.commands}};
    case 'dblbutton':
      return {...snapshot, dblButtonData: {...snapshot.dblButtonData, [event.index]: event.commands}};
    case 'releasebutton':
      return {...snapshot, releaseButtonData: {...snapshot.releaseButtonData, [event.index]: event.commands}};
    case 'holdbutton':
      return {...snapshot, holdButtonData: {...snapshot.holdButtonData, [event.index]: event.commands}};
  }
}

function applyKnobSetting(
  snapshot: ProfileSnapshotDto,
  event: WsControlSettingChangedEvent,
): ProfileSnapshotDto {
  return {...snapshot, knobSettings: {...snapshot.knobSettings, [event.index]: event.settings}};
}

/** A profile snapshot with one control's banks or output setting replaced; null removes it. */
function patchControlExtras<T extends ProfileSnapshotDto | undefined>(snap: T, event: WsBanksChangedEvent | WsOutputChangedEvent): T {
  if (!snap) return snap;
  const key = String(event.index);
  if (event.type === 'banks_changed') {
    const banks = { ...(snap.banks ?? {}) };
    if (event.banks) banks[key] = event.banks; else delete banks[key];
    return { ...snap, banks };
  }
  const outputData = { ...(snap.outputData ?? {}) };
  if (event.output) outputData[key] = event.output; else delete outputData[key];
  return { ...snap, outputData };
}
