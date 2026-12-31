import { ChangeDetectionStrategy, Component, computed, ElementRef, input, output, signal, viewChild } from '@angular/core';
import { OverlayModule } from '@angular/cdk/overlay';
import { AppPickerComponent, PickerItem } from '../app-picker/app-picker.component';
import { IconComponent } from '../icon/icon.component';

/** A field that holds one app, which opens the list of apps ({@link AppPickerComponent}). It shows the value it is given and emits picks. */
@Component({
  selector: 'pc-app-field',
  standalone: true,
  imports: [OverlayModule, AppPickerComponent, IconComponent],
  template: `
    <button #button type="button" class="trigger" cdkOverlayOrigin #trigger="cdkOverlayOrigin" aria-haspopup="listbox" [attr.aria-expanded]="open()"
            (click)="show()" (keydown.arrowdown)="$event.preventDefault(); show()">
      @if (selected()?.icon; as icon) { <img [src]="icon" alt=""> }
      <span class="val">{{ selected()?.label ?? (value() || placeholder()) }}</span>
      <pc-icon name="chevron-down" [size]="13" [strokeWidth]="2.5"></pc-icon>
    </button>
    <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="trigger" [cdkConnectedOverlayOpen]="open()"
                 [cdkConnectedOverlayHasBackdrop]="true" cdkConnectedOverlayBackdropClass="cdk-overlay-transparent-backdrop"
                 [cdkConnectedOverlayWidth]="300" [cdkConnectedOverlayOffsetY]="6" (backdropClick)="close()" (detach)="close()">
      <pc-app-picker [items]="items()" [allowCustom]="true" placeholder="Search apps, or type a name" [value]="[selected()?.key ?? value()]" (picked)="pick($event)"></pc-app-picker>
    </ng-template>
  `,
  styles: [`
    :host { display: flex; min-width: 0; }
    .trigger {
      display: flex; align-items: center; gap: 9px; width: 100%; min-width: 0; cursor: pointer;
      background: var(--panel); border: 1px solid var(--raised-line); border-radius: var(--r-md);
      padding: 9px 13px; color: var(--text-1); font-family: var(--font-ui); font-size: 13px;
    }
    .trigger:hover { border-color: var(--line-2); }
    .trigger:focus-visible { outline: 2px solid var(--accent-fg); outline-offset: 1px; }
    img { width: 18px; height: 18px; object-fit: contain; flex: none; }
    .val { flex: 1; text-align: left; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    pc-icon { color: var(--text-2); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AppFieldComponent {
  readonly items = input.required<PickerItem[]>();
  readonly value = input<string>('');
  readonly placeholder = input<string>('Choose an app');
  readonly valueChange = output<string>();
  /** The list is about to show, so what it offers can be read again. */
  readonly opened = output<void>();

  readonly open = signal(false);
  private readonly button = viewChild.required<ElementRef<HTMLButtonElement>>('button');
  readonly selected = computed(() => this.items().find(i => i.key.toLowerCase() === this.value().toLowerCase()));

  show(): void {
    this.opened.emit();
    this.open.set(true);
  }

  pick(app: string): void {
    this.valueChange.emit(app);
    this.close();
  }

  close(): void {
    if (!this.open()) return;
    this.open.set(false);
    this.button().nativeElement.focus();
  }
}
