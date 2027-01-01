import { IconName } from '../../ui';

/** The icons offered for a control, with their names. tools/generate-agent-glyphs.py draws them for the backend's picture of a device. */
export const TEMPLATE_ICONS: [IconName, string][] = [
  ['play', 'Play'], ['pause', 'Pause'], ['square', 'Stop'], ['circle', 'Record'], ['rewind', 'Rewind'],
  ['fast-forward', 'Fast forward'], ['skip-back', 'Previous'], ['skip-forward', 'Next'], ['repeat', 'Loop'],
  ['chevron-up', 'Up'], ['chevron-down', 'Down'], ['chevron-left', 'Left'], ['chevron-right', 'Right'],
  ['chevrons-left', 'Back a bank'], ['chevrons-right', 'Forward a bank'], ['zoom-in', 'Zoom'], ['footprints', 'Foot switch'], ['search', 'Search'],
  ['mic', 'Microphone'], ['mic-off', 'Microphone off'], ['volume', 'Volume'], ['volume-x', 'Mute'],
  ['music', 'Music'], ['zap', 'Action'], ['star', 'Star'], ['settings', 'Settings'],
];
