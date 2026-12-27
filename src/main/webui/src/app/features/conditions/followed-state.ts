import { Command, OutputDefaultDto } from '../../models/generated/backend.types';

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
