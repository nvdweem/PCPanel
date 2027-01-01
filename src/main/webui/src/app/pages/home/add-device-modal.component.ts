import { ChangeDetectionStrategy, Component, computed, effect, inject, input, linkedSignal, output, signal } from '@angular/core';
import { Router } from '@angular/router';
import { SetupService } from '../../services/setup.service';
import { DeviceService } from '../../services/device.service';
import {
  IconComponent, ModalComponent, SegmentedComponent, SegmentOption,
  SelectComponent, SelectOption, SpinnerComponent, SplitButtonComponent, ToastService,
} from '../../ui';
import { forMidi, forVirtual, midiTemplateOptions, NEW_TEMPLATE } from '../../features/midi-device/midi-templates';
import { MidiStatusService } from '../../features/midi-device/midi-status.service';
import { SelectedDeviceService } from '../../services/selected-device.service';
import { MidiDeviceDto, MidiTemplateInfoDto, SerialPortDto, StarterSetupDto } from '../../models/generated/backend.types';

const BAUD_OPTIONS: SelectOption<number>[] = [9600, 19200, 38400, 57600, 115200]
  .map(b => ({ value: b, label: String(b) }));

type SerialKind = 'maple' | 'deej' | 'midi' | 'virtual';

const KIND_OPTIONS: SegmentOption<SerialKind>[] = [
  { value: 'maple', label: 'PCPanel Maple' },
  { value: 'deej', label: 'Deej' },
  { value: 'midi', label: 'MIDI' },
  { value: 'virtual', label: 'Virtual' },
];

/** A virtual device that starts without actions. */
const NO_SETUP = '__none__';

const NOISE_OPTIONS: SegmentOption<string>[] = [
  { value: 'low', label: 'Low' },
  { value: 'default', label: 'Default' },
  { value: 'high', label: 'High' },
];

/**
 * Modal for adding a serial device by hand: a PCPanel Maple (port and name) or a Deej
 * mixer (port, baud rate, noise reduction and name); a MIDI device; or a virtual one (a template and a name). The device shows up in the list
 * via the WebSocket connect event once it reports.
 */
@Component({
  selector: 'app-add-device-modal',
  standalone: true,
  imports: [ModalComponent, SelectComponent, SegmentedComponent, SpinnerComponent, IconComponent, SplitButtonComponent],
  template: `
    <pc-modal [open]="open()" heading="Add a device" [width]="380" (dismiss)="close()">
      <div class="add-body">
        @if (kind() === 'virtual') {
          <p class="lead">A controller on your screen. Give its controls actions, then use them with the mouse.</p>
        } @else {
          <p class="lead">Connect the device over USB, then pick it below. The PCPanel Mini,
            Pro and RGB are detected automatically.</p>
        }

        <label class="field">
          <span class="field-label">Device</span>
          <pc-segmented [options]="kindOptions" [(value)]="kind"></pc-segmented>
        </label>

        @if (kind() === 'midi') {
          <label class="field">
            <span class="field-label">MIDI device</span>
            @if (loadingMidi()) {
              <span class="loading-row"><pc-spinner [size]="14" [thickness]="2"></pc-spinner> Looking for MIDI devices…</span>
            } @else if (!midiDevices().length) {
              <div class="no-ports">
                <span>No MIDI devices found — plug your device in.</span>
                <button type="button" class="pc-btn ghost" (click)="loadMidi()">
                  <pc-icon name="refresh" [size]="13"></pc-icon> Refresh
                </button>
              </div>
            } @else {
              <div class="port-row">
                <pc-select class="grow" [block]="true" [options]="midiOptions()" [value]="midiId()" (valueChange)="pickMidi($event)"
                           placeholder="Select a device…" [panelWidth]="320"></pc-select>
                <button type="button" class="pc-btn ghost icon" title="Refresh devices" (click)="loadMidi()">
                  <pc-icon name="refresh" [size]="14"></pc-icon>
                </button>
              </div>
              @if (midiProblem(); as problem) { <span class="problem">{{ problem }}</span> }
            }
          </label>

          <label class="field">
            <span class="field-label">Template</span>
            <pc-select [block]="true" [options]="templateOptions()" [(value)]="templateId" [panelWidth]="400"></pc-select>
          </label>
        } @else if (kind() === 'virtual') {
          <label class="field">
            <span class="field-label">Template</span>
            <pc-select [block]="true" [options]="virtualTemplates()" [(value)]="virtualTemplate" [panelWidth]="400"></pc-select>
          </label>
          @if (setupOptions().length > 1) {
            <label class="field">
              <span class="field-label">Actions</span>
              <pc-select [block]="true" [options]="setupOptions()" [(value)]="setup" [panelWidth]="400"></pc-select>
              @if (setupDescription(); as about) { <span class="about">{{ about }}</span> }
            </label>
          }
        } @else {
        <label class="field">
          <span class="field-label">Serial port</span>
          @if (loadingPorts()) {
            <span class="loading-row"><pc-spinner [size]="14" [thickness]="2"></pc-spinner> Scanning ports…</span>
          } @else if (!ports().length) {
            <div class="no-ports">
              <span>No serial ports found — plug your device in.</span>
              <button type="button" class="pc-btn ghost" (click)="loadPorts()">
                <pc-icon name="refresh" [size]="13"></pc-icon> Refresh
              </button>
            </div>
          } @else {
            <div class="port-row">
              <pc-select class="grow" [block]="true" [options]="portOptions()" [(value)]="port"
                         placeholder="Select a port…" [panelWidth]="320"></pc-select>
              <button type="button" class="pc-btn ghost icon" title="Refresh ports" (click)="loadPorts()">
                <pc-icon name="refresh" [size]="14"></pc-icon>
              </button>
            </div>
          }
        </label>

        @if (kind() === 'deej') {
          <label class="field">
            <span class="field-label">Baud rate</span>
            <pc-select [block]="true" [options]="baudOptions" [(value)]="baud"></pc-select>
          </label>

          <label class="field">
            <span class="field-label">Noise reduction</span>
            <pc-segmented [options]="noiseOptions" [(value)]="noise"></pc-segmented>
          </label>
        }

        }

        @if (kind() !== 'midi') {
        <label class="field">
          <span class="field-label">Name <span class="opt">(optional)</span></span>
          <input class="pc-input" [placeholder]="namePlaceholder()" [value]="name()"
                 (input)="name.set($any($event.target).value)">
        </label>
        }

        <div class="actions">
          <button class="pc-btn ghost" (click)="close()">Cancel</button>
          @if (kind() === 'midi' || kind() === 'virtual') {
            <!-- A new template is made in the editor; an existing one is ready to use. -->
            @if (newTemplate()) {
              <button class="pc-btn primary" [disabled]="!canAdd() || saving()" (click)="addWithTemplate('edit')">
                @if (saving()) { <pc-spinner [size]="13" [thickness]="2"></pc-spinner> } Add and edit
              </button>
            } @else {
              <pc-split-button label="Add" [more]="['Add and edit']" moreLabel="More ways to add" [disabled]="!canAdd() || saving()"
                               (run)="addWithTemplate('add')" (pick)="addWithTemplate('edit')">
                @if (saving()) { <pc-spinner [size]="13" [thickness]="2"></pc-spinner> }
              </pc-split-button>
            }
          } @else {
            <button class="pc-btn primary" [disabled]="!port() || saving()" (click)="confirm()">
              @if (saving()) { <pc-spinner [size]="13" [thickness]="2"></pc-spinner> } Add device
            </button>
          }
        </div>
      </div>
    </pc-modal>
  `,
  styles: [`
    .add-body { width: 332px; display: flex; flex-direction: column; gap: 14px; }
    .lead { font-size: 12.5px; color: var(--text-2); line-height: 1.5; margin: 0; }
    .field { display: flex; flex-direction: column; gap: 6px; }
    .field-label { font-size: 11.5px; color: var(--text-2); }
    .field-label .opt { color: var(--text-3); }
    .loading-row { display: flex; align-items: center; gap: 8px; font-size: 12.5px; color: var(--text-2); padding: 4px 0; }
    .no-ports { display: flex; flex-direction: column; gap: 8px; font-size: 12.5px; color: var(--text-3); }
    .no-ports .pc-btn { align-self: flex-start; }
    .port-row { display: flex; align-items: center; gap: 8px; }
    .port-row .grow { flex: 1; min-width: 0; }
    .about { font-size: 11.5px; line-height: 1.45; color: var(--text-3); }
    .problem { font-size: 11.5px; color: var(--warn-text); }
    .actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 4px; }
    .pc-btn pc-spinner { margin-right: 4px; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AddDeviceModalComponent {
  private readonly deviceService = inject(DeviceService);
  private readonly setups = inject(SetupService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);

  readonly open = input<boolean>(false);
  readonly dismiss = output<void>();

  readonly kindOptions = KIND_OPTIONS;
  readonly baudOptions = BAUD_OPTIONS;
  readonly noiseOptions = NOISE_OPTIONS;

  readonly ports = signal<SerialPortDto[]>([]);
  readonly loadingPorts = signal(false);
  readonly saving = signal(false);

  readonly kind = signal<SerialKind | undefined>('maple');
  readonly port = signal<string | undefined>(undefined);
  readonly baud = signal<number | undefined>(9600);
  readonly noise = signal<string | undefined>('default');
  readonly name = signal('');

  readonly midiDevices = signal<MidiDeviceDto[]>([]);
  readonly midiTemplates = signal<MidiTemplateInfoDto[]>([]);
  readonly loadingMidi = signal(false);
  readonly midiId = signal<string | undefined>(undefined);
  readonly templateId = signal<string | undefined>(NEW_TEMPLATE);
  readonly virtualTemplate = signal<string | undefined>(NEW_TEMPLATE);
  readonly virtualTemplates = computed<SelectOption[]>(() => midiTemplateOptions(forVirtual(this.midiTemplates()), undefined));
  private readonly starters = signal<StarterSetupDto[]>([]);
  /** The setups that ship for the chosen template; a template's own (`<template>:<setup>`) are added from Home. */
  private readonly templateSetups = computed(() => this.starters().filter(s => s.target === `midi-template:${this.virtualTemplate()}` && !s.id.includes(':')));
  readonly setupOptions = computed<SelectOption[]>(() => [...this.templateSetups().map(s => ({ value: s.id, label: s.name })), { value: NO_SETUP, label: 'None' }]);
  /** What the device starts with: the template's first setup until another is picked. */
  readonly setup = linkedSignal<string | undefined>(() => this.setupOptions()[0].value);
  readonly setupDescription = computed(() => this.templateSetups().find(s => s.id === this.setup())?.description);
  readonly newTemplate = computed(() => (this.kind() === 'virtual' ? this.virtualTemplate() : this.templateId()) === NEW_TEMPLATE);
  readonly canAdd = computed(() => this.kind() === 'virtual' || !!this.midiId());
  readonly namePlaceholder = computed(() => this.kind() === 'maple' ? 'e.g. Desk Maple' : this.kind() === 'virtual' ? 'e.g. On-screen mixer' : 'e.g. Deej Mixer');
  private readonly statuses = inject(MidiStatusService);
  private readonly facade = inject(SelectedDeviceService);

  readonly midiOptions = computed<SelectOption[]>(() =>
    this.midiDevices().map(d => ({ value: d.id, label: d.name, hint: d.problem ? 'in use' : d.connected ? undefined : 'not open' })));
  readonly midiProblem = computed(() => this.midiDevices().find(d => d.id === this.midiId())?.problem ?? null);
  /** A new template first, then those made for the chosen device, then the others. */
  readonly templateOptions = computed<SelectOption[]>(() =>
    midiTemplateOptions(forMidi(this.midiTemplates()), this.midiDevices().find(d => d.id === this.midiId())));

  readonly portOptions = computed<SelectOption[]>(() =>
    this.ports().map(p => ({ value: p.port, label: p.port, hint: p.description })));

  constructor() {
    // Refresh the port list each time the modal is opened.
    let wasOpen = false;
    effect(() => {
      const isOpen = this.open();
      if (isOpen && !wasOpen) {
        this.loadPorts();
        this.loadMidi();
      }
      wasOpen = isOpen;
    });
  }

  /** Load ports lazily when the modal is opened (called by the parent). */
  loadPorts(): void {
    this.loadingPorts.set(true);
    this.deviceService.listSerialPorts().subscribe({
      next: ports => {
        this.ports.set(ports);
        if (ports.length && !ports.some(p => p.port === this.port())) this.port.set(ports[0].port);
        this.loadingPorts.set(false);
      },
      error: () => {
        this.ports.set([]);
        this.loadingPorts.set(false);
        this.toast.show('Could not list serial ports', { kind: 'error' });
      },
    });
  }

  loadMidi(): void {
    this.loadingMidi.set(true);
    this.deviceService.listMidiTemplates().subscribe({ next: t => this.midiTemplates.set(t), error: () => this.midiTemplates.set([]) });
    this.setups.allStarters().subscribe({ next: s => this.starters.set(s), error: () => this.starters.set([]) });
    this.deviceService.listMidiDevices().subscribe({
      next: devices => {
        this.midiDevices.set(devices);
        this.loadingMidi.set(false);
        if (devices.length && !devices.some(d => d.id === this.midiId())) this.pickMidi(devices[0].id);
      },
      error: () => {
        this.midiDevices.set([]);
        this.loadingMidi.set(false);
        this.toast.show('Could not list MIDI devices', { kind: 'error' });
      },
    });
  }

  /** Picks a MIDI device and preselects its current template, else the first one made for it. */
  pickMidi(id: string | undefined): void {
    this.midiId.set(id);
    const device = this.midiDevices().find(d => d.id === id);
    this.templateId.set(device?.templateId ?? device?.suggestions[0]?.id ?? NEW_TEMPLATE);
  }

  confirm(): void {
    const port = this.port();
    if (!port || this.saving()) return;
    this.saving.set(true);
    const name = this.name().trim() || undefined;
    const add = this.kind() === 'deej'
      ? this.deviceService.addDeej({ port, baud: this.baud(), noiseReduction: this.noise(), name })
      : this.deviceService.addMaple({ port, name });
    add.subscribe({
      next: () => {
        this.saving.set(false);
        this.toast.show('Device added', { kind: 'success' });
        this.close();
      },
      error: () => {
        this.saving.set(false);
        this.toast.show('Could not add device', { kind: 'error' });
      },
    });
  }

  addWithTemplate(then: 'add' | 'edit'): void {
    if (this.kind() === 'virtual') this.addVirtual(then);
    else this.addMidi(then);
  }

  /** Adds a virtual device: "add" shows it on Home, "edit" opens its template in the editor. */
  private addVirtual(then: 'add' | 'edit'): void {
    if (this.saving()) return;
    this.saving.set(true);
    const template = this.newTemplate() ? null : this.virtualTemplate() ?? null;
    const setup = this.setup() === NO_SETUP ? null : this.setup() ?? null;
    this.deviceService.addVirtualDevice(this.name().trim() || undefined, template, setup).subscribe({
      next: added => {
        this.saving.set(false);
        this.name.set('');
        this.statuses.refresh();
        this.facade.select(added.id);
        this.close();
        if (then === 'edit') this.router.navigate(['/midi/templates', added.templateId], { queryParams: { device: added.id } });
        else this.router.navigate(['/']);
      },
      error: () => {
        this.saving.set(false);
        this.toast.show('Could not add device', { kind: 'error' });
      },
    });
  }

  /**
   * Adds the MIDI device: "add" shows it on Home, "edit" opens its template in the editor, learning from the device when
   * the template is new.
   */
  addMidi(then: 'add' | 'edit'): void {
    const id = this.midiId();
    if (!id || this.saving()) return;
    this.saving.set(true);
    const template = this.newTemplate() ? null : this.templateId() ?? null;
    this.deviceService.addMidiDevice(id, template).subscribe({
      next: added => {
        this.saving.set(false);
        this.statuses.refresh();
        this.close();
        if (then === 'edit') this.router.navigate(['/midi/templates', added.id], { queryParams: { device: id, ...(template ? {} : { learn: 1 }) } });
        else {
          this.facade.select(id);
          this.router.navigate(['/']);
        }
      },
      error: () => {
        this.saving.set(false);
        this.toast.show('Could not add device', { kind: 'error' });
      },
    });
  }

  close(): void {
    this.dismiss.emit();
  }
}
