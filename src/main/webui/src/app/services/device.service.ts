import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { AddDeejDeviceDto, AddMapleDeviceDto, Commands, MidiDeviceDto, MidiDeviceStatusDto, MidiTemplateInfoDto, OutputSetting, ControlAssignmentsUpdateDto, DeviceDto, KnobSetting, LightingConfig, ProfileDto, ProfileSettingsDto, SerialPortDto, VirtualDeviceDto } from '../models/generated/backend.types';

/**
 * Percent-encodes one URL path segment. Profile names are user-chosen free text, and the browser
 * resolves the request URL before sending it: a `#` starts the fragment (which never reaches the
 * server), a `?` starts the query, and a `/` invents a path segment — so an unencoded name silently
 * addresses a different endpoint than the one intended, and the request 404s (issue #150). Every
 * interpolated segment goes through this, including the serial, so the rule needs no case-by-case
 * judgment about which values "can" contain such a character.
 */
function seg(value: string | number): string {
  return encodeURIComponent(String(value));
}

@Injectable({providedIn: 'root'})
export class DeviceService {
  private readonly base = '/api/devices';
  private readonly serialBase = '/api/serial';

  constructor(private http: HttpClient) {
  }

  // Serial devices added by hand: Deej and the PCPanel Maple
  /** What a control's outputs show in the profile (a display's text, a light's condition); empty shows the defaults. */
  setOutput(serial: string, profile: string, index: number, setting: OutputSetting): Observable<void> {
    return this.http.put<void>(`${this.base}/${seg(serial)}/profiles/${seg(profile)}/outputs/${seg(index)}`, setting);
  }

  listMidiDevices(): Observable<MidiDeviceDto[]> {
    return this.http.get<MidiDeviceDto[]>('/api/midi/devices');
  }

  listMidiTemplates(): Observable<MidiTemplateInfoDto[]> {
    return this.http.get<MidiTemplateInfoDto[]>('/api/midi/templates');
  }

  /** Runs the MIDI device from template {@code templateId}, or a new, empty one when null; resolves to the template it runs. */
  setMidiTemplate(id: string, templateId: string | null): Observable<MidiTemplateInfoDto> {
    return this.http.put<MidiTemplateInfoDto>(`/api/midi/devices/${seg(id)}/template`, { templateId });
  }

  /** Adds a MIDI device with template {@code templateId}, or a new, empty one when null; resolves to the template it runs. */
  addMidiDevice(id: string, templateId: string | null): Observable<MidiTemplateInfoDto> {
    return this.http.post<MidiTemplateInfoDto>(`/api/midi/devices/${seg(id)}/add`, { templateId });
  }

  /** Adds a virtual device (with the actions of starter setup `setupId`, if any) with template {@code templateId}, or a new, empty one when null. */
  addVirtualDevice(name: string | undefined, templateId: string | null, setupId: string | null = null): Observable<VirtualDeviceDto> {
    return this.http.post<VirtualDeviceDto>('/api/midi/virtual', { name, templateId, setupId });
  }

  removeMidiDevice(id: string): Observable<void> {
    return this.http.delete<void>(`/api/midi/devices/${seg(id)}`);
  }

  setMidiConnected(id: string, on: boolean): Observable<void> {
    return this.http.put<void>(`/api/midi/devices/${seg(id)}/connected`, { on });
  }

  /** Closes the device and opens it again, so it is sent everything it shows. */
  reconnectMidi(id: string): Observable<void> {
    return this.http.post<void>(`/api/midi/devices/${seg(id)}/reconnect`, {});
  }

  /** Has a meter that lights one LED at a time show one steady light, or a bar. */
  setMeterOneLight(id: string, control: string, on: boolean): Observable<void> {
    return this.http.put<void>(`/api/midi/devices/${seg(id)}/meters/${seg(control)}/one-light`, { on });
  }

  midiStatus(): Observable<Record<string, MidiDeviceStatusDto>> {
    return this.http.get<Record<string, MidiDeviceStatusDto>>('/api/midi/status');
  }

  /** The names of the devices that run template {@code id}. */
  midiTemplateDevices(id: string): Observable<string[]> {
    return this.http.get<string[]>(`/api/midi/templates/${seg(id)}/devices`);
  }

  listSerialPorts(): Observable<SerialPortDto[]> {
    return this.http.get<SerialPortDto[]>(`${this.serialBase}/ports`);
  }

  addDeej(req: AddDeejDeviceDto): Observable<string> {
    return this.http.post(`${this.serialBase}/deej`, req, {responseType: 'text'});
  }

  removeDeej(id: string): Observable<void> {
    return this.http.delete<void>(`${this.serialBase}/deej/${seg(id)}`);
  }

  addMaple(req: AddMapleDeviceDto): Observable<string> {
    return this.http.post(`${this.serialBase}/maple`, req, {responseType: 'text'});
  }

  /** Forgets a saved device that isn't connected. */
  removeDevice(serial: string): Observable<void> {
    return this.http.delete<void>(`/api/devices/${seg(serial)}`);
  }

  removeMaple(id: string): Observable<void> {
    return this.http.delete<void>(`${this.serialBase}/maple/${seg(id)}`);
  }

  listDevices(): Observable<DeviceDto[]> {
    return this.http.get<DeviceDto[]>(this.base);
  }

  getDevice(serial: string): Observable<DeviceDto> {
    return this.http.get<DeviceDto>(`${this.base}/${seg(serial)}`);
  }

  renameDevice(serial: string, name: string): Observable<void> {
    return this.http.put<void>(`${this.base}/${seg(serial)}/name`, name, {headers: {'Content-Type': 'text/plain'}});
  }

  // Profiles
  listProfiles(serial: string): Observable<ProfileDto[]> {
    return this.http.get<ProfileDto[]>(`${this.base}/${seg(serial)}/profiles`);
  }

  createProfile(serial: string, name: string): Observable<ProfileDto> {
    return this.http.post<ProfileDto>(`${this.base}/${seg(serial)}/profiles`, name, {headers: {'Content-Type': 'text/plain'}});
  }

  deleteProfile(serial: string, name: string): Observable<void> {
    return this.http.delete<void>(`${this.base}/${seg(serial)}/profiles/${seg(name)}`);
  }

  renameProfile(serial: string, oldName: string, newName: string): Observable<void> {
    return this.http.put<void>(`${this.base}/${seg(serial)}/profiles/${seg(oldName)}/rename`, newName, {headers: {'Content-Type': 'text/plain'}});
  }

  switchProfile(serial: string, name: string): Observable<void> {
    return this.http.put<void>(`${this.base}/${seg(serial)}/profiles/current`, name, {headers: {'Content-Type': 'text/plain'}});
  }

  /** Lists the devices in this order. */
  orderDevices(serials: string[]): Observable<void> {
    return this.http.put<void>(`${this.base}/order`, serials);
  }

  reorderProfiles(serial: string, order: string[]): Observable<void> {
    return this.http.put<void>(`${this.base}/${seg(serial)}/profiles/order`, order);
  }

  // Per-profile activation settings (auto-switch on app focus)
  getProfileSettings(serial: string, name: string): Observable<ProfileSettingsDto> {
    return this.http.get<ProfileSettingsDto>(`${this.base}/${seg(serial)}/profiles/${seg(name)}/settings`);
  }

  setProfileSettings(serial: string, name: string, settings: ProfileSettingsDto): Observable<void> {
    return this.http.put<void>(`${this.base}/${seg(serial)}/profiles/${seg(name)}/settings`, settings);
  }

  // Button/dial commands
  getButtonCommands(serial: string, profile: string, index: number): Observable<Commands> {
    return this.http.get<Commands>(`${this.base}/${seg(serial)}/profiles/${seg(profile)}/buttons/${seg(index)}`);
  }

  setButtonCommands(serial: string, profile: string, index: number, commands: Commands): Observable<void> {
    return this.http.put<void>(`${this.base}/${seg(serial)}/profiles/${seg(profile)}/buttons/${seg(index)}`, commands);
  }

  getDblButtonCommands(serial: string, profile: string, index: number): Observable<Commands> {
    return this.http.get<Commands>(`${this.base}/${seg(serial)}/profiles/${seg(profile)}/dblbuttons/${seg(index)}`);
  }

  setDblButtonCommands(serial: string, profile: string, index: number, commands: Commands): Observable<void> {
    return this.http.put<void>(`${this.base}/${seg(serial)}/profiles/${seg(profile)}/dblbuttons/${seg(index)}`, commands);
  }

  getDialCommands(serial: string, profile: string, index: number): Observable<Commands> {
    return this.http.get<Commands>(`${this.base}/${seg(serial)}/profiles/${seg(profile)}/dials/${seg(index)}`);
  }

  setDialCommands(serial: string, profile: string, index: number, commands: Commands): Observable<void> {
    return this.http.put<void>(`${this.base}/${seg(serial)}/profiles/${seg(profile)}/dials/${seg(index)}`, commands);
  }

  getKnobSettings(serial: string, profile: string, index: number): Observable<KnobSetting> {
    return this.http.get<KnobSetting>(`${this.base}/${seg(serial)}/profiles/${seg(profile)}/knobsettings/${seg(index)}`);
  }

  setKnobSettings(serial: string, profile: string, index: number, settings: KnobSetting): Observable<void> {
    return this.http.put<void>(`${this.base}/${seg(serial)}/profiles/${seg(profile)}/knobsettings/${seg(index)}`, settings);
  }

  setControlAssignments(serial: string, profile: string, index: number, update: ControlAssignmentsUpdateDto): Observable<void> {
    return this.http.put<void>(`${this.base}/${seg(serial)}/profiles/${seg(profile)}/controls/${seg(index)}`, update);
  }

  /** Renames a bank on every control of the profile. */
  renameBank(serial: string, profile: string, from: string, to: string): Observable<void> {
    return this.http.put<void>(`${this.base}/${seg(serial)}/profiles/${seg(profile)}/banks/rename`, { from, to });
  }

  /** Makes a bank of the profile in use the active one. */
  activateBank(serial: string, name: string): Observable<void> {
    return this.http.put<void>(`${this.base}/${seg(serial)}/active-bank`, { name });
  }

  /** Puts the profile's banks in this order. */
  orderBanks(serial: string, profile: string, order: string[]): Observable<void> {
    return this.http.put<void>(`${this.base}/${seg(serial)}/profiles/${seg(profile)}/banks/order`, order);
  }

  // Lighting
  getLighting(serial: string): Observable<LightingConfig> {
    return this.http.get<LightingConfig>(`${this.base}/${seg(serial)}/lighting`);
  }

  setLighting(serial: string, config: LightingConfig): Observable<void> {
    return this.http.put<void>(`${this.base}/${seg(serial)}/lighting`, config);
  }
}
