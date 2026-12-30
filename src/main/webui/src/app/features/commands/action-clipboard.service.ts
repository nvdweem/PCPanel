import { computed, Injectable, signal } from '@angular/core';
import { Command, Commands } from '../../models/generated/backend.types';
import { COMMAND_BY_TYPE, CommandKind } from './command-catalog';

interface CopiedActions {
  /** The device they were copied from. */
  serial: string;
  type: Commands['type'];
  commands: Command[];
}

/**
 * The actions last copied on a control page, to paste on another slot, control, profile or device. Kept in memory only:
 * an action can hold a password, which the system's clipboard would show to every other program.
 */
@Injectable({ providedIn: 'root' })
export class ActionClipboardService {
  private readonly copied = signal<CopiedActions | null>(null);
  readonly count = computed(() => this.copied()?.commands.length ?? 0);

  copy(serial: string, type: Commands['type'], commands: Command[]): void {
    this.copied.set({ serial, type, commands: copyOf(commands) });
  }

  /** How many of the copied actions a slot of this kind takes. */
  fitting(kind: CommandKind): number {
    return this.copied()?.commands.filter(c => fits(c, kind)).length ?? 0;
  }

  /** The slot's actions with the copied ones that fit it added; an empty slot also runs them the way they ran. */
  pasteInto(slot: Commands, kind: CommandKind, serial: string): Commands {
    const copied = this.copied();
    if (!copied) return slot;
    const added = copyOf(copied.commands.filter(c => fits(c, kind)));
    if (copied.serial !== serial) forgetControls(added);
    return { ...slot, type: slot.commands.length ? slot.type : copied.type, commands: [...slot.commands, ...added] };
  }
}

export function copyOf<T>(value: T): T {
  return JSON.parse(JSON.stringify(value)) as T;
}

function fits(command: Command, kind: CommandKind): boolean {
  return !!COMMAND_BY_TYPE.get(command._type)?.kinds.includes(kind);
}

/** A control chosen in an action is a number on its own device, so on another device the choice is the default again; nested actions included. */
function forgetControls(value: unknown): void {
  if (!value || typeof value !== 'object') return;
  const object = value as Record<string, unknown>;
  const def = typeof object['_type'] === 'string' ? COMMAND_BY_TYPE.get(object['_type']) : undefined;
  for (const field of def?.fields ?? []) {
    if (field.kind === 'control') object[field.key] = def!.buildEmpty()[field.key];
  }
  Object.values(object).forEach(forgetControls);
}
