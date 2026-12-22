import { ChangeDetectionStrategy, Component, computed, inject, input, output, signal } from '@angular/core';
import { DeviceStateService } from '../../services/device-state.service';
import { DeviceService } from '../../services/device.service';
import { BottomBarComponent, ConnectionDotComponent, ConnState, IconComponent, ToastService } from '../../ui';
import { HistoryButtonsComponent } from '../history/history-buttons.component';
import { DeviceSidebarComponent } from './device-sidebar.component';

/**
 * The window frame shared by Home and the control page: the device sidebar (Home only), the top bar with the
 * connection dot, the device's name and undo/redo, the page's content, and the bottom bar with brightness, the
 * profile and Settings.
 */
/** Providers whose devices are added by hand, so they are removed through the provider even while connected. */
const MANUAL_PROVIDERS = ['deej', 'maple'];

@Component({
  selector: 'app-frame',
  standalone: true,
  imports: [IconComponent, ConnectionDotComponent, HistoryButtonsComponent, BottomBarComponent, DeviceSidebarComponent],
  template: `
    <div class="frame">
      @if (sidebar()) { <app-device-sidebar></app-device-sidebar> }
      <main class="main">
        <header class="topbar">
          @if (showBack()) {
            <button class="pc-btn ghost back" title="Back" aria-label="Back" (click)="back.emit()">
              <pc-icon name="chevron-left" [size]="15"></pc-icon><span>Back</span>
            </button>
          }
          @if (device(); as d) {
            <pc-connection-dot [state]="dotState()"></pc-connection-dot>
            @if (editingName()) {
              <input class="pc-inline-name name-input" [value]="d.displayName" autofocus
                     (keydown.enter)="commitRename($any($event.target).value)"
                     (keydown.escape)="editingName.set(false)"
                     (blur)="commitRename($any($event.target).value)">
            } @else {
              <span class="name" [attr.title]="d.displayName" (click)="editingName.set(true)">{{ d.displayName }}</span>
              <button class="pencil" title="Rename" aria-label="Rename the device" (click)="editingName.set(true)">
                <pc-icon name="pencil" [size]="13"></pc-icon>
              </button>
            }
          } @else if (fallbackName(); as name) {
            <pc-connection-dot state="reconnecting"></pc-connection-dot>
            <span class="name static" [attr.title]="name">{{ name }}</span>
          } @else {
            <span class="no-device">No device</span>
          }
          <span class="spacer"></span>
          @if (sidebar() && removable()) {
            <button class="pc-btn ghost danger-text" (click)="remove()" title="Remove this device">
              <pc-icon name="trash" [size]="14"></pc-icon> Remove
            </button>
          }
          <pc-history-buttons></pc-history-buttons>
        </header>
        <ng-content select="[frameBanner]"></ng-content>
        <div class="content"><ng-content></ng-content></div>
        <pc-bottom-bar [serial]="device() ? serial() : null" [disconnectedName]="fallbackName()"></pc-bottom-bar>
      </main>
    </div>
  `,
  styles: [`
    :host { display: block; height: 100vh; }
    .frame { display: flex; height: 100%; background: var(--canvas); color: var(--text-1); }
    .main { flex: 1; display: flex; flex-direction: column; min-width: 0; }
    .topbar { height: 56px; flex: none; box-sizing: border-box; display: flex; align-items: center; gap: 12px; padding: 0 22px; border-bottom: 1px solid var(--line-soft); }
    .back { padding: 6px 12px 6px 8px; margin-right: 4px; gap: 6px; }
    .back span { position: relative; top: -1px; }
    .name {
      font-family: var(--font-display); font-weight: 600; font-size: 16px; border-bottom: 1.5px dashed var(--raised-line);
      padding-bottom: 1px; cursor: pointer; max-width: 240px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
    }
    .name.static { cursor: default; border-bottom-color: transparent; }
    .no-device { font-family: var(--font-display); font-weight: 600; font-size: 16px; color: var(--text-3); }
    .name-input { font-size: 16px; }
    .pencil { border: none; background: transparent; color: var(--text-3); cursor: pointer; display: flex; padding: 2px; }
    .pencil:hover { color: var(--text-1); }
    .spacer { flex: 1; }
    .danger-text, .danger-text:hover { color: var(--err-text); }
    .content { flex: 1; min-height: 0; display: flex; flex-direction: column; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AppFrameComponent {
  private readonly state = inject(DeviceStateService);
  private readonly deviceService = inject(DeviceService);
  private readonly toast = inject(ToastService);

  /** The device the frame shows; null when there is none. */
  readonly serial = input<string | null>(null);
  /** Show the device sidebar (Home). */
  readonly sidebar = input(false);
  /** Show a Back button before the device name (control page). */
  readonly showBack = input(false);
  readonly back = output<void>();
  /** The device's name while it is disconnected: the frame keeps showing it, with the reconnecting dot. */
  readonly fallbackName = input<string | null>(null);

  readonly editingName = signal(false);
  readonly device = computed(() => {
    const serial = this.serial();
    return serial ? this.state.devices()[serial] ?? null : null;
  });

  readonly dotState = computed<ConnState>(() => {
    if (this.state.reconnecting()) return 'reconnecting';
    if (!this.state.connected()) return 'connecting';
    return 'connected';
  });

  /** A saved device that isn't connected can be forgotten, as can a manually added one (Deej, the PCPanel Maple);
   *  a connected PCPanel is detected again, so it can't. A MIDI device is removed from its gear in the sidebar. */
  readonly removable = computed(() => {
    const d = this.device();
    if (!d || d.descriptor?.providerId === 'midi' || d.serial.startsWith('midi:')) return false;
    return !d.connected || MANUAL_PROVIDERS.includes(d.descriptor?.providerId ?? '');
  });

  commitRename(value: string): void {
    this.editingName.set(false);
    const d = this.device();
    const name = value.trim();
    if (!d || !name || name === d.displayName) return;
    this.deviceService.renameDevice(d.serial, name).subscribe({ error: () => this.toast.show('Rename failed', { kind: 'error' }) });
  }

  remove(): void {
    const d = this.device();
    if (!d || !this.removable()) return;
    const provider = d.descriptor?.providerId;
    const remove = provider === 'maple' ? this.deviceService.removeMaple(d.serial)
      : provider === 'deej' ? this.deviceService.removeDeej(d.serial) : this.deviceService.removeDevice(d.serial);
    remove.subscribe({
      next: () => this.toast.show('Device removed', { kind: 'success' }),
      error: () => this.toast.show('Could not remove device', { kind: 'error' }),
    });
  }
}
