import { computed, inject, Injectable, signal, Signal, untracked, WritableSignal } from '@angular/core';
import { httpResource } from '@angular/common/http';
import { Sensor, StreamDeckActionDto, TemplateVariableDto } from '../../models/generated/backend.types';
import { DeviceStateService } from '../../services/device-state.service';
import { safeResource } from '../../services/safe-resource';
import { TemplateService } from '../../services/template.service';
import { PickerItem, SelectOption } from '../../ui';
import { IntegrationDataService } from '../commands/integration-data.service';
import { formatReading } from '../lighting/sensor-light-field.component';
import { Args, ArgSpec, fill, OneOf, WhenChoice, WhenRow } from './value-rows';

const HA_STATES = ['on', 'off', 'home', 'not_home', 'open', 'closed', 'playing', 'paused', 'idle', 'locked', 'unlocked'];
/** A level of the variable tree is read again when something asks for its choices this much later. */
const FRESH_MS = 5000;

interface Level { items: WritableSignal<TemplateVariableDto[] | null>; readAt: number; }

/** An app the way a template names it: lower case, without .exe. */
export function appKey(name: string): string {
  return (name.split(/[\\/]/).pop() ?? name).replace(/\.exe$/i, '').toLowerCase();
}

/** Options as the list of apps takes them. */
export function asItems(options: SelectOption<string>[]): PickerItem[] {
  return options.map(o => ({ key: o.value, label: o.label, icon: o.icon, group: o.group }));
}

/** Each app once, by the name a template has for it. */
function byName(apps: PickerItem[]): SelectOption<string>[] {
  const seen = new Map<string, SelectOption<string>>();
  for (const p of apps) {
    const key = appKey(p.key);
    if (!seen.has(key)) seen.set(key, { value: key, label: p.label.replace(/\.exe$/i, ''), icon: p.icon });
  }
  return [...seen.values()];
}

/**
 * What can be chosen for the parts of a condition or value, and what a choice is called. Lists are read when something
 * first asks for them, so a name shows as its id for a moment.
 */
@Injectable({ providedIn: 'root' })
export class ValueOptionsService {
  private readonly templates = inject(TemplateService);
  private readonly data = inject(IntegrationDataService);
  private readonly devices = inject(DeviceStateService);
  private readonly levels = new Map<string, Level>();

  private readonly sensorsWanted = signal(false);
  private readonly sensorList = safeResource(httpResource<Sensor[]>(() => this.sensorsWanted() ? '/api/sensors' : undefined));

  /** The apps that run or are installed, by the name a template has for them. */
  private readonly apps = computed(() => byName(this.data.knownApps()));
  private readonly runnable = computed(() => byName(this.data.runnableApps()));

  readonly appItems = computed<PickerItem[]>(() => this.runnable().map(a => ({ key: a.value, label: a.label, icon: a.icon })));

  /** A list is about to show: what may have changed is read again. */
  refresh(spec: ArgSpec | OneOf, args: Args, specs: ArgSpec[], serial: string): void {
    const from = typeof spec === 'string' ? spec : spec.from;
    if (from === 'apps' || from === 'players') this.data.refreshKnownApps();
    if (from === 'sensors') this.sensorsWanted() ? this.sensorList.reload() : this.sensorsWanted.set(true);
    if (typeof from === 'object') {
      const level = this.level(fill(from.catalog, args, specs), serial);
      if (Date.now() - level.readAt > FRESH_MS) this.read(fill(from.catalog, args, specs), serial, level);
    }
  }

  /** What can be chosen for one part. */
  argOptions(spec: ArgSpec, args: Args, specs: ArgSpec[], serial: string): SelectOption<string>[] {
    const chosen = args[spec.id];
    const options = this.listed(spec, args, specs, serial);
    return !chosen || options.some(o => o.value === chosen) ? options : [{ value: chosen, label: chosen }, ...options];
  }

  /** What a chosen part is called: "Spotify", "GPU load". */
  argLabel(spec: ArgSpec, args: Args, specs: ArgSpec[], serial: string): string {
    const chosen = args[spec.id];
    return !chosen ? '' : this.listed(spec, args, specs, serial).find(o => o.value.toLowerCase() === chosen.toLowerCase())?.label ?? chosen;
  }

  private listed(spec: ArgSpec, args: Args, specs: ArgSpec[], serial: string): SelectOption<string>[] {
    switch (spec.from) {
      case 'apps': return spec.many ? this.runnable() : this.apps();
      case 'topic': return [];
      case 'sensors': return this.sensors().map(s => ({ value: s.id, label: s.name, group: s.group, hint: formatReading(s) }));
      case 'controls': return this.controls(serial).map(c => ({ value: c.id, label: c.label }));
      default: {
        // a list inside a choice that is still to be made is empty
        if (specs.slice(0, specs.indexOf(spec)).some(s => spec.from !== s.from && (spec.from as { catalog: string }).catalog.includes(`{${s.id}}`) && !args[s.id])) return [];
        const items = this.level(fill(spec.from.catalog, args, specs), serial).items() ?? [];
        return items.filter(i => i.kind !== 'function').map(i => {
          const at = /get\((\d+)\)/.exec(i.insert)?.[1];
          return { value: spec.number && at !== undefined ? at : i.name, label: i.label || i.name };
        });
      }
    }
  }

  private sensors(): Sensor[] {
    if (!this.sensorsWanted()) queueMicrotask(() => this.sensorsWanted.set(true));
    return this.sensorList.value() ?? [];
  }

  /** The unit of what a number is compared with. */
  unitOf(c: WhenChoice): string {
    const form = c.row.form;
    if (form.kind !== 'number') return '';
    if (form.unit !== 'unit') return form.unit;
    return c.args['sensor'] ? this.sensors().find(s => s.id === c.args['sensor'])?.unit ?? '' : '';
  }

  /** The controls of a device as people know them, by the id a template has for each. */
  controls(serial: string): { id: string; index: number; label: string }[] {
    const d = this.devices.devices()[serial]?.descriptor;
    if (!d) return [];
    if (d.layout) return d.layout.items.map(i => ({ id: i.controlId, index: i.index, label: i.label }));
    const seen = new Set<number>();
    return [...d.analogInputs, ...d.digitalInputs].filter(i => !seen.has(i.index) && !!seen.add(i.index)).map(i => ({ id: i.id, index: i.index, label: i.label }));
  }

  /** The values one of which a condition names. */
  oneOf(row: WhenRow, args: Args, serial: string): SelectOption<string>[] {
    const from = row.form.kind === 'oneOf' ? row.form.from : null;
    const plain = (list: (string | undefined)[]) => [...new Set(list.filter((v): v is string => !!v))].map(v => ({ value: v, label: v }));
    const device = this.devices.devices()[serial];
    switch (from) {
      case 'profiles': return plain(device?.profiles ?? []);
      case 'banks': return plain(device?.currentProfileSnapshot?.bankOrder ?? []);
      case 'devices-out': return plain((this.data.outputDevices.value() ?? []).map(d => d.name));
      case 'devices-in': return plain((this.data.inputDevices.value() ?? []).map(d => d.name));
      case 'apps': return this.data.knownApps().map(a => ({ value: a.key.replace(/\.exe$/i, ''), label: a.label.replace(/\.exe$/i, ''), icon: a.icon }));
      case 'players': return this.apps().map(a => ({ ...a, value: a.label }));
      case 'scenes': return plain(this.data.obsScenes.value() ?? []);
      case 'members': return plain((this.data.discordUsers.value() ?? []).map(u => u.displayName));
      case 'sonar-modes': return [{ value: 'classic', label: 'Classic' }, { value: 'streamer', label: 'Streamer' }];
      case 'deck-states': return this.deckStates(args['action']);
      case 'ha-states': return plain(HA_STATES);
      default: return [];
    }
  }

  private deckStates(id: string | undefined): SelectOption<string>[] {
    const states = this.data.streamDeckActions().find((a: StreamDeckActionDto) => a.id === id)?.states ?? [];
    return (states.length ? states : ['State 1', 'State 2']).map((name, i) => ({ value: String(i + 1), label: name || `State ${i + 1}` }));
  }

  /** What a condition compares with, as people read it. */
  valueLabel(c: WhenChoice, serial: string): string {
    return this.oneOf(c.row, c.args, serial).find(o => o.value === c.value)?.label ?? c.value ?? '';
  }

  private level(path: string, serial: string): Level {
    const key = `${path}|${serial}`;
    let level = this.levels.get(key);
    if (!level) {
      level = { items: signal(null), readAt: 0 };
      this.levels.set(key, level);
      this.read(path, serial, level);
    }
    return level;
  }

  private read(path: string, serial: string, level: Level): void {
    level.readAt = Date.now();
    untracked(() => queueMicrotask(() => this.templates.catalog(path, { serial }).subscribe({ next: c => level.items.set(c.items), error: () => {} })));
  }

  /** The names of a level of the variable tree. */
  items(path: string, serial: string): Signal<TemplateVariableDto[] | null> { return this.level(path, serial).items; }
}
