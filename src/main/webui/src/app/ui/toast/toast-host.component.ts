import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { IconComponent } from '../icon/icon.component';
import { StatusDotComponent } from '../status-dot/status-dot.component';
import { ReportService } from '../../services/report.service';
import { ToastService } from './toast.service';

/** Fixed bottom-right stack of toasts. Mount once near the app root. */
@Component({
  selector: 'pc-toast-host',
  standalone: true,
  imports: [IconComponent, StatusDotComponent],
  template: `
    <div class="host">
      @for (t of toasts.toasts(); track t.id) {
        <div class="toast" [attr.data-kind]="t.kind">
          <pc-status-dot [kind]="dot(t.kind)" [size]="8"></pc-status-dot>
          <div class="body">
            <div class="msg">{{ t.message }}</div>
            @if (t.sub) { <div class="sub">{{ t.sub }}</div> }
            @if (t.onAction) {
              <button type="button" class="action" (click)="t.onAction!(); toasts.dismiss(t.id)">{{ t.action ?? 'Open' }}</button>
            } @else if (t.href) {
              <a class="action" [href]="t.href" target="_blank" rel="noopener">{{ t.action ?? 'Open' }}</a>
            } @else if (t.kind === 'error') {
              <button type="button" class="action" (click)="reportThis(t.message, t.sub); toasts.dismiss(t.id)">Report this</button>
            }
          </div>
          <button type="button" class="close" (click)="toasts.dismiss(t.id)">
            <pc-icon name="x" [size]="13"></pc-icon>
          </button>
        </div>
      }
    </div>
  `,
  styles: [`
    /* bottom clears the 74px main bottom-bar so toasts don't cover its buttons */
    .host { position: fixed; right: 22px; bottom: 90px; z-index: 1400; display: flex; flex-direction: column; gap: 10px; pointer-events: none; }
    .toast {
      pointer-events: auto; display: flex; align-items: center; gap: 11px; min-width: 260px; max-width: 380px;
      background: var(--popover); border: 1px solid var(--raised-line); border-radius: var(--r-lg);
      padding: 11px 14px; box-shadow: var(--sh-menu); animation: pcp-toast-in .22s ease;
    }
    .toast[data-kind="success"] { background: linear-gradient(rgba(59,224,106,0.08), rgba(59,224,106,0.08)), var(--popover); border-color: color-mix(in srgb, var(--ok) 45%, transparent); }
    .toast[data-kind="error"] { background: linear-gradient(rgba(242,82,104,0.08), rgba(242,82,104,0.08)), var(--popover); border-color: color-mix(in srgb, var(--err) 45%, transparent); }
    .toast[data-kind="warn"] { background: linear-gradient(rgba(255,176,32,0.08), rgba(255,176,32,0.08)), var(--popover); border-color: color-mix(in srgb, var(--warn) 45%, transparent); }
    .body { flex: 1; min-width: 0; }
    .msg { font-size: 13.5px; color: var(--text-1); }
    .sub { font-size: 11.5px; color: var(--text-2); margin-top: 2px; }
    .action { display: inline-block; margin-top: 6px; font-size: 12px; color: var(--accent-text, var(--accent-fg)); text-decoration: none; font-weight: 600; }
    .action:hover { text-decoration: underline; }
    /* the button variant of .action must not look like a form button */
    button.action { border: none; background: transparent; padding: 0; cursor: pointer; font-family: inherit; }
    .close { border: none; background: transparent; color: var(--text-3); cursor: pointer; display: flex; padding: 2px; }
    .close:hover { color: var(--text-1); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ToastHostComponent {
  readonly toasts = inject(ToastService);
  private readonly report = inject(ReportService);

  dot(kind: string): 'ok' | 'warn' | 'error' | 'idle' {
    return kind === 'success' ? 'ok' : kind === 'warn' ? 'warn' : kind === 'error' ? 'error' : 'idle';
  }

  /** Catches people while they are looking at the failure, with the message already written down. */
  reportThis(message: string, sub?: string): void {
    this.report.open(sub ? `${message}\n\n${sub}` : message);
  }
}
