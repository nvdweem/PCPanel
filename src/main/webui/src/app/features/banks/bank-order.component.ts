import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal } from '@angular/core';
import { CdkDrag, CdkDragDrop, CdkDropList, moveItemInArray } from '@angular/cdk/drag-drop';
import { ConnectedPosition, OverlayModule } from '@angular/cdk/overlay';
import { activeBankName, bankOrders } from '../../services/banks';
import { DeviceService } from '../../services/device.service';
import { DeviceStateService } from '../../services/device-state.service';
import { IconComponent, PopupFitDirective, ToastService } from '../../ui';

/** The button above the device that shows the profile's banks in the order next and previous go through them, to click on for the active one and drag into another order. */
@Component({
  selector: 'pc-bank-order',
  standalone: true,
  imports: [OverlayModule, CdkDropList, CdkDrag, IconComponent, PopupFitDirective],
  template: `
    @if (orders().length) {
      <button type="button" class="pc-icon-btn" [class.open]="open()" title="Banks" aria-label="Banks" cdkOverlayOrigin #button="cdkOverlayOrigin" (click)="open.set(!open())">
        <pc-icon name="layers" [size]="17" [strokeWidth]="1.8"></pc-icon>
      </button>
      <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="button" [cdkConnectedOverlayOpen]="open()"
                   [cdkConnectedOverlayHasBackdrop]="true" cdkConnectedOverlayBackdropClass="cdk-overlay-transparent-backdrop"
                   [cdkConnectedOverlayPositions]="positions" [cdkConnectedOverlayWidth]="300" (backdropClick)="open.set(false)" (detach)="open.set(false)">
        <div class="pc-popup" [pcPopupFit]="button">
          <span class="micro-label">BANKS</span>
          @for (o of orders(); track o.profile) {
            @if (o.base) { <span class="from">From the base layer, {{ o.profile }}</span> }
            <div class="list" cdkDropList (cdkDropListDropped)="move(o.profile, o.names, $event)">
              @for (name of o.names; track name) {
                <div class="bank" cdkDrag [cdkDragDisabled]="o.names.length < 2" [class.active]="isActive(name)"
                     [class.still]="!connected()" role="button" tabindex="0" [attr.aria-pressed]="isActive(name)" [attr.aria-disabled]="!connected()"
                     (cdkDragStarted)="dragged = true" (cdkDragEnded)="dragEnded()" (click)="activate(name)" (keydown.enter)="activate(name)" (keydown.space)="$event.preventDefault(); activate(name)">
                  <span class="no">{{ o.from + $index }}</span>
                  <pc-icon name="grip" [size]="13"></pc-icon>
                  <span class="name" [title]="name">{{ name }}</span>
                  @if (isActive(name)) { <span class="now">Active</span> }
                </div>
              }
            </div>
          }
          <span class="hint">Click a bank to make it the active one, drag it to change the order. Next bank goes down this list and previous bank goes up.</span>
        </div>
      </ng-template>
    }
  `,
  styles: [`
    :host { display: contents; }
    .micro-label { color: var(--text-3); }
    .list { display: flex; flex-direction: column; gap: 6px; }
    .bank {
      display: flex; align-items: center; gap: 9px; padding: 9px 12px; border-radius: var(--r-md); background: var(--panel);
      border: 1px solid var(--line); font-size: 13px; color: var(--text-1); cursor: pointer;
    }
    .bank:hover:not(.still), .bank:focus-visible { border-color: var(--accent-border-2); outline: none; }
    .bank.still { cursor: default; }
    .bank pc-icon { cursor: grab; }
    .bank.cdk-drag-disabled pc-icon { cursor: inherit; }
    .bank.active { border-color: var(--accent-border-2); background: var(--accent-tint); }
    .bank pc-icon { color: var(--text-3); }
    .no { width: 14px; text-align: right; font-family: var(--font-mono); font-size: 11px; color: var(--text-3); }
    .name { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .now { font-size: 11.5px; color: var(--accent-text); }
    .hint, .from { font-size: 11.5px; color: var(--text-2); line-height: 1.45; }
    .cdk-drag-preview { box-shadow: var(--sh-menu); }
    .cdk-drag-placeholder { opacity: .35; }
    .cdk-drag-animating, .list.cdk-drop-list-dragging .bank:not(.cdk-drag-placeholder) { transition: transform 200ms cubic-bezier(0, 0, .2, 1); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class BankOrderComponent {
  private readonly devices = inject(DeviceService);
  private readonly toast = inject(ToastService);

  readonly serial = input.required<string>();
  /** A bank was made the active one here. */
  readonly activated = output<string>();
  readonly open = signal(false);
  /** The click that ends a drag chooses nothing. */
  protected dragged = false;
  private readonly snap = inject(DeviceStateService).snapshotFor(this.serial);
  /** An order just made here, until the device's own shows it. */
  private readonly moved = signal<Record<string, string[]>>({});
  readonly orders = computed(() => {
    let from = 1;
    return bankOrders(this.snap()).map(o => {
      const shown = { ...o, names: this.moved()[o.profile] ?? o.names, from };
      from += shown.names.length;
      return shown;
    });
  });
  readonly connected = computed(() => !!this.snap()?.connected);
  private readonly active = computed(() => activeBankName(this.snap()));
  private readonly arrived = effect(() => { this.snap(); this.moved.set({}); });

  readonly positions: ConnectedPosition[] = [
    { originX: 'start', originY: 'bottom', overlayX: 'start', overlayY: 'top', offsetY: 6 },
    { originX: 'start', originY: 'top', overlayX: 'start', overlayY: 'bottom', offsetY: -6 },
  ];

  isActive(name: string): boolean { return name.toLowerCase() === this.active()?.toLowerCase(); }

  dragEnded(): void { setTimeout(() => this.dragged = false); }

  activate(name: string): void {
    if (this.dragged || !this.connected()) return;
    this.devices.activateBank(this.serial(), name).subscribe({
      next: () => this.activated.emit(name),
      error: () => this.toast.show(`Could not switch to ${name}`, { kind: 'error' }),
    });
  }

  move(profile: string, names: string[], event: CdkDragDrop<unknown>): void {
    if (event.previousIndex === event.currentIndex) return;
    const order = [...names];
    moveItemInArray(order, event.previousIndex, event.currentIndex);
    this.moved.update(m => ({ ...m, [profile]: order }));
    this.devices.orderBanks(this.serial(), profile, order).subscribe({
      error: () => { this.moved.set({}); this.toast.show('Could not change the order of the banks', { kind: 'error' }); },
    });
  }
}
