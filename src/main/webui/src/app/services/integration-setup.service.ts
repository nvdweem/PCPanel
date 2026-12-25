import { computed, inject, Injectable, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { InstalledAppDto, SettingsDto } from '../models/generated/backend.types';
import { IntegrationDataService } from '../features/commands/integration-data.service';
import { PlatformService } from './platform.service';
import { SettingsService } from './settings.service';

/** The integrations, by the id of their section in Settings. */
export type IntegrationId = 'obs' | 'discord' | 'wavelink' | 'voicemeeter' | 'sonar' | 'streamdeck' | 'homeassistant' | 'mqtt' | 'osc';

interface IntegrationDef {
  id: IntegrationId;
  name: string;
  /** What it adds, in one line. */
  brings: string;
  /** Matches the name, executable (without .exe), window class or bundle of the app it works with; absent when there is no such app. */
  app?: RegExp;
}

/** `hint` is what still has to happen before it works; `setup` when that is done in its settings. */
export interface IntegrationState extends IntegrationDef {
  installed: InstalledAppDto | null;
  on: boolean;
  connected: boolean;
  hint: string | null;
  setup: boolean;
}

const DEFS: IntegrationDef[] = [
  { id: 'obs', name: 'OBS Studio', brings: 'Switch scenes, mute sources, start recording or streaming.', app: /^(obs|obs32|obs64|obs studio|com\.obsproject\.studio)$/i },
  { id: 'discord', name: 'Discord', brings: 'Mute, deafen and set how loud you hear each person.', app: /^(discord ?(ptb|canary)?|com\.discordapp\.discord)$/i },
  { id: 'wavelink', name: 'Wave Link', brings: 'Set the volume and mute of your channels and mixes.', app: /^(elgato[ .])?wave ?link$/i },
  { id: 'voicemeeter', name: 'Voicemeeter', brings: 'Set the levels and buttons of your strips and buses.', app: /^voicemeeter(pro|8|8x64)?(_x64)?( banana| potato)?$/i },
  { id: 'sonar', name: 'SteelSeries Sonar', brings: 'Set the volume and mute of Game, Chat, Media and your mic.', app: /^steelseries ?gg( ?client)?$/i },
  { id: 'streamdeck', name: 'Stream Deck', brings: 'Run Stream Deck actions, plugins included, from your buttons.', app: /^(elgato )?stream ?deck$/i },
  { id: 'homeassistant', name: 'Home Assistant', brings: '' },
  { id: 'mqtt', name: 'MQTT', brings: '' },
  { id: 'osc', name: 'OSC', brings: '' },
];

/** The settings field that switches an integration on, for those kept in the main settings. */
const SETTINGS_FLAG: Partial<Record<IntegrationId, 'obsEnabled' | 'voicemeeterEnabled' | 'streamDeckEnabled'>> = {
  obs: 'obsEnabled', voicemeeter: 'voicemeeterEnabled', streamdeck: 'streamDeckEnabled',
};

function matches(def: IntegrationDef, app: InstalledAppDto): boolean {
  return !!def.app && [app.name, app.exe?.replace(/\.exe$/i, '')].some(name => !!name && def.app!.test(name.trim()));
}

/** Which integrations there are, which of their apps are installed here, and switching them on and off. */
@Injectable({ providedIn: 'root' })
export class IntegrationSetupService {
  private readonly http = inject(HttpClient);
  private readonly settings = inject(SettingsService);
  private readonly platform = inject(PlatformService);
  private readonly data = inject(IntegrationDataService);

  /** Counts the switches that were saved, for pages holding their own copy of an integration's settings. */
  readonly switched = signal(0);

  /** False until it is known what this computer supports and what is switched on. */
  readonly known = computed(() => !!this.platform.os() && !!this.settings.current()
    && [this.data.waveLinkSettings, this.data.discordStatus, this.data.sonarStatus].every(r => r.status() !== 'loading'));

  /** Everything this computer supports. */
  readonly all = computed<IntegrationState[]>(() => {
    const apps = this.data.installedApps.value() ?? [];
    return DEFS.filter(def => this.supported(def.id)).map(def => {
      const on = this.isOn(def.id);
      const connected = this.isConnected(def.id);
      return {
        ...def, on, connected,
        installed: apps.find(app => matches(def, app)) ?? null,
        ...(on && !connected ? this.nextStep(def.id) : { hint: null, setup: false }),
      };
    });
  });

  /** One save at a time, so a quick second switch builds on the first. */
  private saving: Promise<void> = Promise.resolve();
  private readonly unsaved: IntegrationId[] = [];

  /** Resolves to whether it was saved. */
  setOn(id: IntegrationId, on: boolean): Promise<boolean> {
    this.showOn(id, on);
    this.unsaved.push(id);
    const saved = this.saving.then(() => this.save(id, on)).then(() => true, () => false);
    this.saving = saved.then(ok => {
      if (ok) this.switched.update(n => n + 1);
      this.unsaved.shift();
      // The main settings hold several switches: reading them back waits for the last one, which would otherwise flip back.
      if (!SETTINGS_FLAG[id] || !this.unsaved.some(other => SETTINGS_FLAG[other])) this.reload(id);
    });
    return saved;
  }

  private async save(id: IntegrationId, on: boolean): Promise<void> {
    const flag = SETTINGS_FLAG[id];
    const url = flag ? '/api/settings' : `/api/settings/${id}`;
    const saved = await firstValueFrom(this.http.get<SettingsDto>(url));
    await firstValueFrom(this.http.put<void>(url, { ...saved, [flag ?? 'enabled']: on }));
  }

  /** Shows the new state while it is being saved. */
  private showOn(id: IntegrationId, on: boolean): void {
    const flag = SETTINGS_FLAG[id];
    const cur = this.settings.current();
    if (flag && cur) this.settings.settings.set({ ...cur, [flag]: on });
    const waveLink = this.data.waveLinkSettings.value();
    if (id === 'wavelink' && waveLink) this.data.waveLinkSettings.set({ ...waveLink, enabled: on });
    const discord = this.data.discordStatus.value();
    if (id === 'discord' && discord) this.data.discordStatus.set({ ...discord, enabled: on });
    const sonar = this.data.sonarStatus.value();
    if (id === 'sonar' && sonar) this.data.sonarStatus.set({ ...sonar, enabled: on });
  }

  private reload(id: IntegrationId): void {
    if (SETTINGS_FLAG[id]) this.settings.settings.reload();
    if (id === 'wavelink') { this.data.waveLinkSettings.reload(); this.data.waveLink.reload(); }
    if (id === 'discord') this.data.discordStatus.reload();
    if (id === 'sonar') this.data.sonarStatus.reload();
    if (id === 'streamdeck') this.data.refreshStreamDeck();
  }

  private supported(id: IntegrationId): boolean {
    switch (id) {
      case 'voicemeeter': return this.platform.voicemeeterSupported();
      case 'wavelink': return this.platform.waveLinkSupported();
      case 'sonar': return this.platform.sonarSupported();
      case 'streamdeck': return this.platform.streamDeckSupported();
      default: return true;
    }
  }

  private isOn(id: IntegrationId): boolean {
    const s = this.settings.current();
    switch (id) {
      case 'obs': return !!s?.obsEnabled;
      case 'voicemeeter': return !!s?.voicemeeterEnabled;
      case 'streamdeck': return !!s?.streamDeckEnabled;
      case 'osc': return !!s?.oscEnabled;
      case 'mqtt': return !!s?.mqtt?.enabled;
      case 'homeassistant': return !!s?.homeAssistantServers.some(server => server.enabled);
      case 'wavelink': return !!this.data.waveLinkSettings.value()?.enabled;
      case 'discord': return !!this.data.discordStatus.value()?.enabled;
      case 'sonar': return !!this.data.sonarStatus.value()?.enabled;
    }
  }

  private isConnected(id: IntegrationId): boolean {
    switch (id) {
      case 'obs': return this.data.obsConnected();
      case 'voicemeeter': return this.data.voicemeeterConnected();
      case 'streamdeck': return this.data.streamDeckConnected();
      case 'osc': return this.data.oscListening();
      case 'mqtt': return this.data.mqttConnected();
      case 'homeassistant': return this.data.haConnected();
      case 'wavelink': return this.data.waveLinkConnected();
      case 'discord': return this.data.discordConnected();
      case 'sonar': return this.data.sonarConnected();
    }
  }

  private nextStep(id: IntegrationId): { hint: string | null; setup: boolean } {
    switch (id) {
      case 'obs': return { hint: 'In OBS, open Tools → WebSocket Server Settings and turn the server on. Then enter its password here in PCPanel.', setup: true };
      case 'discord': return this.data.discordStatus.value()?.authorized
        ? { hint: 'Connects when Discord is running.', setup: false }
        : { hint: 'Connect your Discord account once; the steps are in its settings.', setup: true };
      case 'wavelink': return { hint: 'Connects when Wave Link is running.', setup: false };
      case 'voicemeeter': return { hint: 'Connects when Voicemeeter is running.', setup: false };
      case 'sonar': return { hint: 'Connects when SteelSeries GG is running with Sonar on.', setup: false };
      case 'streamdeck': return this.streamDeckStep();
      default: return { hint: null, setup: false };
    }
  }

  private streamDeckStep(): { hint: string | null; setup: boolean } {
    switch (this.data.streamDeck.value()?.state) {
      case 'notInstalled': return { hint: 'Needs Stream Deck 8.0 or newer.', setup: false };
      case 'notRunning': return { hint: 'Connects when the Stream Deck app is running.', setup: false };
      case 'deckOff': return { hint: 'In Stream Deck, open Preferences → AI and turn on Enable MCP Deck. Then put the actions you want on it.', setup: false };
      default: return { hint: 'Connecting to the Stream Deck app…', setup: false };
    }
  }
}
