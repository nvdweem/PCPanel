import { inject, Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { Command, Commands, CopiedActions, PastedActions } from '../../models/generated/backend.types';
import { copyText } from '../../services/copy-text';
import { COMMAND_BY_TYPE, CommandKind } from './command-catalog';

/**
 * Copies and pastes actions through the system's clipboard. The text there lacks passwords; the backend keeps the whole
 * actions and gives them back for that text, so a paste is complete also after the originals were deleted.
 */
@Injectable({ providedIn: 'root' })
export class ActionClipboardService {
  private readonly http = inject(HttpClient);

  /** Where the system's clipboard refuses the text, the actions can still be pasted in PCPanel. */
  async copy(serial: string, actions: Commands): Promise<void> {
    const { text } = await firstValueFrom(this.http.post<CopiedActions>('/api/action-clipboard/copy', { serial, actions }));
    await copyText(text).catch(() => undefined);
  }

  /** The actions on the clipboard, else the ones last copied in PCPanel. */
  async read(serial: string): Promise<PastedActions> {
    const text = await clipboardText();
    return firstValueFrom(this.http.post<PastedActions>('/api/action-clipboard/paste', { serial, text }));
  }
}

async function clipboardText(): Promise<string | undefined> {
  try {
    return await navigator.clipboard.readText();
  } catch {
    return undefined; // refused, or not offered by this browser
  }
}

/** The slot's actions with the pasted ones that fit it added; an empty slot also runs them the way they ran. */
export function addPasted(slot: Commands, pasted: Commands, kind: CommandKind): Commands {
  const added = pasted.commands.filter(c => fits(c, kind));
  return { ...slot, type: slot.commands.length ? slot.type : pasted.type, commands: [...slot.commands, ...added] };
}

export function fits(command: Command, kind: CommandKind): boolean {
  return !!COMMAND_BY_TYPE.get(command._type)?.kinds.includes(kind);
}
