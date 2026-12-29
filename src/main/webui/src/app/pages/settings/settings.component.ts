import { ReportService } from '../../services/report.service';
import { ChangeDetectionStrategy, Component, computed, DestroyRef, effect, HostListener, inject, input, signal, untracked } from '@angular/core';
import { HistoryButtonsComponent } from '../../features/history/history-buttons.component';
import { OverlayModule } from '@angular/cdk/overlay';
import { RouterLink } from '@angular/router';
import { CdkDragDrop, DragDropModule, moveItemInArray } from '@angular/cdk/drag-drop';
import { firstValueFrom } from 'rxjs';
import { IntegrationSetupService } from '../../services/integration-setup.service';
import { HttpClient, httpResource, HttpErrorResponse } from '@angular/common/http';
import { SettingsService } from '../../services/settings.service';
import { AgentService } from '../../services/agent.service';
import { IntegrationDataService } from '../../features/commands/integration-data.service';
import { PlatformService } from '../../services/platform.service';
import { DebugService, DeviceTypeOverride, OsOverride } from '../../services/debug.service';
import { UpdateService } from '../../services/update.service';
import { AutostartService } from '../../services/autostart.service';
import { GnomeFocusService } from '../../services/gnome-focus.service';
import { LightingTraceService } from '../../services/lighting-trace.service';
import { DeviceStateService } from '../../services/device-state.service';
import { HistoryService } from '../../services/history.service';
import {
  CurveDefinition, DiscordSettings, SaveBackup, DiscordStatusDto, FocusVolumeOverride, FocusVolumeTarget, HomeAssistantServer, OverlayPosition, SettingsDto, SonarSettings,
  PlatformLimitsDto, WaveLinkSettings,
} from '../../models/generated/backend.types';
import {
  AppPickerComponent,
  ColorPickerComponent, IconComponent, IconName, ModalComponent, SegmentedComponent, SegmentOption,
  SelectComponent, SelectOption, SliderComponent, SpinnerComponent, StatusDotComponent, StatusKind, ToastService, ToggleComponent,
} from '../../ui';
import { CommandPickerComponent } from '../../features/commands/command-picker.component';
import { commandIcon } from '../../features/commands/command-rows';
import { commandTitle } from '../../features/commands/describe-command';
import { CommandFieldsComponent } from '../../features/commands/command-fields.component';
import { COMMAND_BY_TYPE, CommandDef } from '../../features/commands/command-catalog';
import { CurveEditorComponent } from '../../features/curves/curve-editor.component';
import { CurveGraphComponent } from '../../features/curves/curve-graph.component';
import { BUILT_IN_DEFAULTS, isBuiltIn } from '../../features/curves/curve.util';
import { OverlayPreviewRenderer, overlayPreviewStyle } from './overlay-preview';
import { PanelTestComponent } from '../../features/panel-test/panel-test.component';
import { AgentSettingsComponent } from '../../features/agents/agent-settings.component';
import { safeResource } from '../../services/safe-resource';

type Cmd = Record<string, any>;
/** Mirror SonarSettings' DEFAULT/MIN/MAX_UPDATES_PER_SECOND (6–25); the backend clamps as well. */
const SONAR_DEFAULTS: SonarSettings = { enabled: false, updatesPerSecond: 12 };
const WAVELINK_DEFAULTS: WaveLinkSettings = { enabled: false, focusVolumeRedirect: true, enforceControlledVolume: false, controlledVolumePercent: 100 };
const SONAR_MIN_RATE = 6;
const SONAR_MAX_RATE = 25;
/** Above this rate the Update rate row warns about SteelSeries GG's CPU use. */
const SONAR_HIGH_CPU_RATE = 20;

type TabId = 'general' | 'curves' | 'focusoverride' | 'obs' | 'voicemeeter' | 'wavelink' | 'discord' | 'osc' | 'mqtt' | 'homeassistant' | 'sonar' | 'streamdeck' | 'agents' | 'overlay' | 'debug';
interface TabDef { id: TabId; label: string; integration?: 'obs' | 'voicemeeter' | 'wavelink'; supported?: boolean; }

function sameAddress(a: string | null | undefined, b: string | null | undefined): boolean {
  const normalize = (v: string | null | undefined) => (v ?? '').trim().replace(/\/+$/, '').toLowerCase();
  return normalize(a) === normalize(b);
}

@Component({
  selector: 'app-settings',
  standalone: true,
  imports: [HistoryButtonsComponent, RouterLink, DragDropModule,
    IconComponent, StatusDotComponent, SpinnerComponent, ToggleComponent,
    SegmentedComponent, SliderComponent, ColorPickerComponent, ModalComponent, SelectComponent,
    OverlayModule, AppPickerComponent, CommandPickerComponent, CommandFieldsComponent,
    CurveEditorComponent, CurveGraphComponent, PanelTestComponent, AgentSettingsComponent,
  ],
  templateUrl: './settings.component.html',
  styleUrl: './settings.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SettingsComponent {
  private readonly settingsService = inject(SettingsService);
  private readonly agents = inject(AgentService);
  private readonly integrations = inject(IntegrationDataService);
  private readonly integrationSetup = inject(IntegrationSetupService);
  private readonly toast = inject(ToastService);
  private readonly report = inject(ReportService);
  private readonly http = inject(HttpClient);
  readonly platform = inject(PlatformService);
  readonly debug = inject(DebugService);
  readonly updates = inject(UpdateService);
  readonly autostart = inject(AutostartService);
  readonly gnomeFocus = inject(GnomeFocusService);
  readonly lightingTrace = inject(LightingTraceService);
  readonly state = inject(DeviceStateService);
  private readonly history = inject(HistoryService);

  readonly deviceOverrideOptions: SelectOption<DeviceTypeOverride>[] = [
    { value: '', label: 'Off — show real device' },
    { value: 'PCPANEL_PRO', label: 'PCPanel Pro' },
    { value: 'PCPANEL_RGB', label: 'PCPanel RGB' },
    { value: 'PCPANEL_MINI', label: 'PCPanel Mini' },
  ];

  readonly osOverrideOptions: SelectOption<OsOverride>[] = [
    { value: '', label: 'Real OS' },
    { value: 'windows', label: 'Windows' },
    { value: 'mac', label: 'macOS' },
    { value: 'linux', label: 'Linux' },
  ];

  readonly settings = this.settingsService.settings;

  /**
   * Placeholder the backend returns in place of a stored secret (obs/mqtt passwords, mqtt username,
   * Discord client secret, Home Assistant tokens) — must match {@code SecretMasking.MASK} on the Java
   * side. The real value is never sent to the browser; a field holding this is "configured". A save
   * that echoes it back (or sends blank) keeps the stored secret, so the user only ever types a value
   * to *change* it.
   */
  private readonly SECRET_MASK = '••••••••';

  /** Value to show in a secret input: blank when it's the mask (so the user types over an empty field). */
  secretValue(v: string | null | undefined): string {
    return v === this.SECRET_MASK ? '' : (v ?? '');
  }

  /** True when the field currently holds the mask, i.e. a secret is stored and hasn't been re-typed. */
  secretConfigured(v: string | null | undefined): boolean {
    return v === this.SECRET_MASK;
  }

  /** Placeholder for a secret input: a "configured" hint when a value is stored, else the given default. A stored
   *  secret is dropped when its server's address changes ({@code moved}), so it has to be typed again. */
  secretPlaceholder(v: string | null | undefined, fallback = '', moved = false): string {
    if (!this.secretConfigured(v)) return fallback;
    return moved ? 'Enter again for the new address' : 'Saved — leave blank to keep';
  }

  /** Whether the edited server differs from the saved one, as {@code SecretMasking} compares them. */
  obsMoved(s: SettingsDto): boolean {
    const saved = this.settings.value();
    return !!saved && !(sameAddress(s.obsAddress, saved.obsAddress) && sameAddress(s.obsPort, saved.obsPort));
  }

  mqttMoved(s: SettingsDto): boolean {
    const saved = this.settings.value()?.mqtt;
    return !!saved && !(sameAddress(s.mqtt.host, saved.host) && s.mqtt.port === saved.port && s.mqtt.secure === saved.secure);
  }

  haMoved(server: HomeAssistantServer): boolean {
    const saved = this.settings.value()?.homeAssistantServers?.find(o => o.id === server.id);
    return !!saved && !sameAddress(server.url, saved.url);
  }

  /** Replace any still-masked secret with '' so we never round-trip the mask as if it were a new value
   *  (the backend treats blank as "keep the stored secret", identical to sending the mask). */
  private stripSecretMask(v: string | null | undefined): string {
    return v === this.SECRET_MASK ? '' : (v ?? '');
  }

  /** The tab in the url: /settings/obs. */
  readonly tab = input<string>();
  readonly activeTab = computed<TabId>(() => this.allTabs.find(t => t.id === this.tab())?.id ?? 'general');
  readonly saving = signal(false);
  readonly confirmLeaveOpen = signal(false);

  readonly quitConfirmOpen = signal(false);
  /** Drives the Quit button and the post-shutdown overlay: idle → quitting → stopped. */
  readonly quitState = signal<'idle' | 'quitting' | 'stopped'>('idle');

  /** Local editable copy, seeded once from the resource (or when not dirty). */
  readonly local = signal<SettingsDto | null>(null);
  /** Unsaved edits in {@link local}. */
  readonly mainDirty = signal(false);
  /** Unsaved edits anywhere on this page; Save saves them all. */
  readonly dirty = computed(() => this.mainDirty() || this.wavelinkDirty() || this.sonarDirty() || this.discordDirty() || this.agents.dirty());

  /**
   * Backend-rendered overlay previews (the real renderer → PNG): the saved settings next to the local,
   * possibly unsaved, edits so a style change can be compared against what is currently in effect.
   */
  readonly savedOverlayPreview = new OverlayPreviewRenderer(this.http);
  readonly editedOverlayPreview = new OverlayPreviewRenderer(this.http);

  // OSC add-form fields
  readonly oscHost = signal('');
  readonly oscPort = signal('');

  // Home Assistant add-form fields
  readonly haName = signal('');
  readonly haUrl = signal('');
  readonly haToken = signal('');

  private readonly allTabs: TabDef[] = [
    { id: 'general', label: 'General' },
    { id: 'curves', label: 'Curves' },
    { id: 'focusoverride', label: 'Focus Override' },
    { id: 'overlay', label: 'Overlay' },
    { id: 'obs', label: 'OBS Studio', integration: 'obs' },
    { id: 'voicemeeter', label: 'Voicemeeter', integration: 'voicemeeter' },
    { id: 'wavelink', label: 'Wave Link', integration: 'wavelink' },
    { id: 'discord', label: 'Discord' },
    { id: 'osc', label: 'OSC' },
    { id: 'mqtt', label: 'MQTT' },
    { id: 'homeassistant', label: 'Home Assistant' },
    { id: 'sonar', label: 'SteelSeries Sonar' },
    { id: 'streamdeck', label: 'Stream Deck' },
    { id: 'agents', label: 'Agents (MCP)' },
    { id: 'debug', label: 'Debug' },
  ];

  /** All tabs shown; platform-specific ones flagged unsupported (shown disabled). */
  readonly tabs = computed<TabDef[]>(() => this.allTabs.map(t => ({ ...t, supported: this.tabSupported(t.id) })));

  tabSupported(id: TabId): boolean {
    if (id === 'voicemeeter') return this.platform.voicemeeterSupported();
    if (id === 'wavelink') return this.platform.waveLinkSupported();
    if (id === 'sonar') return this.platform.sonarSupported();
    if (id === 'streamdeck') return this.platform.streamDeckSupported();
    return true;
  }

  platformNote(id: TabId): string {
    if (id === 'voicemeeter') return 'Voicemeeter is only available on Windows.';
    if (id === 'wavelink') return 'Elgato Wave Link is only available on Windows and macOS.';
    if (id === 'sonar') return 'SteelSeries Sonar is only available on Windows.';
    if (id === 'streamdeck') return 'Elgato Stream Deck actions are only available on Windows.';
    return '';
  }

  /** Who can draw the overlay here: PCPanel, and the desktop as its own volume display (KDE Plasma). */
  private readonly overlayLook = safeResource(httpResource<{ pcpanel: boolean; desktop: boolean }>(() => '/api/overlay/look'));
  readonly desktopHasOverlay = computed(() => !!this.overlayLook.value()?.desktop);
  readonly pcpanelHasOverlay = computed(() => this.overlayLook.value()?.pcpanel ?? true);
  /** Whether PCPanel draws the overlay, so its position, size and colors count. */
  readonly overlayStylingSupported = computed(() => !this.desktopHasOverlay() || (this.pcpanelHasOverlay() && !this.local()?.overlayDrawnByDesktop));

  readonly scaleOptions: SegmentOption<boolean>[] = [
    { value: true, label: 'Log' },
    { value: false, label: 'Linear' },
  ];

  // Position grid in row-major order (top → bottom, left → right).
  readonly gridPositions: OverlayPosition[] = [
    'topLeft', 'topMiddle', 'topRight',
    'middleLeft', 'middleMiddle', 'middleRight',
    'bottomLeft', 'bottomMiddle', 'bottomRight',
  ];

  // Wave Link settings (not part of SettingsDto): enable + focus-control + controlled-volume options.
  readonly wavelinkSettings = safeResource(httpResource<WaveLinkSettings>(() => '/api/settings/wavelink'));
  /** The unsaved edits, on top of what the server has. */
  private readonly wavelinkEdits = signal<Partial<WaveLinkSettings>>({});
  readonly wavelinkDirty = computed(() => Object.keys(this.wavelinkEdits()).length > 0);
  readonly wavelink = computed(() => ({ ...WAVELINK_DEFAULTS, ...this.wavelinkSettings.value(), ...this.wavelinkEdits() }) as Required<WaveLinkSettings>);

  // SteelSeries Sonar settings (not part of SettingsDto): an enable switch and the update rate. Live connection
  // status comes from the shared integrations status endpoint, same as OBS/Wave Link/Discord.
  readonly sonarSettings = safeResource(httpResource<SonarSettings>(() => '/api/settings/sonar'));
  /** The unsaved edits, on top of what the server has. */
  private readonly sonarEdits = signal<Partial<SonarSettings>>({});
  readonly sonarDirty = computed(() => Object.keys(this.sonarEdits()).length > 0);
  readonly sonar = computed(() => ({ ...SONAR_DEFAULTS, ...this.sonarSettings.value(), ...this.sonarEdits() }) as Required<SonarSettings>);
  readonly sonarRateHigh = computed(() => this.sonar().updatesPerSecond > SONAR_HIGH_CPU_RATE);
  readonly sonarMinRate = SONAR_MIN_RATE;
  readonly sonarMaxRate = SONAR_MAX_RATE;
  readonly sonarTabStatus = computed<StatusKind>(() =>
    this.integrations.sonarConnected() ? 'ok' : this.integrations.sonarLoading() ? 'connecting' : 'idle');
  // Exposed for the template (the injected integrations service is private).
  readonly sonarStatusValue = computed(() => this.integrations.sonarStatus.value());

  // Exposed for the template (the injected integrations service is private).
  private readonly streamDeckState = computed(() => this.integrations.streamDeck.value()?.state);
  readonly streamDeckDeckOn = computed(() => this.streamDeckState() === 'ready');
  readonly streamDeckActions = this.integrations.streamDeckActions;
  readonly streamDeckLoading = computed(() => this.integrations.streamDeck.status() === 'loading');
  /** What the app itself still needs; what to do inside it is in the steps on the tab. */
  readonly streamDeckAppStep = computed(() =>
    ['notInstalled', 'notRunning', 'unavailable'].includes(this.streamDeckState() ?? '') ? this.integrations.streamDeckNextStep() : null);
  readonly streamDeckTabStatus = computed<StatusKind>(() =>
    this.integrations.streamDeckConnected() ? 'ok' : this.integrations.streamDeck.status() === 'loading' ? 'connecting' : 'idle');

  // Discord settings (not part of SettingsDto): enable + client id/secret, edited in a local draft; status comes from the live endpoint.
  readonly discordSettings = safeResource(httpResource<DiscordSettings>(() => '/api/settings/discord'));
  readonly discordDraft = signal<DiscordSettings | null>(null);
  readonly discordDirty = signal(false);
  readonly discordAuthorizing = signal(false);
  readonly discordTabStatus = computed<StatusKind>(() =>
    this.integrations.discordConnected() ? 'ok' : this.integrations.discordStatus.isLoading() ? 'connecting' : 'idle');
  // Exposed for the template (the injected integrations service is private).
  readonly discordStatusValue = computed(() => this.integrations.discordStatus.value());
  readonly discordUsersValue = computed(() => this.integrations.discordUsers.value() ?? []);
  readonly discordConnOpen = signal(false); // expander for the client id/secret/uri once connected

  // Font families the backend can actually render — the overlay font picker only offers these.
  readonly overlayFonts = safeResource(httpResource<string[]>(() => '/api/overlay/fonts'));
  readonly fontOptions = computed<SelectOption<string>[]>(() => {
    const fonts = this.overlayFonts.value() ?? [];
    // Render each option's label in its own family so the picker previews the font (the local browser
    // has the same system fonts the backend enumerates).
    return [this.platform.os() === 'linux' ? { value: '', label: 'Default' } : { value: '', label: 'Default (Segoe UI)', font: 'Segoe UI' }, ...fonts.map(f => ({ value: f, label: f, font: f }))];
  });

  readonly savedOverlayPreviewStyle = computed(() => overlayPreviewStyle(this.settings.value()));
  readonly editedOverlayPreviewStyle = computed(() => overlayPreviewStyle(this.local()));

  constructor() {
    // Seed the editable copy the first time real settings arrive, or whenever the
    // server snapshot changes while we are not mid-edit (e.g. after a reload).
    effect(() => {
      const v = this.settings.value();
      if (!v) return;
      untracked(() => {
        if (this.local() && this.mainDirty()) return;
        this.local.set(structuredClone(v));
      });
    });

    // An undo or redo replaced the configuration: show it, unless there are unsaved edits here.
    effect(() => {
      if (!this.history.applied()) return;
      untracked(() => {
        if (!this.mainDirty()) this.settings.reload();
        this.backups.reload();
      });
    });

    // An integration was switched in the welcome or update dialog, shown over this page.
    let switched = this.integrationSetup.switched();
    effect(() => {
      const now = this.integrationSetup.switched();
      if (now === switched) return;
      switched = now;
      untracked(() => [this.wavelinkSettings, this.sonarSettings, this.discordSettings].forEach(r => r.reload()));
    });

    // Seed the Discord credential draft from the server, unless the user is mid-edit.
    effect(() => {
      const v = this.discordSettings.value();
      if (!v) return;
      untracked(() => {
        if (!this.discordDirty()) this.discordDraft.set({ ...v });
      });
    });

    // Live overlay previews: render the real overlay on the backend, debounced so dragging a slider
    // doesn't fire a request per tick. Guarantees the previews can't drift from what the on-screen
    // overlay actually draws. The saved pane only re-renders when the server snapshot changes.
    const overlayPreviewActive = computed(() => this.activeTab() === 'overlay' && this.overlayStylingSupported());
    effect(() => {
      const s = this.settings.value();
      if (s && overlayPreviewActive()) untracked(() => this.savedOverlayPreview.schedule(s));
    });
    effect(() => {
      const s = this.local();
      if (s && overlayPreviewActive()) untracked(() => this.editedOverlayPreview.schedule(s));
    });
    // The backend finds Sonar on a one-second poll, so while its tab is open the status is re-read every
    // couple of seconds: switching Sonar on, or starting and stopping GG, shows up without leaving the tab.
    let sonarTimer: ReturnType<typeof setInterval> | undefined;
    const stopSonarRefresh = () => {
      if (sonarTimer) {
        clearInterval(sonarTimer);
        sonarTimer = undefined;
      }
    };
    effect(() => {
      if (this.activeTab() === 'sonar' && this.platform.sonarSupported()) {
        untracked(() => {
          this.integrations.refreshSonarStatus();
          sonarTimer ??= setInterval(() => this.integrations.refreshSonarStatus(), 2000);
        });
      } else {
        stopSonarRefresh();
      }
    });
    // The rail's dot needs Stream Deck's state once; its tab follows it, so each step done in Stream Deck shows up.
    effect(onCleanup => {
      if (!this.platform.streamDeckSupported() || !this.settings.value()?.streamDeckEnabled) return;
      untracked(() => this.integrations.refreshStreamDeck());
      if (this.activeTab() !== 'streamdeck') return;
      const timer = setInterval(() => this.integrations.refreshStreamDeck(), 2000);
      onCleanup(() => clearInterval(timer));
    });
    inject(DestroyRef).onDestroy(() => {
      this.savedOverlayPreview.dispose();
      this.editedOverlayPreview.dispose();
      stopSonarRefresh();
    });
  }

  /** What this desktop can't detect (screens off, locking, notifications), shown next to the options that rely on it. */
  readonly limits = safeResource(httpResource<PlatformLimitsDto>(() => '/api/platform/limits'));

  /** Browser refresh / tab close: warn if there are unsaved edits (leaving for another page asks through canLeave()). */
  @HostListener('window:beforeunload', ['$event'])
  onBeforeUnload(e: BeforeUnloadEvent): void {
    if (this.dirty()) {
      e.preventDefault();
      e.returnValue = '';
    }
  }

  // ── status dots for integration tabs ───────────────────────────────────────
  tabStatus(integration: 'obs' | 'voicemeeter' | 'wavelink' | undefined): StatusKind | null {
    if (!integration) return null;
    // Honest state: green only with positive evidence of a live connection.
    if (integration === 'obs') {
      return this.integrations.obsConnected() ? 'ok' : this.integrations.obsScenes.isLoading() ? 'connecting' : 'idle';
    }
    if (integration === 'wavelink') {
      return this.integrations.waveLinkConnected() ? 'ok' : this.integrations.waveLink.isLoading() ? 'connecting' : 'idle';
    }
    return this.integrations.voicemeeterConnected() ? 'ok' : this.integrations.vmAdvanced.isLoading() ? 'connecting' : 'idle';
  }

  /** OSC tab dot: green when the listener is bound, else neutral (idle/connecting), like OBS. */
  readonly oscTabStatus = computed<StatusKind>(() =>
    this.integrations.oscListening() ? 'ok' : this.integrations.oscStatus.isLoading() ? 'connecting' : 'idle');

  /** MQTT tab dot: green when the broker is connected, else neutral, like OBS. */
  readonly mqttTabStatus = computed<StatusKind>(() =>
    this.integrations.mqttConnected() ? 'ok' : this.integrations.mqttStatus.isLoading() ? 'connecting' : 'idle');

  /** Home Assistant tab dot: green when any configured server is reachable. */
  readonly haTabStatus = computed<StatusKind>(() =>
    this.integrations.haConnected() ? 'ok' : this.integrations.haStatus.isLoading() ? 'connecting' : 'idle');

  /** Status dot shown in the left tab rail for every integration tab (null = no dot). */
  railStatus(id: TabId): StatusKind | null {
    switch (id) {
      case 'obs': return this.tabStatus('obs');
      case 'voicemeeter': return this.platform.voicemeeterSupported() ? this.tabStatus('voicemeeter') : 'disabled';
      case 'wavelink': return this.platform.waveLinkSupported() ? this.tabStatus('wavelink') : 'disabled';
      case 'discord': return this.discordTabStatus();
      case 'osc': return this.oscTabStatus();
      case 'mqtt': return this.mqttTabStatus();
      case 'homeassistant': return this.haTabStatus();
      case 'sonar': return this.platform.sonarSupported() ? this.sonarTabStatus() : 'disabled';
      case 'streamdeck': return this.platform.streamDeckSupported() ? this.streamDeckTabStatus() : 'disabled';
      case 'agents': return this.integrations.agentConnected() ? 'ok' : 'idle';
      default: return null;
    }
  }

  // ── generic field updates (immutable) ───────────────────────────────────────
  patch<K extends keyof SettingsDto>(key: K, value: SettingsDto[K]): void {
    const cur = this.local();
    if (!cur) return;
    this.local.set({ ...cur, [key]: value });
    this.mainDirty.set(true);
  }

  /** Coerce a raw input string to a number, falling back to a default. */
  num(raw: string, fallback = 0): number {
    const n = Number(raw);
    return Number.isFinite(n) ? n : fallback;
  }

  patchNum<K extends keyof SettingsDto>(key: K, raw: string, fallback = 0): void {
    this.patch(key, this.num(raw, fallback) as SettingsDto[K]);
  }

  // ── 'send only on change' maps onto the numeric sendOnlyIfDelta field ───────
  readonly sendOnlyOnChange = computed(() => (this.local()?.sendOnlyIfDelta ?? 0) > 0);
  setSendOnlyOnChange(on: boolean): void { this.patch('sendOnlyIfDelta', (on ? 1 : 0)); }

  // ── nested MQTT updates ─────────────────────────────────────────────────────
  patchMqtt<K extends keyof SettingsDto['mqtt']>(key: K, value: SettingsDto['mqtt'][K]): void {
    const cur = this.local();
    if (!cur) return;
    this.local.set({ ...cur, mqtt: { ...cur.mqtt, [key]: value } });
    this.mainDirty.set(true);
  }

  patchMqttNum<K extends keyof SettingsDto['mqtt']>(key: K, raw: string, fallback = 0): void {
    this.patchMqtt(key, this.num(raw, fallback) as SettingsDto['mqtt'][K]);
  }

  patchHa<K extends keyof SettingsDto['mqtt']['homeAssistant']>(
    key: K, value: SettingsDto['mqtt']['homeAssistant'][K],
  ): void {
    const cur = this.local();
    if (!cur) return;
    this.local.set({
      ...cur,
      mqtt: { ...cur.mqtt, homeAssistant: { ...cur.mqtt.homeAssistant, [key]: value } },
    });
    this.mainDirty.set(true);
  }

  // ── OSC send targets ────────────────────────────────────────────────────────
  addOscTarget(): void {
    const cur = this.local();
    if (!cur) return;
    const host = this.oscHost().trim();
    const port = this.num(this.oscPort());
    if (!host || port <= 0) return;
    this.local.set({ ...cur, oscConnections: [...(cur.oscConnections ?? []), { host, port }] });
    this.mainDirty.set(true);
    this.oscHost.set('');
    this.oscPort.set('');
  }

  removeOscTarget(i: number): void {
    const cur = this.local();
    if (!cur) return;
    this.local.set({ ...cur, oscConnections: (cur.oscConnections ?? []).filter((_, k) => k !== i) });
    this.mainDirty.set(true);
  }

  // ── Home Assistant servers ───────────────────────────────────────────────────
  private newServerId(): string {
    const c = (globalThis as { crypto?: { randomUUID?: () => string } }).crypto;
    return c?.randomUUID ? c.randomUUID() : `ha-${Math.random().toString(36).slice(2)}${Date.now().toString(36)}`;
  }

  addHaServer(): void {
    const cur = this.local();
    if (!cur) return;
    const name = this.haName().trim();
    const url = this.haUrl().trim();
    if (!name || !url) return;
    const server = { id: this.newServerId(), name, url, token: this.haToken().trim(), enabled: true };
    this.local.set({ ...cur, homeAssistantServers: [...(cur.homeAssistantServers ?? []), server] });
    this.mainDirty.set(true);
    this.haName.set('');
    this.haUrl.set('');
    this.haToken.set('');
  }

  /** The server actions without a chosen one use, marked once there is more than one. */
  readonly haDefaultServer = computed(() => {
    const servers = this.local()?.homeAssistantServers ?? [];
    return servers.length > 1 ? servers.find(s => s.enabled)?.id : undefined;
  });

  dropHaServer(ev: CdkDragDrop<unknown>): void {
    if (ev.previousIndex === ev.currentIndex) return;
    const list = [...(this.local()?.homeAssistantServers ?? [])];
    moveItemInArray(list, ev.previousIndex, ev.currentIndex);
    this.patch('homeAssistantServers', list);
  }

  removeHaServer(i: number): void {
    const cur = this.local();
    if (!cur) return;
    this.local.set({ ...cur, homeAssistantServers: (cur.homeAssistantServers ?? []).filter((_, k) => k !== i) });
    this.mainDirty.set(true);
  }

  patchHaServer<K extends 'name' | 'url' | 'token' | 'enabled'>(i: number, key: K, value: HomeAssistantServer[K]): void {
    const cur = this.local();
    if (!cur) return;
    const list = (cur.homeAssistantServers ?? []).map((s, k) => (k === i ? { ...s, [key]: value } : s));
    this.local.set({ ...cur, homeAssistantServers: list });
    this.mainDirty.set(true);
  }

  /** Live connection state for a saved server, from the status endpoint (null while unsaved/unknown). */
  haServerConnected(id: string): boolean {
    return (this.integrations.haServers.value() ?? []).some(s => s.id === id && s.connected);
  }

  // ── Wave Link settings ──────────────────────────────────────────────────────
  patchWavelink(patch: Partial<WaveLinkSettings>): void { this.wavelinkEdits.update(edits => ({ ...edits, ...patch })); }
  setWavelinkControlledPercent(pct: number): void {
    this.patchWavelink({ controlledVolumePercent: Math.max(0, Math.min(100, Math.round(pct || 0))) });
  }

  private async saveWavelink(): Promise<void> {
    const next = this.wavelink();
    await firstValueFrom(this.http.put<void>('/api/settings/wavelink', next));
    this.wavelinkSettings.set(next);
    this.wavelinkEdits.set({});
  }

  // ── Sonar settings ──────────────────────────────────────────────────────────
  patchSonar(patch: Partial<SonarSettings>): void { this.sonarEdits.update(edits => ({ ...edits, ...patch })); }

  private async saveSonar(): Promise<void> {
    const next = this.sonar();
    await firstValueFrom(this.http.put<void>('/api/settings/sonar', next));
    this.sonarSettings.set(next);
    this.sonarEdits.set({});
  }

  /** User-facing name for a Sonar mode id ('stream'/'classic' as reported by the status endpoint). */
  sonarModeLabel(mode: string | null | undefined): string {
    return mode === 'stream' ? 'Streamer' : mode === 'classic' ? 'Classic' : '';
  }

  // ── Discord settings ─────────────────────────────────────────────────────────
  patchDiscord<K extends keyof DiscordSettings>(key: K, value: DiscordSettings[K]): void {
    const cur = this.discordDraft();
    if (!cur) return;
    this.discordDraft.set({ ...cur, [key]: value });
    this.discordDirty.set(true);
  }

  private async saveDiscord(): Promise<void> {
    const dto = this.discordDraft();
    if (!dto) return;
    await firstValueFrom(this.http.put<void>('/api/settings/discord', { ...dto, clientSecret: this.stripSecretMask(dto.clientSecret) }));
    this.discordDirty.set(false);
    this.discordSettings.reload();
  }

  /**
   * Persist the credentials and start the authorize flow. The backend returns immediately (the flow waits
   * for you to approve a consent popup inside Discord), so we poll the status until it reports authenticated.
   */
  authorizeDiscord(): void {
    const cur = this.discordDraft();
    if (!cur || this.discordAuthorizing()) return;
    // Authorizing implies enabling — persisting the token fires a settings event, and leaving Discord
    // disabled there would tear down the very connection we're authorizing.
    const dto: DiscordSettings = { ...cur, enabled: true };
    this.discordDraft.set(dto);
    this.discordAuthorizing.set(true);
    this.http.put<void>('/api/settings/discord', { ...dto, clientSecret: this.stripSecretMask(dto.clientSecret) }).subscribe({
      next: () => {
        this.discordDirty.set(false);
        this.discordSettings.reload();
        this.http.post('/api/discord/authorize', {}).subscribe({
          next: () => {
            this.toast.show('Approve the “PCPanel” popup inside Discord…', { kind: 'info' });
            this.pollDiscordAuth(0);
          },
          error: () => {
            this.discordAuthorizing.set(false);
            this.toast.show('Could not start Discord authorization', { kind: 'error' });
          },
        });
      },
      error: () => {
        this.discordAuthorizing.set(false);
        this.toast.show('Could not save Discord settings', { kind: 'error' });
      },
    });
  }

  /** Poll status (~every 1.5s, up to ~4 min) until authenticated, while the user approves the Discord popup. */
  private pollDiscordAuth(attempt: number): void {
    this.http.get<DiscordStatusDto>('/api/discord/status').subscribe({
      next: st => {
        this.integrations.discordStatus.reload();
        if (st.authenticated) {
          this.discordAuthorizing.set(false);
          this.integrations.discordUsers.reload();
          this.toast.show('Discord connected', { kind: 'success' });
        } else if (attempt >= 160) {
          this.discordAuthorizing.set(false);
          this.toast.show('Discord not authorized yet — approve the popup in Discord, then try again', { kind: 'warn' });
        } else {
          setTimeout(() => this.pollDiscordAuth(attempt + 1), 1500);
        }
      },
      error: () => {
        if (attempt >= 160) this.discordAuthorizing.set(false);
        else setTimeout(() => this.pollDiscordAuth(attempt + 1), 1500);
      },
    });
  }

  /** Remove the stored authorization and disconnect, so the user can re-authorize cleanly. Keeps the client id/secret. */
  signOutDiscord(): void {
    this.http.post('/api/discord/sign-out', {}).subscribe({
      next: () => {
        this.discordAuthorizing.set(false);
        this.integrations.discordStatus.reload();
        this.integrations.discordUsers.reload();
        this.discordConnOpen.set(true); // reveal the credential fields so they can re-authorize at once
        this.toast.show('Discord credentials removed — you can authorize again', { kind: 'info' });
      },
      error: () => this.toast.show('Could not remove Discord credentials', { kind: 'error' }),
    });
  }

  // ── Focus Volume overrides ───────────────────────────────────────────────────
  // Each override is a rule: when one of its source apps has focus, the focused-app volume dial drives
  // the rule's targets (any volume command — process / device / Wave Link / OBS / …) instead. The target
  // editors reuse the same command picker + field editor as the control page, so a target can be anything
  // the app can set a volume on.

  /** Command types not offered as override targets: Brightness reads the live control position rather than
   *  a fed value, so a synthesized focus value can't drive it (it stays available on the control page). */
  readonly focusTargetExclude = ['device.brightness'];

  /** Source apps available to pick (running processes), shared with the command editor's app picker. */
  readonly processItems = computed(() => this.integrations.processItems());
  /**
   * Re-reads the running-application list before the picker shows it: the list is fetched once per page
   * load and cached, so without this it shows whatever was running when the page opened (#151).
   */
  refreshProcesses(): void { this.integrations.refreshProcesses(); }
  /** Which target's editor is expanded, keyed "{ruleIdx}:{targetIdx}"; null = all collapsed. */
  readonly fvExpanded = signal<string | null>(null);
  /** Which rule's "add source app" picker overlay is open (rule index), or null. */
  readonly fvAppsOpen = signal<number | null>(null);

  /** While a rule's "detect focused app" countdown is running: its rule index, else null. */
  readonly fvDetecting = signal<number | null>(null);
  /** Seconds left on the detect countdown (gives you time to alt-tab to the target window). */
  readonly fvDetectCountdown = signal(0);

  // ── Curves ─────────────────────────────────────────────────────────────────
  /** Which curve's editor is open, by id; null = the list is collapsed. */
  readonly curveOpen = signal<string | null>(null);

  curves(): CurveDefinition[] { return this.local()?.curves ?? []; }

  curveIsBuiltIn(curve: CurveDefinition): boolean { return isBuiltIn(curve.id); }

  /** A built-in is back to its default when nothing about its shape differs from the shipped one. */
  curveIsDefault(curve: CurveDefinition): boolean {
    const shipped = BUILT_IN_DEFAULTS.find(d => d.id === curve.id);
    if (!shipped) return false;
    return (curve.mode ?? 'amount') === shipped.mode
      && curve.amount === shipped.amount
      && !(curve.points ?? []).length;
  }

  curveSummary(curve: CurveDefinition): string {
    if ((curve.mode ?? 'amount') === 'points') return `${(curve.points ?? []).length} points`;
    if (curve.amount === 0) return 'Linear';
    return `Amount ${curve.amount > 0 ? '+' : ''}${curve.amount}`;
  }

  toggleCurve(id: string): void { this.curveOpen.set(this.curveOpen() === id ? null : id); }

  updateCurve(next: CurveDefinition): void {
    this.patch('curves', this.curves().map(c => (c.id === next.id ? next : c)));
  }

  addCurve(): void {
    const id = `curve-${Date.now().toString(36)}`;
    const created: CurveDefinition = { id, name: 'New curve', mode: 'amount', amount: 25, points: [] };
    this.patch('curves', [...this.curves(), created]);
    this.curveOpen.set(id);
  }

  duplicateCurve(source: CurveDefinition): void {
    const id = `curve-${Date.now().toString(36)}`;
    const copy: CurveDefinition = { ...source, id, name: `${source.name ?? source.id} copy` };
    this.patch('curves', [...this.curves(), copy]);
    this.curveOpen.set(id);
  }

  /** The curve waiting on a confirmed delete; null when nothing is pending. */
  readonly curvePendingDelete = signal<CurveDefinition | null>(null);

  confirmRemoveCurve(): void {
    const curve = this.curvePendingDelete();
    if (!curve) return;
    this.patch('curves', this.curves().filter(c => c.id !== curve.id));
    if (this.curveOpen() === curve.id) this.curveOpen.set(null);
    this.curvePendingDelete.set(null);
  }

  /** Puts a retuned built-in back to the shape the app ships with. */
  resetCurve(curve: CurveDefinition): void {
    const shipped = BUILT_IN_DEFAULTS.find(d => d.id === curve.id);
    if (shipped) this.updateCurve({ ...shipped });
  }

  fvOverrides(): FocusVolumeOverride[] { return this.local()?.focusVolumeOverrides ?? []; }
  fvTargets(rule: FocusVolumeOverride): FocusVolumeTarget[] { return rule?.targets ?? []; }
  fvKey(ri: number, ti: number): string { return ri + ':' + ti; }

  private setFvOverrides(list: FocusVolumeOverride[]): void { this.patch('focusVolumeOverrides', list); }

  private updateFvRule(i: number, patch: Partial<FocusVolumeOverride>): void {
    this.setFvOverrides(this.fvOverrides().map((r, k) => (k === i ? { ...r, ...patch } : r)));
  }

  addFvRule(): void {
    this.setFvOverrides([...this.fvOverrides(), { sources: [], targets: [], includeSource: false }]);
  }

  removeFvRule(i: number): void {
    this.setFvOverrides(this.fvOverrides().filter((_, k) => k !== i));
  }

  setFvSources(i: number, sources: string[]): void { this.updateFvRule(i, { sources }); }
  setFvIncludeSource(i: number, on: boolean): void { this.updateFvRule(i, { includeSource: on }); }

  /**
   * Capture whichever app the OS reports as focused after a short countdown, and add its exe name as a
   * source. This is the reliable way to get the right source: the focused process isn't always the one
   * you'd guess — Steam's window is owned by steamwebhelper.exe, Electron/Discord by a helper, etc. The
   * countdown gives you time to alt-tab to the target window (focusing this UI would just capture the
   * browser).
   */
  detectFocusedSource(ruleIndex: number): void {
    if (this.fvDetecting() !== null) return;
    this.fvDetecting.set(ruleIndex);
    let n = 3;
    this.fvDetectCountdown.set(n);
    const tick = (): void => {
      n -= 1;
      if (n > 0) { this.fvDetectCountdown.set(n); setTimeout(tick, 1000); return; }
      this.http.get<{ liveFocusApplication?: string | null; focusUnavailableReason?: string | null }>('/api/focus-volume/diagnostics').subscribe({
        next: r => {
          const app = r.liveFocusApplication;
          const base = app ? app.split(/[\\/]/).pop() ?? '' : '';
          const cur = this.fvOverrides()[ruleIndex];
          if (base && cur && !(cur.sources ?? []).some(s => s.toLowerCase() === base.toLowerCase())) {
            this.setFvSources(ruleIndex, [...(cur.sources ?? []), base]);
            this.toast.show(`Added focused app: ${base}`, { kind: 'success' });
          } else if (!base) {
            // The backend knows *why* — on Linux that is usually "this desktop session has no API for it"
            // rather than anything the user did wrong. Say so instead of the bare failure (#151).
            this.toast.show(r.focusUnavailableReason ?? 'Could not read the focused app', { kind: 'error' });
          }
          this.fvDetecting.set(null);
        },
        error: () => { this.toast.show('Could not read the focused app', { kind: 'error' }); this.fvDetecting.set(null); },
      });
    };
    setTimeout(tick, 1000);
  }

  removeFvSource(i: number, app: string): void {
    this.setFvSources(i, (this.fvOverrides()[i]?.sources ?? []).filter(s => s !== app));
  }

  private setFvTargets(i: number, targets: FocusVolumeTarget[]): void { this.updateFvRule(i, { targets }); }

  /** Append a fresh instance of the chosen command type to rule i's targets, and expand it for editing. */
  addFvTarget(i: number, def: CommandDef): void {
    const targets = [...this.fvTargets(this.fvOverrides()[i]), { command: def.buildEmpty() as Cmd } as FocusVolumeTarget];
    this.setFvTargets(i, targets);
    this.fvExpanded.set(this.fvKey(i, targets.length - 1));
  }

  removeFvTarget(i: number, j: number): void {
    this.setFvTargets(i, this.fvTargets(this.fvOverrides()[i]).filter((_, k) => k !== j));
  }

  setFvTargetCommand(i: number, j: number, command: Cmd): void {
    this.setFvTargets(i, this.fvTargets(this.fvOverrides()[i]).map((t, k) => (k === j ? { command } as FocusVolumeTarget : t)));
  }

  toggleFvTarget(i: number, j: number): void {
    const key = this.fvKey(i, j);
    this.fvExpanded.set(this.fvExpanded() === key ? null : key);
  }

  fvTargetDef(t: FocusVolumeTarget): CommandDef | undefined {
    const type = (t?.command as Cmd)?.['_type'];
    return type ? COMMAND_BY_TYPE.get(type) : undefined;
  }
  fvTargetLabel(t: FocusVolumeTarget): string {
    return commandTitle(t?.command as Cmd, this.integrations) || 'Target';
  }
  fvTargetIcon(t: FocusVolumeTarget): IconName { return commandIcon(t?.command as Cmd) ?? 'volume'; }

  // ── New apps at their control's level ─────────────────────────────────────
  readonly newAppExceptionsOpen = signal(false);

  removeNewAppException(app: string): void {
    this.patch('newAppsAtDialLevelExceptions', (this.local()?.newAppsAtDialLevelExceptions ?? []).filter(a => a !== app));
  }

  // ── Panel test & start-up animation ───────────────────────────────────────
  readonly panelTestOpen = signal(false);

  previewStartupAnimation(): void {
    this.http.post<void>('/api/panel-test/startup-animation', {}).subscribe({
      error: () => this.toast.show('Could not play the animation', { kind: 'error' }),
    });
  }

  // ── Backups ────────────────────────────────────────────────────────────────
  readonly backups = safeResource(httpResource<SaveBackup[]>(() => '/api/settings/backups'));
  /** The backup waiting on a confirmed restore; null when nothing is pending. */
  readonly backupPendingRestore = signal<SaveBackup | null>(null);

  backupDate(ts: number): string { return new Date(ts).toLocaleString(); }
  backupSize(bytes: number): string { return `${Math.max(1, Math.round(bytes / 1024))} KB`; }

  restoreBackup(): void {
    const b = this.backupPendingRestore();
    if (!b) return;
    this.backupPendingRestore.set(null);
    this.http.post<void>(`/api/settings/backups/${encodeURIComponent(b.name)}/restore`, {}).subscribe({
      next: () => {
        this.discardEdits();
        this.settings.reload();
        [this.wavelinkSettings, this.sonarSettings, this.discordSettings].forEach(settings => settings.reload());
        this.backups.reload();
        this.toast.show('Backup restored', { kind: 'success' });
      },
      error: () => this.toast.show('Could not restore the backup', { kind: 'error' }),
    });
  }

  // ── save ────────────────────────────────────────────────────────────────────
  /** Copy of the settings with masked secrets replaced by '' — never send the mask back as a value. */
  private sanitizeSecrets(dto: SettingsDto): SettingsDto {
    return {
      ...dto,
      obsPassword: this.stripSecretMask(dto.obsPassword),
      mqtt: { ...dto.mqtt, username: this.stripSecretMask(dto.mqtt.username), password: this.stripSecretMask(dto.mqtt.password) },
      homeAssistantServers: (dto.homeAssistantServers ?? []).map(s => ({ ...s, token: this.stripSecretMask(s.token) })),
    };
  }

  private async saveMain(dto: SettingsDto): Promise<void> {
    await firstValueFrom(this.settingsService.updateSettings(this.sanitizeSecrets(dto)));
    this.mainDirty.set(false);
    this.settings.reload();
  }

  /** Saves what was changed, one part after the other; a part that fails keeps its edits, and those after it theirs. Tells whether all is saved. */
  async save(): Promise<boolean> {
    const dto = this.local();
    if (!dto || this.saving()) return false;
    this.saving.set(true);
    const openedWindow = dto.appWindow && !this.settings.value()?.appWindow;
    try {
      if (this.mainDirty()) await this.saveMain(dto);
      if (this.wavelinkDirty()) await this.saveWavelink();
      if (this.sonarDirty()) await this.saveSonar();
      if (this.discordDirty()) await this.saveDiscord();
      if (this.agents.dirty()) await this.agents.save();
      this.history.checkpoint(); // a saved settings form is one undo step
      this.history.refreshSoon();
      this.toast.show('Settings saved', { kind: 'success' });
      if (openedWindow) this.toast.show('PCPanel opened in its own window', { sub: 'You can close this tab.' });
      return true;
    } catch (e) {
      // a rejected value comes with the reason as plain text
      const reason = e instanceof HttpErrorResponse && e.status === 400 && typeof e.error === 'string' ? e.error : undefined;
      this.toast.show('Could not save settings', { kind: 'error', sub: reason });
      return false;
    } finally {
      this.saving.set(false);
      this.integrations.reload();
    }
  }

  // ── leave guard ──────────────────────────────────────────────────────────────
  /** Continues, or calls off, the navigation waiting on the unsaved changes dialog. */
  private answerLeave: ((leave: boolean) => void) | null = null;

  canLeave(): boolean | Promise<boolean> {
    if (!this.dirty()) return true;
    this.answerLeave?.(false);
    this.confirmLeaveOpen.set(true);
    return new Promise(resolve => this.answerLeave = resolve);
  }

  private closeLeave(leave: boolean): void {
    this.confirmLeaveOpen.set(false);
    this.answerLeave?.(leave);
    this.answerLeave = null;
  }

  openReport(): void { this.report.open(); }

  async saveAndLeave(): Promise<void> {
    if (await this.save()) this.closeLeave(true);
  }

  leaveWithoutSaving(): void {
    this.discardEdits();
    this.closeLeave(true);
  }

  private discardEdits(): void {
    this.mainDirty.set(false);
    this.wavelinkEdits.set({});
    this.sonarEdits.set({});
    this.discordDirty.set(false);
    this.agents.edit.set(null);
  }

  stayHere(): void { this.closeLeave(false); }

  // ── quit ──────────────────────────────────────────────────────────────────────
  /** Ask the backend to shut down. The server stops right after replying, so a completed POST and a
   *  network error (the socket dropping as it goes down) both mean "shutting down" — show the stopped
   *  overlay either way. */
  quitApp(): void {
    if (this.quitState() !== 'idle') return;
    this.quitConfirmOpen.set(false);
    this.quitState.set('quitting');
    this.http.post('/api/system/quit', {}).subscribe({
      next: () => this.quitState.set('stopped'),
      error: () => this.quitState.set('stopped'),
    });
  }
}
