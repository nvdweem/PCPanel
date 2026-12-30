import { inject, Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { Command, Commands } from '../../models/generated/backend.types';
import { COMMAND_BY_TYPE, CommandKind } from './command-catalog';

/** The actions last copied, which the backend keeps for every window of the UI; the system's clipboard has no part in it. */
@Injectable({ providedIn: 'root' })
export class ActionClipboardService {
  private readonly http = inject(HttpClient);

  copy(serial: string, actions: Commands): Observable<void> {
    return this.http.put<void>('/api/action-clipboard', { serial, actions });
  }

  /** The copied actions as this device can have them; none when nothing was copied. */
  read(serial: string): Observable<Commands> {
    return this.http.get<Commands>('/api/action-clipboard', { params: { serial } });
  }
}

/** The slot's actions with the pasted ones that fit it added; an empty slot also runs them the way they ran. */
export function addPasted(slot: Commands, pasted: Commands, kind: CommandKind): Commands {
  return { ...slot, type: slot.commands.length ? slot.type : pasted.type, commands: [...slot.commands, ...fitting(pasted, kind)] };
}

/** The actions a slot of this kind takes. */
export function fitting(actions: Commands, kind: CommandKind): Command[] {
  return actions.commands.filter(c => COMMAND_BY_TYPE.get(c._type)?.kinds.includes(kind));
}
