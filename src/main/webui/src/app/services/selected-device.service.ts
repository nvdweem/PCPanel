import { computed, effect, inject, Injectable, signal } from '@angular/core';
import { DeviceStateService } from './device-state.service';
import { DeviceSnapshotDto } from '../models/generated/backend.types';

const STORAGE_KEY = 'pcpanel.selectedDevice';

function readRemembered(): string | null {
  try {
    return localStorage.getItem(STORAGE_KEY);
  } catch {
    return null;
  }
}

/** The devices in the user's order, those it doesn't name after them as they came. */
export function inOrder<T extends { serial: string }>(devices: T[], order: string[]): T[] {
  const place = (d: T) => { const i = order.indexOf(d.serial); return i < 0 ? order.length : i; };
  return [...devices].sort((a, b) => place(a) - place(b));
}

/** Tracks the currently-selected device on the Home screen and exposes
 *  convenience views over the live device map. */
@Injectable({ providedIn: 'root' })
export class SelectedDeviceService {
  private readonly state = inject(DeviceStateService);

  private readonly _selected = signal<string | null>(null);
  readonly selectedSerial = this._selected.asReadonly();

  readonly devices = computed<DeviceSnapshotDto[]>(() => inOrder(Object.values(this.state.devices()), this.state.deviceOrder()));
  readonly hasDevices = computed(() => this.devices().length > 0);

  readonly selected = computed<DeviceSnapshotDto | null>(() => {
    const s = this._selected();
    return s ? this.state.devices()[s] ?? null : null;
  });

  /** The device picked last, kept across reloads; it is selected as soon as it is listed. */
  private readonly remembered = readRemembered();
  /** Whether a device was picked since the page loaded: then the remembered one no longer takes over. */
  private picked = false;

  constructor() {
    // Select the remembered device, else the first, and recover if the selected one disappears.
    effect(() => {
      const devices = this.devices();
      const current = this._selected();
      if (devices.length === 0) {
        if (current !== null) this._selected.set(null);
        return;
      }
      if (!this.picked && this.remembered && current !== this.remembered && devices.some(d => d.serial === this.remembered)) {
        this._selected.set(this.remembered);
      } else if (!current || !devices.some(d => d.serial === current)) {
        this._selected.set(devices[0].serial);
      }
    });
  }

  select(serial: string): void {
    this.picked = true;
    this._selected.set(serial);
    try {
      localStorage.setItem(STORAGE_KEY, serial);
    } catch { /* storage unavailable: the pick lasts until the page reloads */ }
  }

  friendlyType(type: string): string {
    switch (type) {
      case 'PCPANEL_PRO': return 'PCPanel Pro';
      case 'PCPANEL_MINI': return 'PCPanel Mini';
      case 'PCPANEL_RGB': return 'PCPanel RGB';
      default: return type;
    }
  }
}
