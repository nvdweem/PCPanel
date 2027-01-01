import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { Router } from '@angular/router';
import { MidiDeviceDto, MidiTemplateInfoDto } from '../../models/generated/backend.types';
import { DeviceService } from '../../services/device.service';
import { ModalComponent, SelectComponent, ToastService } from '../../ui';
import { isVirtual } from '../../services/virtual-devices';
import { MidiStatusService } from './midi-status.service';
import { forMidi, forVirtual, midiTemplateOptions, NEW_TEMPLATE } from './midi-templates';

/** Picks another template for a MIDI device, from the same list as Add a device; a new one opens in the editor, learning from the device. */
@Component({
  selector: 'pc-change-template-dialog',
  standalone: true,
  imports: [ModalComponent, SelectComponent],
  template: `
    <pc-modal [open]="open()" heading="Change template" [width]="380" (dismiss)="dismiss.emit()">
      <div class="body">
        <label class="field">
          <span class="field-label">Template</span>
          <pc-select [block]="true" [options]="options()" [value]="choice()" [panelWidth]="400" (valueChange)="choice.set($event)"></pc-select>
        </label>
        <div class="actions">
          <button class="pc-btn ghost" (click)="dismiss.emit()">Cancel</button>
          <button class="pc-btn primary" [disabled]="!choice() || choice() === current() || saving()" (click)="apply()">Change</button>
        </div>
      </div>
    </pc-modal>
  `,
  styles: [`
    .body { display: flex; flex-direction: column; gap: 14px; }
    .field { display: flex; flex-direction: column; gap: 6px; }
    .field-label { font-size: 11.5px; color: var(--text-2); }
    .actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 4px; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ChangeTemplateDialogComponent {
  private readonly api = inject(DeviceService);
  private readonly statuses = inject(MidiStatusService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);

  readonly open = input(false);
  readonly serial = input.required<string>();
  readonly current = input<string | null>(null);
  readonly dismiss = output<void>();

  readonly choice = signal<string | undefined>(undefined);
  readonly saving = signal(false);
  private readonly templates = signal<MidiTemplateInfoDto[]>([]);
  private readonly device = signal<MidiDeviceDto | undefined>(undefined);
  readonly options = computed(() => 
    midiTemplateOptions(isVirtual(this.serial()) ? forVirtual(this.templates()) : forMidi(this.templates()), this.device(), this.current()));

  constructor() {
    effect(() => {
      if (!this.open()) return;
      untracked(() => {
        this.choice.set(this.current() ?? undefined);
        this.api.listMidiTemplates().subscribe({ next: t => this.templates.set(t), error: () => this.templates.set([]) });
        this.api.listMidiDevices().subscribe({ next: d => this.device.set(d.find(x => x.id === this.serial())), error: () => {} });
      });
    });
  }

  apply(): void {
    const choice = this.choice();
    if (!choice || this.saving()) return;
    this.saving.set(true);
    const fresh = choice === NEW_TEMPLATE;
    this.api.setMidiTemplate(this.serial(), fresh ? null : choice).subscribe({
      next: info => {
        this.saving.set(false);
        this.statuses.refresh();
        this.dismiss.emit();
        if (fresh) this.router.navigate(['/midi/templates', info.id], { queryParams: { device: this.serial(), ...(isVirtual(this.serial()) ? {} : { learn: 1 }) } });
      },
      error: () => {
        this.saving.set(false);
        this.toast.show('Could not change the template', { kind: 'error' });
      },
    });
  }
}
