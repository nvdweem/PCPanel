import { ChangeDetectionStrategy, Component, input, output, signal } from '@angular/core';
import { ConnectedPosition, OverlayModule } from '@angular/cdk/overlay';
import { IconComponent } from '../icon/icon.component';

/**
 * A primary button with a caret beside it that holds other ways to do the same: Save with Save as copy, Add with Add and
 * edit. A click on the label does the main thing; the caret opens the others.
 */
@Component({
  selector: 'pc-split-button',
  standalone: true,
  imports: [OverlayModule, IconComponent],
  template: `
    <span class="split pc-btn primary" [class.disabled]="disabled()" cdkOverlayOrigin #origin="cdkOverlayOrigin">
      <button type="button" class="part main" [disabled]="disabled()" (click)="run.emit()">
        <ng-content></ng-content>{{ label() }}
      </button>
      @if (more().length) {
        <span class="sep"></span>
        <button type="button" class="part caret" [disabled]="disabled()" [attr.title]="moreLabel()" [attr.aria-label]="moreLabel()"
                [attr.aria-expanded]="open()" (click)="open.set(!open())">
          <pc-icon name="chevron-down" [size]="13" [strokeWidth]="2.5"></pc-icon>
        </button>
      }
    </span>
    <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="origin" [cdkConnectedOverlayOpen]="open()"
                 [cdkConnectedOverlayHasBackdrop]="true" cdkConnectedOverlayBackdropClass="cdk-overlay-transparent-backdrop"
                 [cdkConnectedOverlayPositions]="positions" (backdropClick)="open.set(false)" (detach)="open.set(false)">
      <div class="panel" role="menu">
        @for (item of more(); track item) {
          <button type="button" class="opt" role="menuitem" (click)="open.set(false); pick.emit(item)"><span class="opt-label">{{ item }}</span></button>
        }
      </div>
    </ng-template>
  `,
  styles: [`
    :host { display: inline-flex; }
    .split { padding: 0; gap: 0; overflow: hidden; align-items: stretch; height: 37px; box-sizing: border-box; }
    .split.disabled { opacity: .5; }
    .part {
      background: none; border: none; color: inherit; font: inherit; font-weight: 600; cursor: pointer;
      display: inline-flex; align-items: center; gap: 8px;
    }
    .part:disabled { cursor: not-allowed; }
    .main { padding: 0 14px 1px; }
    .caret { padding: 0 8px; }
    .sep { width: 1px; background: rgba(0, 0, 0, .25); }
    .panel {
      background: var(--popover); border: 1px solid var(--raised-line); border-radius: var(--r-lg);
      padding: 6px; box-shadow: var(--sh-pop); min-width: 140px; display: flex; flex-direction: column;
    }
    .opt {
      display: flex; align-items: center; gap: 10px; min-height: 35px; box-sizing: border-box; width: 100%; text-align: left;
      border: none; background: transparent; color: var(--text-soft); cursor: pointer;
      font-family: var(--font-ui); font-size: 13px; padding: 0 11px; border-radius: 7px;
    }
    .opt:hover, .opt:focus-visible { background: var(--row-hover); color: var(--text-1); }
    .opt-label { text-box: trim-both cap alphabetic; white-space: nowrap; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SplitButtonComponent {
  readonly label = input.required<string>();
  /** The other ways, by their labels, in the caret's list. */
  readonly more = input<string[]>([]);
  /** The caret's tooltip, such as "More ways to add". */
  readonly moreLabel = input<string>('More');
  readonly disabled = input(false);
  readonly run = output<void>();
  readonly pick = output<string>();

  readonly open = signal(false);
  readonly positions: ConnectedPosition[] = [
    { originX: 'end', originY: 'bottom', overlayX: 'end', overlayY: 'top', offsetY: 6 },
    { originX: 'end', originY: 'top', overlayX: 'end', overlayY: 'bottom', offsetY: -6 },
  ];
}
