import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { DeviceSnapshotDto } from '../../models/generated/backend.types';
import { DeviceService } from '../../services/device.service';
import { SelectedDeviceService } from '../../services/selected-device.service';
import { MidiStatusService } from './midi-status.service';

describe('MidiStatusService', () => {
  const device = (serial: string, more = {}) =>
    ({ serial, connected: true, descriptor: { providerId: 'midi' }, outputLevels: {}, ...more }) as unknown as DeviceSnapshotDto;

  it('reads the status again for another device or other controls, not for what a device shows', () => {
    const one = device('midi:one');
    const devices = signal([one]);
    const midiStatus = jasmine.createSpy('midiStatus').and.returnValue(of({}));
    TestBed.configureTestingModule({
      providers: [{ provide: DeviceService, useValue: { midiStatus } }, { provide: SelectedDeviceService, useValue: { devices } }],
    });
    TestBed.inject(MidiStatusService);
    const readsAfter = (list: DeviceSnapshotDto[]) => {
      midiStatus.calls.reset();
      devices.set(list);
      TestBed.tick();
      return midiStatus.calls.count();
    };

    expect(readsAfter([one])).toBe(1);
    expect(readsAfter([{ ...one, outputLevels: { 3: 80 } }])).toBe(0);
    expect(readsAfter([{ ...one, connected: false }])).toBe(1);
    expect(readsAfter([one])).toBe(1);
    expect(readsAfter([{ ...one, descriptor: { ...one.descriptor! } }])).toBe(1);
    expect(readsAfter([one, device('midi:two')])).toBe(1);
    expect(readsAfter([one])).toBe(1);
    expect(readsAfter([])).toBe(0);
  });
});
