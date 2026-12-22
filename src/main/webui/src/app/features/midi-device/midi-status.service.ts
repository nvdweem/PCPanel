import { Injectable, effect, inject, signal, untracked } from '@angular/core';
import { MidiDeviceStatusDto } from '../../models/generated/backend.types';
import { DeviceService } from '../../services/device.service';
import { SelectedDeviceService } from '../../services/selected-device.service';

/**
 * How each added MIDI device is set up: its template, whether it learns controls as they are used, and whether it was let
 * go of. Read again whenever the device list changes, and after a change made here.
 */
@Injectable({ providedIn: 'root' })
export class MidiStatusService {
  private readonly api = inject(DeviceService);
  private readonly facade = inject(SelectedDeviceService);
  readonly status = signal<Record<string, MidiDeviceStatusDto>>({});

  constructor() {
    effect(() => {
      const devices = this.facade.devices();
      if (devices.some(d => d.descriptor?.providerId === 'midi' || d.serial.startsWith('midi:'))) untracked(() => this.refresh());
    });
  }

  of(serial: string): MidiDeviceStatusDto | undefined {
    return this.status()[serial];
  }

  refresh(): void {
    this.api.midiStatus().subscribe({ next: s => this.status.set(s), error: () => {} });
  }
}
