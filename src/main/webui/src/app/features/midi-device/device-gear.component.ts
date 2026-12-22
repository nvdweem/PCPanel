import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { CdkOverlayOrigin, ConnectedPosition, OverlayModule } from '@angular/cdk/overlay';
import { Router } from '@angular/router';
import { DeviceSnapshotDto, MidiTemplateInfoDto } from '../../models/generated/backend.types';
import { DeviceService } from '../../services/device.service';
import { ConfirmService, IconComponent, ToastService, ToggleComponent } from '../../ui';
import { ChangeTemplateDialogComponent } from './change-template-dialog.component';
import { MidiStatusService } from './midi-status.service';

/**
 * The gear of a MIDI device's row in the sidebar: learning controls as they are used, the template it runs (to edit or
 * change), letting go of the device so another program can use it, and removing it.
 */
@Component({
  selector: 'pc-device-gear',
  standalone: true,
  imports: [OverlayModule, IconComponent, ToggleComponent, ChangeTemplateDialogComponent],
  template: `
    <button type="button" class="gear" [class.open]="open()" title="Device settings" aria-label="Device settings"
            (click)="toggle($event)">
      <pc-icon name="settings" [size]="15" [strokeWidth]="1.8"></pc-icon>
    </button>
    <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="anchor()" [cdkConnectedOverlayOpen]="open()"
                 [cdkConnectedOverlayHasBackdrop]="true" cdkConnectedOverlayBackdropClass="cdk-overlay-transparent-backdrop"
                 [cdkConnectedOverlayPositions]="positions" [cdkConnectedOverlayWidth]="290"
                 (backdropClick)="open.set(false)" (detach)="open.set(false)">
      <div class="panel" role="menu">
        <div class="opt row">
          <span class="opt-label grow">Learn controls as they are used</span>
          <pc-toggle [value]="learning()" [disabled]="!templateId()" (valueChange)="setLearning($event)"></pc-toggle>
        </div>
        <div class="sep"></div>
        <div class="template">
          <div class="grow">
            <div class="micro-label">TEMPLATE</div>
            <div class="name" [attr.title]="templateName()">{{ templateName() }}</div>
          </div>
          <button type="button" class="pc-icon-btn" title="Edit template" aria-label="Edit template" [disabled]="!templateId()" (click)="edit()">
            <pc-icon name="template" [size]="17" [strokeWidth]="1.8"></pc-icon>
          </button>
          <button type="button" class="pc-icon-btn" title="Change template" aria-label="Change template" (click)="change()">
            <pc-icon name="swap" [size]="17" [strokeWidth]="1.8"></pc-icon>
          </button>
        </div>
        <div class="sep"></div>
        @if (disconnected()) {
          <button type="button" class="opt" role="menuitem" (click)="setConnected(true)">
            <span class="ico"><pc-icon name="plug-zap" [size]="15" [strokeWidth]="1.8"></pc-icon></span><span class="opt-label">Connect</span>
          </button>
        } @else {
          <button type="button" class="opt" role="menuitem" (click)="setConnected(false)">
            <span class="ico"><pc-icon name="unplug" [size]="15" [strokeWidth]="1.8"></pc-icon></span><span class="opt-label">Disconnect</span>
          </button>
        }
        <button type="button" class="opt danger" role="menuitem" (click)="remove()">
          <span class="ico"><pc-icon name="trash" [size]="15" [strokeWidth]="1.8"></pc-icon></span><span class="opt-label">Remove device</span>
        </button>
      </div>
    </ng-template>
    <pc-change-template-dialog [open]="changing()" [serial]="device().serial" [current]="templateId()"
                               (dismiss)="changing.set(false)"></pc-change-template-dialog>
  `,
  styles: [`
    :host { display: inline-flex; }
    .gear {
      display: inline-flex; padding: 5px; border-radius: 6px; border: none; background: transparent; color: var(--text-3); cursor: pointer;
    }
    .gear:hover { color: var(--text-1); }
    .gear.open { color: var(--accent-text); background: var(--accent-tint); }
    .panel {
      background: var(--popover); border: 1px solid var(--raised-line); border-radius: var(--r-lg);
      padding: 6px; box-shadow: var(--sh-pop); display: flex; flex-direction: column;
    }
    .opt {
      display: flex; align-items: center; gap: 10px; min-height: 35px; box-sizing: border-box; width: 100%; text-align: left;
      border: none; background: transparent; color: var(--text-soft); cursor: pointer;
      font-family: var(--font-ui); font-size: 13px; padding: 0 11px; border-radius: 7px;
    }
    button.opt:hover, button.opt:focus-visible { background: var(--panel); color: var(--text-1); }
    .opt.row { cursor: default; }
    .opt-label { display: block; text-box: trim-both cap alphabetic; white-space: nowrap; }
    .ico { display: inline-flex; color: var(--text-3); }
    .danger, .danger .ico { color: var(--err-text); }
    .grow { flex: 1; min-width: 0; }
    .sep { height: 1px; background: var(--line); margin: 5px 6px; }
    .template { padding: 8px 11px 9px; display: flex; align-items: center; gap: 6px; }
    .template .micro-label { margin: 0 0 6px; padding: 0; }
    .name { font-size: 13px; font-weight: 500; color: var(--text); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DeviceGearComponent {
  private readonly api = inject(DeviceService);
  private readonly statuses = inject(MidiStatusService);
  private readonly confirm = inject(ConfirmService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);

  readonly device = input.required<DeviceSnapshotDto>();
  /** What the popup opens under: the device's row. */
  readonly anchor = input.required<CdkOverlayOrigin>();
  readonly open = signal(false);
  readonly changing = signal(false);
  private readonly templates = signal<MidiTemplateInfoDto[]>([]);

  readonly positions: ConnectedPosition[] = [
    { originX: 'start', originY: 'bottom', overlayX: 'start', overlayY: 'top', offsetY: 4 },
    { originX: 'start', originY: 'top', overlayX: 'start', overlayY: 'bottom', offsetY: -4 },
  ];

  private readonly status = computed(() => this.statuses.status()[this.device().serial]);
  readonly learning = computed(() => !!this.status()?.learning);
  readonly disconnected = computed(() => !!this.status()?.disconnected);
  readonly templateId = computed(() => this.status()?.templateId ?? null);
  readonly templateName = computed(() => {
    const id = this.templateId();
    return this.templates().find(t => t.id === id)?.name ?? id ?? '';
  });

  toggle(event: Event): void {
    event.stopPropagation();
    if (!this.open()) {
      this.statuses.refresh();
      this.api.listMidiTemplates().subscribe({ next: t => this.templates.set(t), error: () => {} });
    }
    this.open.set(!this.open());
  }

  setLearning(on: boolean): void {
    this.api.setMidiLearning(this.device().serial, on).subscribe({
      next: () => this.statuses.refresh(),
      error: () => this.toast.show('Could not change learning', { kind: 'error' }),
    });
  }

  edit(): void {
    this.open.set(false);
    this.router.navigate(['/midi/templates', this.templateId()], { queryParams: { device: this.device().serial } });
  }

  change(): void {
    this.open.set(false);
    this.changing.set(true);
  }

  setConnected(on: boolean): void {
    this.open.set(false);
    this.api.setMidiConnected(this.device().serial, on).subscribe({
      next: () => this.statuses.refresh(),
      error: () => this.toast.show(on ? 'Could not connect the device' : 'Could not disconnect the device', { kind: 'error' }),
    });
  }

  async remove(): Promise<void> {
    this.open.set(false);
    const d = this.device();
    const ok = await this.confirm.ask({
      title: `Remove ${d.displayName}?`, message: 'Its actions are removed too. The template stays.', ok: 'Remove', danger: true,
    });
    if (!ok) return;
    this.api.removeMidiDevice(d.serial).subscribe({
      next: () => this.statuses.refresh(),
      error: () => this.toast.show('Could not remove the device', { kind: 'error' }),
    });
  }
}
