import { Command, Commands } from '../../models/generated/backend.types';
import { COMMAND_BY_TYPE, COMMANDS } from './command-catalog';
import { commandLabel } from './command-rows';
import { appRefLabel } from './app-ref';
import { DEFAULT_INPUT, DEFAULT_INPUT_LABEL, DEFAULT_OUTPUT, DEFAULT_OUTPUT_LABEL } from './device-options.util';
import { formatCombo, parseCombo } from '../../ui/key-recorder/key-combo';
import type { IntegrationDataService } from './integration-data.service';

type Cmd = Record<string, any>;
type Describe = (c: Cmd, data: IntegrationDataService) => string;

// ── parts ────────────────────────────────────────────────────────────────────
/** The first two names of a list and how many follow: "firefox, Spotify +2". */
function names(list: (string | undefined)[]): string {
  const known = list.filter((n): n is string => !!n);
  return known.slice(0, 2).join(', ') + (known.length > 2 ? ` +${known.length - 2}` : '');
}

function apps(value: unknown): string {
  return Array.isArray(value) ? names(value.map(v => appRefLabel(String(v)).replace(APP_ID, '$1'))) : '';
}

/** A Flatpak app goes by its id, whose last part is its name: com.discordapp.Discord. */
const APP_ID = /^(?:com|org|net|io|app|dev|de|nl|me|eu)\.[\w-]+(?:\.[\w-]+)*\.([\w-]+)(?!\.exe)$/;

function mute(type: string | undefined): string {
  return type === 'unmute' ? 'Unmute ' : 'Mute ';
}

/** The label of the option a select field of the action's editor has for the value it holds. */
function optionLabel(c: Cmd, key: string): string {
  const field = COMMAND_BY_TYPE.get(c['_type'])?.fields.find(f => 'key' in f && f.key === key) as { options?: { value: any; label: string }[] } | undefined;
  return field?.options?.find(o => o.value === c[key])?.label ?? '';
}

/** The last part of a path, on any system. */
function baseName(path: string): string {
  return path.split(/[\\/]/).filter(Boolean).pop() ?? path;
}

function deviceName(data: IntegrationDataService, id: string | undefined): string | undefined {
  if (!id) return undefined;
  if (id === DEFAULT_INPUT) return DEFAULT_INPUT_LABEL;
  if (id === DEFAULT_OUTPUT) return DEFAULT_OUTPUT_LABEL;
  return (data.audioDevices.value() ?? []).find(d => d.id === id)?.name || undefined;
}

/** A device where a blank id is the default output; '' while the name of a chosen one isn't known. */
function deviceOrDefault(data: IntegrationDataService, id: string | undefined): string {
  return id ? deviceName(data, id) ?? '' : 'Default output';
}

function waveLinkName(data: IntegrationDataService, id: string | undefined): string | undefined {
  if (!id) return undefined;
  return [...data.wlChannels(), ...data.wlInputs(), ...data.wlMixes(), ...data.wlOutputs()].find(x => x.id === id)?.name || undefined;
}

/** What a Wave Link action changes: a channel, input, output or mix, or a channel in one mix. */
function waveLinkTarget(c: Cmd, data: IntegrationDataService): string {
  const name = waveLinkName(data, c['id1']);
  const mix = c['commandType'] === 'Mix' ? waveLinkName(data, c['id2']) : undefined;
  return name ? name + (mix ? ` in ${mix}` : '') : '';
}

/** A Discord member by display name; the username while the live list isn't loaded. */
function discordName(data: IntegrationDataService, username: string): string {
  return (data.discordUsers.value() ?? []).find(u => u.username === username)?.displayName || username;
}

function sonarChannel(c: Cmd): string {
  return optionLabel(c, 'channel') + (c['mix'] && c['mix'] !== 'monitoring' ? ` in ${optionLabel(c, 'mix')}` : '');
}

function voicemeeterStrip(c: Cmd, data: IntegrationDataService): string {
  const prefix = c['ct'] === 'BUS' ? 'Output ' : 'Input ';
  const index = c['index'] ?? 0;
  return (data.vmAdvanced.value() ?? []).filter(g => g.name.startsWith(prefix))[index]?.name ?? prefix + (index + 1);
}

/** The program a command line starts, without its folder, and what it gets: "backup.sh --all". */
function commandLine(command: string): string {
  const line = command.trim().split('\n')[0].trim();
  const [, quoted, plain, rest] = /^(?:"([^"]+)"|(\S+))(.*)$/.exec(line) ?? [];
  const program = quoted ?? plain ?? '';
  return (program.includes('{{') ? program : baseName(program)) + (rest ?? '');
}

/** A program by the name of the app it belongs to. */
function programLabel(program: string, data: IntegrationDataService): string {
  const key = baseName(program).toLowerCase();
  return (data.runnableApps().find(a => a.key.toLowerCase() === key)?.label ?? baseName(program)).replace(/\.exe$/i, '');
}

/** What an *Open* action opens: an installed app by its name, a website without its scheme, anything else by its file name. */
function openTarget(target: string, data: IntegrationDataService): string {
  const installed = (data.installedApps.value() ?? []).find(a => a.target.toLowerCase() === target.toLowerCase());
  if (installed) return installed.name;
  if (/^https?:\/\//i.test(target)) return target.replace(/^https?:\/\//i, '').replace(/\/$/, '');
  if (/^[a-z][a-z0-9+.-]+:\/\//i.test(target)) return target;
  const file = baseName(target);
  // Launchers carry the app's id: firefox_firefox (snap), org.kde.konsole (Flatpak and the desktop's own).
  if (/\.desktop$/i.test(file)) return capital(file.replace(/\.desktop$/i, '').split('_').pop()!.split('.').pop()!.replaceAll('-', ' '));
  return file.replace(/\.(exe|lnk|url|app|appimage)$/i, '') || target;
}

function lowerFirst(text: string): string {
  return text.charAt(0).toLowerCase() + text.slice(1);
}

function capital(text: string): string {
  return text.charAt(0).toUpperCase() + text.slice(1);
}

/** `cover.living_room` as "living room". */
function entityName(id: string): string {
  return id.slice(id.indexOf('.') + 1).replaceAll('_', ' ');
}

/** A Home Assistant action's YAML in words: "Turn on desk lamp · 2700 K". The object it works on is left out where the service names it. */
function homeAssistant(yaml: unknown): string {
  const text = String(yaml ?? '');
  const service = /^\s*(?:-\s*)?(?:action|service):\s*["']?(\w+)\.(\w+)/m.exec(text);
  if (!service) return '';
  const at = /^([ \t]*(?:target:[ \t]*\{[ \t]*)?)(entity_id|area_id|device_id|label_id|floor_id):[ \t]*(.*)$/m.exec(text);
  const listed = at ? /^(?:[ \t]*-[ \t]*\S.*(?:\n|$))+/.exec(text.slice(at.index + at[0].length + 1))?.[0] : undefined;
  const ids = (at?.[3].trim() ? at[3] : listed ?? '').match(/[\w.]+/g) ?? [];
  // An id of a device says nothing to a person.
  const targets = at?.[2] === 'device_id' ? '' : names(ids.map(entityName));
  const [, domain, name] = service;
  const verb = name.replace(new RegExp(`_${domain}$`), '').replaceAll('_', ' ');
  const what = targets || (['turn on', 'turn off', 'toggle'].includes(verb) || name !== verb.replaceAll(' ', '_') ? domain.replaceAll('_', ' ') : '');
  // A dial's action is about the value it sets: "Desk lamp · brightness".
  const dialed = /^[ \t]+(\w+):[ \t]*["']?\{\{/m.exec(text)?.[1];
  if (dialed && targets) return `${capital(targets)} · ${dialed.replace(/_pct$/, '').replaceAll('_', ' ')}`;
  const value = homeAssistantValue(text);
  return capital(verb) + (what ? ` ${what}` : '') + (value ? ` · ${value}` : '');
}

/** The first fixed value in the action's data, which tells two actions on the same entity apart. */
function homeAssistantValue(yaml: string): string {
  const data = /^data:[ \t]*\n((?:[ \t]+.*(?:\n|$))+)/m.exec(yaml)?.[1] ?? '';
  for (const [, key, raw] of data.matchAll(/^[ \t]+(\w+):[ \t]*(\S.*?)[ \t]*$/gm)) {
    if (raw.includes('{{') || /_id$/.test(key)) continue;
    const value = raw.replace(/^(["'])(.*)\1$/, '$2');
    if (key === 'color_temp_kelvin') return `${value} K`;
    if (key.endsWith('_pct')) return `${value}%`;
    return `${key.replaceAll('_', ' ')} ${value}`;
  }
  return '';
}

/** The actions another action runs: the first by name and how many follow. */
function nested(value: Commands | null | undefined, data: IntegrationDataService): string {
  const list = value?.commands ?? [];
  return list.length ? commandTitle(list[0], data) + (list.length > 1 ? ` +${list.length - 1}` : '') : '';
}

const on = (what: string, where: string) => what ? `${what} — ${where}` : '';

// ── what each action does ────────────────────────────────────────────────────
/** One entry per action, '' where it has nothing chosen yet; null when the action's own name says it all. */
const DESCRIBE: Record<string, Describe | null> = {
  'volume.process': c => on(apps(c['processName']), 'Volume'),
  'volume.process-mute': c => { const n = apps(c['processName']); return n && mute(c['muteType']) + n; },
  'volume.focus': null,
  'volume.focus-mute': c => `${mute(c['muteType'])}focused app`,
  'volume.device': (c, data) => on(deviceOrDefault(data, c['deviceId']), 'Volume'),
  'volume.device-mute': (c, data) => { const n = deviceOrDefault(data, c['deviceId']); return n && mute(c['muteType']) + (c['deviceId'] && c['deviceId'] !== DEFAULT_INPUT ? n : lowerFirst(n)); },
  'volume.default-device': (c, data) => on(deviceName(data, c['deviceId']) ?? '', 'Default device'),
  'volume.default-device-toggle': (c, data) => on(names((c['devices'] ?? []).map((id: string) => deviceName(data, id))), 'Cycle default device'),
  'volume.default-device-advanced': (c, data) => on(c['name'] || names([...new Set(['mediaPb', 'mediaRec', 'communicationPb', 'communicationRec']
    .map(key => deviceName(data, c[key]) ?? (c[`${key}Name`] || undefined)))]), 'Default devices'),
  'volume.app-output': (c, data) => {
    const app = apps(c['processName']);
    const device = deviceOrDefault(data, c['device']);
    return app && device && `Send ${app} to ${c['device'] ? device : lowerFirst(device)}`;
  },
  'volume.choose-app': () => '',
  'volume.focus-to-dial': c => ({ toggle: 'Add or remove the focused app on a dial', add: 'Add the focused app to a dial', remove: 'Remove the focused app from a dial' } as Record<string, string>)[c['mode']] ?? '',

  'keyboard.media': c => {
    const key = optionLabel(c, 'button');
    const app = apps(c['apps']);
    return key && app ? `${key} — ${app}` : key;
  },
  // Typed text can be a password, so it is never shown.
  'keyboard.keystroke': c => {
    if (c['type'] === 'TEXT') return 'Type text';
    const { mods, key } = parseCombo(c['keystroke'] ?? '');
    const combo = formatCombo(mods, key.length === 1 ? key.toUpperCase() : key);
    return combo && `Press ${combo}`;
  },
  'program.shortcut': (c, data) => c['shortcut'] ? `Open ${openTarget(c['shortcut'], data)}` : '',
  'program.run': c => c['command']?.trim() ? `Run ${commandLine(c['command'])}` : '',
  'program.end-program': (c, data) => !c['specific'] ? 'End focused app' : c['apps']?.length ? `End ${(c['apps'] as string[]).map(a => programLabel(a, data)).join(', ')}` : '',
  // Copied text can be a password too.
  'clipboard.set': null,
  'display.off': (c, data) => {
    const ids: string[] = c['displays'] ?? [];
    if (!ids.length) return 'Turn all displays off';
    const chosen = names(ids.map(id => (data.displays.value() ?? []).find(d => d.id === id)?.name));
    return chosen && `Turn ${chosen} off`;
  },
  'display.brightness': (c, data) => {
    const ids: string[] = c['displays'] ?? [];
    if (!ids.length) return 'Brightness of all monitors';
    const chosen = names(ids.map(id => (data.brightnessDisplays.value() ?? []).find(d => d.id === id)?.name));
    return chosen && `Brightness of ${chosen}`;
  },

  'profile.switch': c => on(c['profile'] ?? '', 'Switch profile'),
  'profile.select-bank': c => {
    switch (c['bank'] || 'first') {
      case 'next': return 'Next bank';
      case 'previous': return 'Previous bank';
      case 'first': return 'First bank';
      default: return `${c['bank']} — Select bank`;
    }
  },
  'dial.set-value': (c, data) => { const n = nested(c['commands'], data); return n && `${n} at ${Math.round(c['value'] ?? 0)}%`; },
  'device.show-controls': null,
  'device.show-virtual': (c, data) => { const name = data.virtualDevices().find(d => d.serial === c['device'])?.name; return name ? `Show ${name}` : ''; },
  'webui.open': null,
  'device.brightness': null,
  'analogbands.ranges': c => { const n = (c['bands'] ?? []).length; return n ? `Stepped switch — ${n} position${n === 1 ? '' : 's'}` : ''; },
  'analogbands.steps': (c, data) => {
    const up = nested(c['up'], data);
    const down = nested(c['down'], data);
    return on([up, down].filter((n, i, all) => n && all.indexOf(n) === i).join(' / '), 'Per step');
  },
  'analogbands.change': (c, data) => on(nested(c['commands'], data), 'On change'),

  'output.http-request': c => c['url'] ? `HTTP ${String(c['method'] ?? '').toUpperCase()} ${String(c['url']).replace(/^https?:\/\//i, '')}`.replace('  ', ' ') : '',
  'mqtt.publish': c => {
    const payload = String(c['payload'] ?? '').trim();
    const shown = payload && payload.length <= 20 && !/[\n{]/.test(payload) ? `: ${payload}` : '';
    return c['topic'] ? `${c['topic']}${shown} — MQTT` : '';
  },
  'osc.send': c => on(c['address'] ?? '', 'OSC'),

  'obs.set-source-volume': c => on(c['sourceName'] ?? '', 'OBS'),
  'obs.set-scene': c => on(c['scene'] ?? '', 'OBS'),
  'obs.mute-source': c => c['source'] ? `${mute(c['type'])}${c['source']} — OBS` : '',
  'obs.action': c => on(optionLabel(c, 'action'), 'OBS'),

  'com.getpcpanel.commands.command.CommandVoiceMeeterBasic': (c, data) => `${voicemeeterStrip(c, data)} ${optionLabel(c, 'dt')} — Voicemeeter`,
  'com.getpcpanel.commands.command.CommandVoiceMeeterBasicButton': (c, data) => `${voicemeeterStrip(c, data)} ${optionLabel(c, 'bt')} — Voicemeeter`,
  'voicemeeter.advanced': c => on(c['fullParam'] ?? '', 'Voicemeeter'),
  'voicemeeter.advanced-button': c => {
    if (!c['fullParam']) return '';
    return (c['bt'] === 'STRING' ? `Set ${c['fullParam']} to ${c['stringValue'] ?? ''}` : `${optionLabel(c, 'bt')} ${c['fullParam']}`) + ' — Voicemeeter';
  },

  'wavelink.change-level': (c, data) => on(waveLinkTarget(c, data), 'Wave Link'),
  'wavelink.change-mute': (c, data) => { const n = waveLinkTarget(c, data); return n && `${mute(c['muteType'])}${n} — Wave Link`; },
  'wavelink.main-output': (c, data) => on(waveLinkName(data, c['id']) || c['name'] || '', 'Wave Link main output'),
  'wavelink.add-focus-to-channel': (c, data) => { const n = waveLinkName(data, c['id']) || c['name']; return n ? `Add focus → ${n} — Wave Link` : ''; },

  'sonar.volume': c => on(sonarChannel(c), 'Sonar'),
  'sonar.mute': c => `${mute(c['muteType'])}${sonarChannel(c)} — Sonar`,

  'streamdeck.action': c => on(c['actionName'] ?? '', 'Stream Deck'),

  'discord.mute': (c, data) => `${mute(c['muteType'])}${!c['target'] || c['target'] === 'self' ? 'yourself' : discordName(data, c['target'])} — Discord`,
  'discord.self-deafen': c => `${c['muteType'] === 'unmute' ? 'Undeafen' : 'Deafen'} yourself — Discord`,
  'discord.volume': (c, data) => {
    // mic and output are your own; anything else is another member.
    if (!c['target'] || c['target'] === 'mic') return 'Mic — Discord';
    if (c['target'] === 'output') return 'Output — Discord';
    return `${discordName(data, c['target'])} — Discord`;
  },
  'discord.select-user': c => on(optionLabel(c, 'step'), 'Discord'),
  'discord.selected-user-volume': null,
  'discord.selected-user-mute': c => `${mute(c['muteType'])}selected member — Discord`,
  'discord.screen-share': c => {
    if (c['mode'] === 'FOCUS') return 'Share focused app — Discord';
    if (c['mode'] === 'PROCESS') { const n = apps(c['processName']); return n && `Share ${n} — Discord`; }
    return 'Share a screen — Discord';
  },
  'discord.toggle-video': null,
  'discord.join-voice': (c, data) => {
    const n = (data.discordChannels.value() ?? []).find(ch => ch.id === c['channelId'])?.name || c['channelName'];
    return n ? `Join ${n} — Discord` : '';
  },
  'discord.leave-voice': null,

  'homeassistant.action': c => on(homeAssistant(c['action']), 'Home Assistant'),
  'homeassistant.value': c => on(homeAssistant(c['action']), 'Home Assistant'),
};

// Every assignable command says what it does.
const missing = COMMANDS.filter(c => !(c.type in DESCRIBE));
if (missing.length) throw new Error(`No description for: ${missing.map(c => c.type).join(', ')}`);

/**
 * What a configured action does, by what it acts on: "Music — Wave Link", "Press Ctrl+M", "Run backup.sh". Names only the
 * backend knows (audio devices, Wave Link channels) come from the live lists. An action with nothing chosen yet, and one
 * whose name already says it all, has its name in the list of actions.
 */
export function commandTitle(cmd: Command | Cmd | null | undefined, data: IntegrationDataService): string {
  if (!cmd) return '';
  const type: string = (cmd as Cmd)['_type'] ?? '';
  return DESCRIBE[type]?.(cmd as Cmd, data) || commandLabel(cmd as Cmd) || type.split('.').pop() || 'Action';
}
