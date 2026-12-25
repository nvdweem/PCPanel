import { computed, Injectable, signal } from '@angular/core';
import { httpResource } from '@angular/common/http';
import { AudioDevice, AudioSession } from '../../models/models';
import {
  DiscordStatusDto, DiscordUserDto, DiscordVoiceChannelDto, DisplayDto, HomeAssistantServerStatus, InstalledAppDto, ProcessDto, SonarStatusDto, StreamDeckDto, WaveLinkResponseDto,
} from '../../models/generated/backend.types';
import { PickerItem } from '../../ui';
import { knownRoles, roleLabel } from './app-ref';
import { safeResource } from '../../services/safe-resource';

export interface VoiceMeeterParams { name: string; params: string[]; }

/** The name the backend matches for the Windows System Sounds audio session (AudioSession.SYSTEM). */
const SYSTEM_SOUNDS = 'System Sounds';
const UNCONTROLLED_APPS = 'All apps without their own control';
const ALL_APPS = 'All apps';
const ALL_BUT_FOCUSED = 'All apps except the focused one';

/**
 * Live data sources for the command editor's dropdowns and pickers. Wraps the
 * backend integration endpoints as reactive httpResources so the action forms
 * can populate themselves without manual subscription management.
 */
@Injectable({ providedIn: 'root' })
export class IntegrationDataService {
  // Audio
  readonly audioDevices = safeResource(httpResource<AudioDevice[]>(() => '/api/audio/devices'));
  readonly outputDevices = safeResource(httpResource<AudioDevice[]>(() => '/api/audio/devices/output'));
  readonly inputDevices = safeResource(httpResource<AudioDevice[]>(() => '/api/audio/devices/input'));
  readonly sessions = safeResource(httpResource<AudioSession[]>(() => '/api/audio/sessions'));
  readonly processes = safeResource(httpResource<ProcessDto[]>(() => '/api/processes'));
  /** Apps that play sound from more than one of their processes: executable name → those processes' roles. */
  readonly sessionRoles = safeResource(httpResource<Record<string, string[]>>(() => '/api/audio/session-roles'));
  /** The installed apps, read once something asks for them ({@link loadInstalledApps}): listing them walks the disk. */
  private readonly installedAppsWanted = signal(false);
  readonly installedApps = safeResource(httpResource<InstalledAppDto[]>(() => this.installedAppsWanted() ? '/api/apps/installed' : undefined));

  // Monitors Turn displays off can switch on their own (DDC/CI)
  readonly displays = safeResource(httpResource<DisplayDto[]>(() => '/api/displays'));

  // OBS
  readonly obsScenes = safeResource(httpResource<string[]>(() => '/api/obs/scenes'));
  readonly obsSources = safeResource(httpResource<string[]>(() => '/api/obs/sources'));

  // Voicemeeter
  readonly vmBasic = safeResource(httpResource<VoiceMeeterParams[]>(() => '/api/voicemeeter/basic'));
  readonly vmAdvanced = safeResource(httpResource<VoiceMeeterParams[]>(() => '/api/voicemeeter/advanced'));
  readonly vmAdvancedButtons = safeResource(httpResource<VoiceMeeterParams[]>(() => '/api/voicemeeter/advanced-buttons'));

  // OSC / MQTT live status (the backend only reports a positive state when actually connected/listening)
  readonly oscStatus = safeResource(httpResource<{ enabled: boolean; listening: boolean }>(() => '/api/osc/status'));
  readonly mqttStatus = safeResource(httpResource<{ connected: boolean }>(() => '/api/settings/mqtt/status'));

  // Wave Link
  readonly waveLink = safeResource(httpResource<WaveLinkResponseDto>(() => '/api/wavelink/devices'));
  readonly waveLinkSettings = safeResource(httpResource<{ enabled: boolean }>(() => '/api/settings/wavelink'));
  readonly wlChannels = computed(() => this.waveLink.value()?.channels ?? []);
  readonly wlInputs = computed(() => this.waveLink.value()?.inputs ?? []);
  readonly wlMixes = computed(() => this.waveLink.value()?.mixes ?? []);
  readonly wlOutputs = computed(() => this.waveLink.value()?.outputs ?? []);

  // Discord (users = current voice-channel members + persisted "seen users" roster)
  readonly discordUsers = safeResource(httpResource<DiscordUserDto[]>(() => '/api/discord/users'));
  readonly discordChannels = safeResource(httpResource<DiscordVoiceChannelDto[]>(() => '/api/discord/voice-channels'));
  readonly discordStatus = safeResource(httpResource<DiscordStatusDto>(() => '/api/discord/status'));
  /** Green only when authenticated — that's when the voice commands actually work. */
  readonly discordConnected = computed(() => this.discordStatus.value()?.authenticated ?? false);

  // Home Assistant (servers carry their url so the action editor can link to HA's action builder)
  readonly haServers = safeResource(httpResource<HomeAssistantServerStatus[]>(() => '/api/homeassistant/servers'));
  readonly haStatus = safeResource(httpResource<{ connected: boolean }>(() => '/api/homeassistant/status'));
  readonly haConnected = computed(() => this.haStatus.value()?.connected ?? false);

  // SteelSeries Sonar (ready = the backend's poll found Sonar and read its mode, which it does while Sonar is enabled)
  readonly sonarStatus = safeResource(httpResource<SonarStatusDto>(() => '/api/sonar/status'));
  readonly sonarConnected = computed(() => this.sonarStatus.value()?.ready ?? false);
  /** First fetch only: a re-fetch keeps the last answer on screen instead of flashing "connecting". */
  readonly sonarLoading = computed(() => this.sonarStatus.status() === 'loading');

  // Stream Deck: the actions on its MCP Deck, read once something shows them ({@link refreshStreamDeck}), as asking starts
  // Stream Deck's MCP server
  private readonly streamDeckWanted = signal(false);
  readonly streamDeck = safeResource(httpResource<StreamDeckDto>(() => this.streamDeckWanted() ? '/api/streamdeck' : undefined));
  readonly streamDeckConnected = computed(() => this.streamDeck.value()?.state === 'ready');
  /** What to do next before Stream Deck's actions can be used; null when nothing, or not known yet. */
  readonly streamDeckNextStep = computed<string | null>(() => {
    const deck = this.streamDeck.value();
    switch (deck?.state) {
      case 'disabled': return 'Turn on Stream Deck in Settings → Stream Deck to choose from its actions.';
      case 'notInstalled': return 'Install Stream Deck 8.0 or newer to choose from its actions.';
      case 'notRunning': return 'Start the Stream Deck app to choose from its actions.';
      case 'deckOff': return 'In Stream Deck, open Preferences → AI and turn on Enable MCP Deck. Then put the actions you want here on it.';
      case 'unavailable': return 'Waiting for the Stream Deck app to answer.';
      case 'ready': return deck!.actions.length ? null : 'Put an action on the MCP Deck in Stream Deck and it shows up here.';
      default: return null;
    }
  });

  // ── Honest connection state (frontend-only) ─────────────────────────────────
  // OBS returns data ONLY while it is actually connected (empty otherwise), so
  // non-empty data is a reliable "connected" signal for it. Integrations whose
  // data outlives the connection report their state themselves, as a field on
  // the response. Voicemeeter lists its strips and buses only while it is
  // connected, so the same holds for it.
  readonly obsConnected = computed(() =>
    (this.obsScenes.value()?.length ?? 0) > 0 || (this.obsSources.value()?.length ?? 0) > 0);
  /**
   * Wave Link reports its own connection state: its lists outlive a disconnect (they keep naming the
   * targets a command is configured against), so a populated list is no evidence the connection is up.
   */
  readonly waveLinkConnected = computed(() => this.waveLink.value()?.connected ?? false);
  readonly voicemeeterConnected = computed(() => (this.vmAdvanced.value()?.length ?? 0) > 0);
  /** OSC is "connected" when its listen socket is actually bound. */
  readonly oscListening = computed(() => this.oscStatus.value()?.listening ?? false);
  /** MQTT broker connection state (Paho client). */
  readonly mqttConnected = computed(() => this.mqttStatus.value()?.connected ?? false);

  /** Process list as picker items (deduped, with real icons when present). System Sounds is an audio
   *  session rather than a process, so /api/processes never lists it — it is pinned on top explicitly
   *  so app-volume / app-mute can target it (the backend matches the "System Sounds" name). */
  readonly processItems = computed<PickerItem[]>(() => {
    const seen = new Set<string>();
    const out: PickerItem[] = [];
    for (const p of this.processes.value() ?? []) {
      if (!p.name || seen.has(p.name)) continue;
      seen.add(p.name);
      out.push({ key: p.name, label: p.name, icon: p.icon ?? null });
    }
    out.sort((a, b) => a.label.localeCompare(b.label));
    const sysIcon = (this.sessions.value() ?? []).find(s => s.title === SYSTEM_SOUNDS)?.icon ?? null;
    out.unshift({ key: SYSTEM_SOUNDS, label: SYSTEM_SOUNDS, icon: sysIcon });
    return out;
  });

  /** App targets for App volume / App mute: the app groups (must match EverythingElse.TOKEN, FOCUS_TOKEN and ALL_TOKEN) and the running apps. */
  readonly volumeTargetItems = computed<PickerItem[]>(() =>
    [{ key: ALL_APPS, label: ALL_APPS, sub: 'GROUP' }, { key: UNCONTROLLED_APPS, label: UNCONTROLLED_APPS, sub: 'GROUP' }, { key: ALL_BUT_FOCUSED, label: ALL_BUT_FOCUSED, sub: 'GROUP' },
     ...this.processItems().flatMap(item => [item, ...this.roleItems(item)])]);

  /** One target per process role of an app that plays sound from several (the backend matches `name|role`, AppRef). */
  private roleItems(item: PickerItem): PickerItem[] {
    const seen = Object.entries(this.sessionRoles.value() ?? {}).find(([name]) => name.toLowerCase() === item.key.toLowerCase())?.[1] ?? [];
    const roles = [...new Set([...knownRoles(item.key), ...seen])];
    return roles.map(role => ({ key: `${item.key}|${role}`, label: item.label, icon: item.icon, sub: roleLabel(item.key, role).toUpperCase() }));
  }

  /** Audio devices as picker items, tagged OUTPUT/INPUT. */
  readonly deviceItems = computed<PickerItem[]>(() =>
    (this.audioDevices.value() ?? []).map(d => ({
      key: d.id, label: d.name, sub: d.output ? 'OUTPUT' : d.input ? 'INPUT' : undefined,
    })));

  /** Wall-clock time of the last process-list fetch, for {@link refreshProcesses}. */
  private lastProcessRefresh = 0;

  /**
   * Re-reads the running-application list, for callers that are about to show it.
   *
   * httpResource fetches once and then caches for the lifetime of this service — and the service is
   * `providedIn: 'root'`, so that lifetime is the whole page. Nothing else re-fetched it, which is why the
   * app picker showed the list as it was when the page was opened: start a program, open "Add app", and it
   * isn't there. Closing and reopening PCPanel appeared to be the fix only because that reopens the UI, and
   * a fresh page re-fetches (#151).
   *
   * Throttled, because opening a picker is a click and the list is a subprocess call on the backend.
   */
  refreshProcesses(): void {
    const now = Date.now();
    if (now - this.lastProcessRefresh < 1000) return;
    this.lastProcessRefresh = now;
    this.processes.reload();
    this.sessionRoles.reload();
  }

  /** Fetches the installed apps unless they already are. */
  wantInstalledApps(): void {
    this.installedAppsWanted.set(true);
  }

  /** Fetches the installed apps the first time, and re-reads them when asked again (the backend caches the list briefly). */
  loadInstalledApps(): void {
    if (this.installedAppsWanted()) {
      this.installedApps.reload();
    } else {
      this.installedAppsWanted.set(true);
    }
  }

  /** Wall-clock time of the last Sonar status fetch, for {@link refreshSonarStatus}. */
  private lastSonarRefresh = 0;

  /**
   * Re-reads Sonar's status for a view about to show it. The backend finds Sonar on a one-second poll, so a
   * status fetched once goes stale as soon as GG starts, stops, or the integration is switched on. Throttled
   * like {@link refreshProcesses}.
   */
  refreshSonarStatus(): void {
    const now = Date.now();
    if (now - this.lastSonarRefresh < 1000) return;
    this.lastSonarRefresh = now;
    this.sonarStatus.reload();
  }

  /** Reads the MCP Deck the first time, and again when asked again. */
  refreshStreamDeck(): void {
    if (this.streamDeckWanted()) {
      this.streamDeck.reload();
    } else {
      this.streamDeckWanted.set(true);
    }
  }

  /** Reload everything (call after a save that may change the lists). */
  reload(): void {
    this.audioDevices.reload();
    this.outputDevices.reload();
    this.inputDevices.reload();
    this.sessions.reload();
    this.processes.reload();
    this.sessionRoles.reload();
    this.installedApps.reload();
    this.displays.reload();
    this.obsScenes.reload();
    this.obsSources.reload();
    this.vmBasic.reload();
    this.vmAdvanced.reload();
    this.vmAdvancedButtons.reload();
    this.waveLink.reload();
    this.waveLinkSettings.reload();
    this.discordUsers.reload();
    this.discordStatus.reload();
    this.oscStatus.reload();
    this.mqttStatus.reload();
    this.haServers.reload();
    this.haStatus.reload();
    this.sonarStatus.reload();
    this.streamDeck.reload();
  }
}
