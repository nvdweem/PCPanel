import { describeCondition, describeText } from './describe-value';
import { ValueOptionsService } from './value-options.service';

const LABELS: Record<string, string> = { 'light.office': 'Office', spotify: 'Spotify' };
const names = {
  argLabel: (spec: { id: string }, args: Record<string, string>) => LABELS[args[spec.id]] ?? args[spec.id] ?? '',
  valueLabel: (c: { value?: string }) => LABELS[c.value ?? ''] ?? c.value ?? '', unitOf: () => '%',
} as unknown as ValueOptionsService;

describe('a condition in words', () => {
  const cases: [string, string][] = [
    ["bank.name == 'Light'", 'Bank — Is Light'],
    ['audio.target.muted', 'Fader — Is muted'],
    ['!muted', 'Fader — Is not muted'],
    ["bank.name != 'Light'", 'Bank — Is not Light'],
    ["bank.name == 'Light' && !ha.entity.get('light.office').on", 'Bank is Light and Office is off'],
    ["audio.app.get('spotify') || focusApp.name == 'spotify'", 'Spotify has sound or focused app is Spotify'],
    ["focusApp.name == 'discord' || focusApp.name == 'Discord' || focusApp.name == 'konsole'", 'Focused app is discord or konsole'],
    ["(media.playing || media.paused) && audio.app.get('spotify').volume > 50", '(Media is playing or paused) and Spotify volume above 50 %'],
    ["bank.name == 'a && b'", 'Bank — Is a && b'],
    ['media.playing && raw >= 12', 'Media is playing and raw >= 12'],
    ['raw >= 12', 'raw >= 12'],
    ["apps.running.get('spotify') && apps.running.get('slack')", 'Spotify and slack — Are running'],
    ["apps.running.get('spotify') || apps.running.get('slack')", 'Spotify or slack — Is running'],
    ["!apps.running.get('spotify') && !apps.running.get('slack')", 'Spotify and slack — Are not running'],
    ["!apps.running.get('spotify') || !apps.running.get('slack')", 'Spotify or slack — Is not running'],
    ['true', 'Always'],
    ['', 'Own condition'],
  ];
  for (const [written, title] of cases) it(`${written || 'nothing'} is "${title}"`, () => expect(describeCondition(written, names, 's', 'Fader')).toBe(title));
});

describe('a text in short', () => {
  it('has every line', () => {
    expect(describeText('{{ bank.name }}\nMuted', names, 's')).toBe('Bank / “Muted”');
    expect(describeText("{{ bank.name }}\n{{ ha.entity.get('light.office').percent }}%", names, 's')).toBe('Bank / Office level');
    expect(describeText('{{ name }}\nVol {{ percent }}%', names, 's')).toBe('Name / Vol Level');
    expect(describeText('{{ raw }}', names, 's')).toBe('raw');
    expect(describeText('{{#if muted}}a{{/if}}', names, 's')).toBe('Own text');
  });
});
