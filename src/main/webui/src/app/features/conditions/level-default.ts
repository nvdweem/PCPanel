import { IconName } from '../../ui';
import { OutputDefaultDto } from '../../models/generated/backend.types';
import { commandIcon } from '../commands/command-rows';

/** What a ring or motor fader shows by itself: "Spotify — Volume", with `name` what its action controls. */
export function levelDefault(d: OutputDefaultDto | undefined, name: string): { name: string; description?: string; icon: IconName } {
  if (d?.by === 'baseLayer') return { name: 'As in the base layer', description: 'What the base layer shows here', icon: 'layers' };
  if (d?.by !== 'action') return { name: "Its action's level", description: 'Such as a volume', icon: 'gauge' };
  const action = d.action as Record<string, unknown> | undefined;
  const volume = String(action?.['_type']).startsWith('volume.');
  const target = action?.['_type'] === 'volume.device' && !action['deviceId'] ? 'Default output' : name;
  return { name: `${target || 'Its action'} — ${volume ? 'Volume' : 'Level'}`, description: 'What its action controls', icon: commandIcon(action) ?? 'volume' };
}
