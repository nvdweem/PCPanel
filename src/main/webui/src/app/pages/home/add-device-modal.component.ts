import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal } from '@angular/core';
import { Router } from '@angular/router';
import { DeviceService } from '../../services/device.service';
import {
  IconComponent, ModalComponent, SegmentedComponent, SegmentOption,
  SelectComponent, SelectOption, SpinnerComponent, ToastService,
} from '../../ui';
import { MidiDeviceDto, MidiTemplateInfoDto, SerialPortDto } from '../../models/generated/backend.types';

const BAUD_OPTIONS: SelectOption<number>[] = [9600, 19200, 38400, 57600, 115200]
  .map(b => ({ value: b, label: String(b) }));

type SerialKind = 'maple' | 'deej' | 'midi';

/** The template choice that learns a MIDI device's controls as they are used. */
const LEARN = '';

const KIND_OPTIONS: SegmentOption<SerialKind>[] = [
  { value: 'maple', label: 'PCPanel Maple' },
  { value: 'deej', label: 'Deej' },
  { value: 'midi', label: 'MIDI' },
];

const NOISE_OPTIONS: SegmentOption<string>[] = [
  { value: 'low', label: 'Low' },
  { value: 'default', label: 'Default' },
  { value: 'high', label: 'High' },
];

/**
 * Modal for adding a serial device by hand: a PCPanel Maple (port and name) or a Deej
 * mixer (port, baud rate, noise reduction and name). The device shows up in the list
 * via the WebSocket connect event once it reports.
 */
@Component({
  selector: 'app-add-device-modal',
  standalone: true,
  imports: [ModalComponent, SelectComponent, SegmentedComponent, SpinnerComponent, IconComponent],
  template: `
    <pc-modal [open]="open()" heading="Add a device" [width]="380" (dismiss)="close()">
      <div class="add-body">
        <p class="lead">Connect the device over USB, then pick it below. The PCPanel Mini,
          Pro and RGB are detected automatically.</p>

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
            <pc-select [block]="true" [options]="templateOptions()" [(value)]="templateId" [panelWidth]="320"></pc-select>
          </label>
          <div class="template-links">
            <button type="button" class="pc-btn ghost small" (click)="openBuilder('new')">Build a template</button>
            <button type="button" class="pc-btn ghost small" [disabled]="!templateId()" (click)="openBuilder(templateId()!)">Edit this template</button>
          </div>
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

        <label class="field">
          <span class="field-label">Name <span class="opt">(optional)</span></span>
          <input class="pc-input" [placeholder]="kind() === 'maple' ? 'e.g. Desk Maple' : 'e.g. Deej Mixer'" [value]="name()"
                 (input)="name.set($any($event.target).value)">
        </label>
        }

        <div class="actions">
          <button class="pc-btn ghost" (click)="close()">Cancel</button>
          <button class="pc-btn primary" [disabled]="(kind() === 'midi' ? !midiId() : !port()) || saving()" (click)="confirm()">
            @if (saving()) { <pc-spinner [size]="13" [thickness]="2"></pc-spinner> } Add device
          </button>
        </div>
      </div>
    </pc-modal>
  `,
  styles: [`
    .template-links { display: flex; gap: 6px; margin-top: -4px; }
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
    .problem { font-size: 11.5px; color: var(--warn, #E5A445); }
    .actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 4px; }
    .pc-btn pc-spinner { margin-right: 4px; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AddDeviceModalComponent {
  private readonly deviceService = inject(DeviceService);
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
  readonly templateId = signal<string | undefined>(LEARN);

  readonly midiOptions = computed<SelectOption[]>(() =>
    this.midiDevices().map(d => ({ value: d.id, label: d.name, hint: d.problem ? 'in use' : d.connected ? undefined : 'not open' })));
  readonly midiProblem = computed(() => this.midiDevices().find(d => d.id === this.midiId())?.problem ?? null);
  /** Templates made for the chosen device first, then the others, then learning the controls. */
  readonly templateOptions = computed<SelectOption[]>(() => {
    const device = this.midiDevices().find(d => d.id === this.midiId());
    const suggested = new Set((device?.suggestions ?? []).map(t => t.id));
    const all = this.midiTemplates();
    const stored = device?.templateId;
    const elsewhere = stored && !all.some(t => t.id === stored) ? [{ value: stored, label: stored }] : []; // a template this computer lacks
    return [
      ...elsewhere,
      ...all.filter(t => suggested.has(t.id)).map(t => ({ value: t.id, label: t.name, badge: 'MATCH' })),
      ...all.filter(t => !suggested.has(t.id)).map(t => ({ value: t.id, label: t.name, hint: t.builtIn ? undefined : 'yours' })),
      { value: LEARN, label: 'Learn controls as they are used' },
    ];
  });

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
    this.templateId.set(device?.templateId ?? device?.suggestions[0]?.id ?? LEARN);
  }

  confirm(): void {
    if (this.kind() === 'midi') {
      this.confirmMidi();
      return;
    }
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

  private confirmMidi(): void {
    const id = this.midiId();
    if (!id || this.saving()) return;
    this.saving.set(true);
    this.deviceService.setMidiTemplate(id, this.templateId() || null).subscribe({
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

  close(): void {
    this.dismiss.emit();
  }

  /** The template builder, for template `id` ('new' for a new one), learning from the chosen device. */
  openBuilder(id: string): void {
    const device = this.midiDevices().find(d => d.id === this.midiId());
    const queryParams: Record<string, string> = {};
    if (device) {
      queryParams['device'] = device.id;
      if (id === 'new') queryParams['name'] = device.name;
    }
    this.close();
    this.router.navigate(['/midi/templates', id], { queryParams });
  }
}
