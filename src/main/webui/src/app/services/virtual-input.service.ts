import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Gesture, VirtualInputDto } from '../models/generated/backend.types';
import { ToastService } from '../ui/toast/toast.service';

/** How often a held control is said to be held still; the backend lets go of it after 3 s without (VirtualInput.HOLD_MS). */
const HOLD_EVERY_MS = 1000;

interface Waiting { serial: string; input: VirtualInputDto }

/**
 * Sends what the mouse does on virtual devices, one request at a time so it arrives in order. Of a control being dragged
 * only the newest position waits, and steps add up, so a slow answer never leaves a queue behind the mouse.
 */
@Injectable({ providedIn: 'root' })
export class VirtualInputService {
  private readonly http = inject(HttpClient);
  private readonly toast = inject(ToastService);
  private readonly waiting: Waiting[] = [];
  private sending = false;
  private readonly held = new Map<string, Waiting>();
  private holdTimer?: ReturnType<typeof setInterval>;

  send(serial: string, control: number, kind: Gesture, value?: number): void {
    this.track(serial, control, kind);
    const last = this.waiting.at(-1);
    if (last && last.serial === serial && last.input.control === control && last.input.kind === kind && (kind === 'move' || kind === 'turn')) {
      last.input.value = kind === 'turn' ? (last.input.value ?? 0) + (value ?? 0) : value;
      return;
    }
    this.waiting.push({ serial, input: { control, kind, value } });
    this.next();
  }

  private next(): void {
    if (this.sending) return;
    const now = this.waiting.shift();
    if (!now) return;
    this.sending = true;
    this.http.post<void>(`/api/midi/virtual/${encodeURIComponent(now.serial)}/input`, now.input).subscribe({
      next: () => this.done(),
      error: () => {
        // what waited belongs to the same gesture; what is still held is let go of by the backend
        if (now.input.kind !== 'hold') this.toast.show('The control could not be used', { kind: 'error' });
        this.waiting.length = 0;
        this.held.clear();
        this.done();
      },
    });
  }

  private done(): void {
    this.sending = false;
    this.next();
  }

  private track(serial: string, control: number, kind: Gesture): void {
    const key = `${serial}|${control}`;
    if (kind === 'press' || kind === 'grab') this.held.set(key, { serial, input: { control, kind: 'hold' } });
    else if (kind === 'release' || kind === 'letGo') this.held.delete(key);
    if (this.held.size && !this.holdTimer) {
      this.holdTimer = setInterval(() => {
        if (!this.held.size) {
          clearInterval(this.holdTimer);
          this.holdTimer = undefined;
          return;
        }
        for (const h of this.held.values()) this.send(h.serial, h.input.control, 'hold');
      }, HOLD_EVERY_MS);
    }
  }
}
