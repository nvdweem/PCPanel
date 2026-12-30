import { Injectable, signal } from '@angular/core';

export interface ConfirmRequest {
  title: string;
  message?: string;
  /** Entries shown in full under the message, such as what actions run. */
  lines?: string[];
  /** The button that goes ahead. */
  ok: string;
  /** The button that stays. */
  cancel?: string;
  /** Going ahead loses something (deletes, discards): the button is drawn red. */
  danger?: boolean;
  /** Staying is what most people want (keep editing): it is the filled button on the right, and going ahead is quiet red text. */
  stayDefault?: boolean;
  /** Only the two buttons answer, not Escape or a click beside the dialog, and going ahead has the focus. */
  mustChoose?: boolean;
}

/** Asks the person to confirm in the app's own dialog; resolves true when they go ahead. */
@Injectable({ providedIn: 'root' })
export class ConfirmService {
  readonly pending = signal<(ConfirmRequest & { resolve: (ok: boolean) => void }) | null>(null);

  ask(request: ConfirmRequest): Promise<boolean> {
    this.pending()?.resolve(false);
    return new Promise(resolve => this.pending.set({ ...request, resolve }));
  }

  answer(ok: boolean): void {
    const p = this.pending();
    this.pending.set(null);
    p?.resolve(ok);
  }
}
