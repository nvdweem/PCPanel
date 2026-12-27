import { Injectable, computed, effect, inject, signal, untracked } from '@angular/core';
import { DeviceSnapshotDto, MidiDeviceStatusDto } from '../../models/generated/backend.types';
import { DeviceService } from '../../services/device.service';
import { SelectedDeviceService } from '../../services/selected-device.service';

const isMidi = (d: DeviceSnapshotDto) => d.descriptor?.providerId === 'midi' || d.serial.startsWith('midi:');

/** Whether these are the same devices, each still as connected and with the same controls. */
const sameDevices = (a: DeviceSnapshotDto[], b: DeviceSnapshotDto[]) =>
  a.length === b.length && a.every((d, i) => d.serial === b[i].serial && d.connected === b[i].connected && d.descriptor === b[i].descriptor);

/**
 * How each added MIDI device is set up: its template, and whether it was let go of. Read again when a MIDI device comes,
 * goes, connects, disconnects or gets other controls, and after a change made here; not for what a device merely shows,
 * which a level meter changes ten times a second.
 */
@Injectable({ providedIn: 'root' })
export class MidiStatusService {
  private readonly api = inject(DeviceService);
  private readonly facade = inject(SelectedDeviceService);
  readonly status = signal<Record<string, MidiDeviceStatusDto>>({});
  private readonly devices = computed(() => this.facade.devices().filter(isMidi), { equal: sameDevices });

  constructor() {
    effect(() => {
      if (this.devices().length) untracked(() => this.refresh());
    });
  }

  of(serial: string): MidiDeviceStatusDto | undefined {
    return this.status()[serial];
  }

  refresh(): void {
    this.api.midiStatus().subscribe({ next: s => this.status.set(s), error: () => {} });
  }
}
