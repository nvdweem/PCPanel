import { computed, effect, inject, Injectable, signal, untracked } from '@angular/core';
import { DeviceStateService } from '../../services/device-state.service';

interface Pointing { serial: string; owner: object; pick: (index: number) => void; }

/**
 * Choosing a control by pointing at it: while something asks, a click on the device's drawing chooses that control instead
 * of opening it, and so does moving or pressing the real one.
 */
@Injectable({ providedIn: 'root' })
export class ControlPointerService {
  private readonly state = inject(DeviceStateService);
  private readonly asked = signal<Pointing | null>(null);
  private since = 0;
  readonly serial = computed(() => this.asked()?.serial ?? null);

  private readonly _moved = effect(() => {
    const analog = this.state.lastAnalog();
    const button = this.state.lastButton();
    untracked(() => {
      const asked = this.asked();
      if (!asked) return;
      if (analog && analog.serial === asked.serial && analog.at > this.since) this.choose(asked.serial, analog.index);
      else if (button?.pressed && button.serial === asked.serial && button.at > this.since) this.choose(asked.serial, button.button);
    });
  });

  start(serial: string, owner: object, pick: (index: number) => void): void {
    this.since = Date.now();
    this.asked.set({ serial, owner, pick });
  }

  stop(owner: object): void { if (this.asked()?.owner === owner) this.asked.set(null); }

  isOwner(owner: object): boolean { return this.asked()?.owner === owner; }

  /** Takes a click on control `index` of the drawing; false while nothing asks for one. */
  choose(serial: string, index: number): boolean {
    const asked = this.asked();
    if (!asked || asked.serial !== serial) return false;
    this.asked.set(null);
    asked.pick(index);
    return true;
  }
}
