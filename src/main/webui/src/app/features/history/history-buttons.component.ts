import { ChangeDetectionStrategy, Component, HostListener, inject } from '@angular/core';
import { IconComponent } from '../../ui';
import { HistoryService } from '../../services/history.service';

/**
 * Undo / redo buttons, in the same place on every page: the right end of its top bar. Where they are, Ctrl+Z undoes and Ctrl+Y or Ctrl+Shift+Z
 * redoes, except while something of its own takes the keys: see {@link historyKey}.
 */
@Component({
  selector: 'pc-history-buttons',
  standalone: true,
  imports: [IconComponent],
  template: `
    <button class="pc-icon-btn" title="Undo (Ctrl+Z)" aria-label="Undo" [disabled]="!history.canUndo()" (click)="history.undo()">
      <pc-icon name="undo" [size]="17" [strokeWidth]="1.8"></pc-icon>
    </button>
    <button class="pc-icon-btn" title="Redo (Ctrl+Y)" aria-label="Redo" [disabled]="!history.canRedo()" (click)="history.redo()">
      <pc-icon name="redo" [size]="17" [strokeWidth]="1.8"></pc-icon>
    </button>
  `,
  styles: [`
    :host { display: inline-flex; align-items: center; gap: 12px; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HistoryButtonsComponent {
  readonly history = inject(HistoryService);

  @HostListener('window:keydown', ['$event'])
  onKey(event: KeyboardEvent): void {
    const step = historyKey(event);
    if (!step) return;
    event.preventDefault();
    this.history[step]();
  }
}

/** Input types without text, which have no undo of their own. */
const TEXTLESS = ['range', 'checkbox', 'radio', 'button', 'color', 'file'];

/**
 * What a key press does to the history, or null. A text field keeps the keys for its own undo, and so does whatever is
 * open over the page: a list with its search field, a popup or a dialog. A held key counts once.
 */
export function historyKey(event: KeyboardEvent): 'undo' | 'redo' | null {
  const key = event.key.toLowerCase();
  if (event.defaultPrevented || event.repeat || event.altKey || !(event.ctrlKey || event.metaKey) || key !== 'z' && key !== 'y') return null;
  const el = event.target instanceof HTMLElement ? event.target : null;
  const typing = el instanceof HTMLInputElement ? !TEXTLESS.includes(el.type) : !!el && (el instanceof HTMLTextAreaElement || el.isContentEditable);
  if (typing || document.querySelector('.cdk-overlay-backdrop, pc-modal .scrim')) return null;
  return key === 'y' || event.shiftKey ? 'redo' : 'undo';
}
