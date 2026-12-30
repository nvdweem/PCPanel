import { Command, OutputDefaultDto } from '../../models/generated/backend.types';
import { appKey } from './value-options.service';
import { Args, conditionOf, startOf, WHEN_ROWS } from './value-rows';

/** What a light that follows its action waits for, in words: "Media is playing", "OBS is streaming", else muted. */
export interface Followed { subject: string; state: string; }

const OBS_STATES: [RegExp, string][] = [
  [/RECORD_PAUSE|PAUSE_RECORD|RESUME_RECORD/, 'paused'], [/STREAM/, 'streaming'], [/RECORD/, 'recording'], [/VIRTUAL_CAM/, 'sending its virtual camera'],
  [/REPLAY/, 'keeping a replay buffer'],
];

/** `name` is what the control goes by, `follows` what the action's light follows, such as a Home Assistant entity. */
export function followed(action: Command | undefined, name: string, follows?: string): Followed {
  const a = action as Record<string, unknown> | undefined;
  switch (a?.['_type']) {
    case 'keyboard.media': return { subject: 'Media', state: a['button'] === 'stop' ? 'playing' : 'not playing' };
    case 'obs.action': return { subject: 'OBS', state: OBS_STATES.find(([re]) => re.test(String(a['action'])))?.[1] ?? 'busy' };
    case 'homeassistant.action': return { subject: follows || name, state: 'on' };
    case 'profile.switch': return { subject: String(a['profile'] || name), state: 'in use' };
    case 'profile.select-bank': return { subject: a['bank'] && !['next', 'previous', 'first'].includes(String(a['bank'])) ? `Bank ${a['bank']}` : name, state: 'in use' };
    case 'streamdeck.action': return { subject: name, state: 'on' };
    default: return { subject: name, state: 'muted' };
  }
}

/** The action a default comes from. */
export function actionOf(d: OutputDefaultDto | undefined): Command | undefined { return d?.by === 'action' || d?.by === 'bank' ? d.action : undefined; }

const OBS_ROWS: Record<string, string> = {
  paused: 'recording-paused', streaming: 'streaming', recording: 'recording', 'sending its virtual camera': 'camera', 'keeping a replay buffer': 'replay',
};

/**
 * What a control's actions make its light or color follow, as a condition that can be changed and stands on any control.
 * An action the list of conditions has nothing for gives one about the control it is on.
 */
export function followedCondition(actions: Command[], follows?: string): string {
  for (const action of actions) {
    const found = conditionFor(action as unknown as Record<string, unknown>, follows);
    if (found) return found;
  }
  return actions.length === 1 && followed(actions[0], '').state !== 'muted' ? 'panel.target.on' : 'panel.target.muted';
}

function conditionFor(a: Record<string, unknown>, follows?: string): string | undefined {
  const text = (key: string) => String(a[key] ?? '');
  switch (a['_type']) {
    case 'volume.process': case 'volume.process-mute': {
      const apps = ((a['processName'] ?? []) as string[]).filter(Boolean);
      // one process of an app, such as Discord's voice, has no condition of its own
      return apps.some(app => app.includes('|')) ? undefined : apps.map(app => is('audio.app-muted', { app: appKey(app) })).join(' || ') || undefined;
    }
    case 'volume.focus': case 'volume.focus-mute': return is('audio.focus-muted');
    case 'volume.device': case 'volume.device-mute': {
      const device = text('deviceId');
      return !device ? is('audio.output-muted') : device === 'defaultInput' ? is('audio.mic-muted') : is('audio.device-muted', { device });
    }
    case 'keyboard.media': return (a['apps'] as string[] | undefined)?.length ? undefined : is(a['button'] === 'stop' ? 'media.playing' : 'media.paused');
    case 'obs.set-source-volume': return named('obs.source-muted', { source: text('sourceName') });
    case 'obs.mute-source': return named('obs.source-muted', { source: text('source') });
    case 'obs.action': { const row = OBS_ROWS[followed(a as unknown as Command, '').state]; return row && is(`obs.${row}`); }
    case 'discord.mute': return !a['target'] || a['target'] === 'self' ? is('discord.muted') : undefined;
    case 'discord.self-deafen': return is('discord.deafened');
    case 'discord.selected-user-mute': return is('discord.selected-muted');
    case 'wavelink.change-level': case 'wavelink.change-mute': {
      const [id, mix] = [text('id1'), text('id2')];
      switch (a['commandType']) {
        case 'Channel': return named('wavelink.channel-muted', { channel: id });
        case 'Mix': return named('wavelink.channel-mix-muted', { channel: id, mix });
        case 'MixMaster': return named('wavelink.mix-muted', { mix: id });
        case 'Input': return named('wavelink.input-muted', { input: id });
        case 'Output': return named('wavelink.output-muted', { output: id });
        default: return undefined;
      }
    }
    case 'sonar.volume': case 'sonar.mute': return a['mix'] === 'both' ? undefined
      : named('sonar.mix-muted', { channel: text('channel').toLowerCase(), mix: a['mix'] === 'streaming' ? 'stream' : 'personal' });
    case 'homeassistant.action': return follows ? is('homeassistant.on', { entity: follows }) : undefined;
    case 'profile.switch': return a['profile'] ? is('pcpanel.profile', {}, text('profile')) : undefined;
    case 'profile.select-bank': return a['bank'] && !['next', 'previous', 'first'].includes(text('bank')) ? is('pcpanel.bank', {}, text('bank')) : undefined;
    default: return undefined;
  }
}

function named(key: string, args: Args): string | undefined { return Object.values(args).every(Boolean) ? is(key, args) : undefined; }
function is(key: string, args: Args = {}, value?: string): string {
  const start = startOf(WHEN_ROWS.find(r => r.key === key)!);
  return conditionOf({ ...start, args, value: value ?? start.value });
}
