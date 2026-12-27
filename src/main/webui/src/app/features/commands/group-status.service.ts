import { computed, inject, Injectable } from '@angular/core';
import { PlatformService } from '../../services/platform.service';
import { SettingsService } from '../../services/settings.service';
import { StatusKind } from '../../ui';
import { Integration } from './command-catalog';
import { ROW_GROUPS, RowGroupId } from './command-rows';
import { IntegrationDataService } from './integration-data.service';

export interface GroupStatus { status?: StatusKind; statusText?: string; offline?: boolean; unsupported?: boolean; }

/** Which integrations the lists of actions and values show, and how each is connected. */
@Injectable({ providedIn: 'root' })
export class GroupStatusService {
  private readonly integrations = inject(IntegrationDataService);
  private readonly platform = inject(PlatformService);
  private readonly settings = inject(SettingsService);

  /** The integrations that are switched on. */
  readonly statuses = computed(() => new Map<string, GroupStatus>(
    ROW_GROUPS.filter(g => g.integration && this.enabled(g.integration)).map(g => [g.id, this.status(g.integration!)])));

  /** Whether the rows of a group are listed: every group of the app's own, and the integrations that are switched on. */
  lists(group: string): boolean {
    return this.statuses().has(group) || !ROW_GROUPS.find(g => g.id === (group as RowGroupId))?.integration;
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
  private status(integration: Integration): GroupStatus {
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
