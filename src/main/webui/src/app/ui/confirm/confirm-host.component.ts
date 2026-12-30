import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { ModalComponent } from '../modal/modal.component';
import { AutofocusDirective } from '../autofocus.directive';
import { RunListComponent } from '../run-list/run-list.component';
import { ConfirmService } from './confirm.service';

/** Shows the question {@link ConfirmService} asks; mounted once at the app root. */
@Component({
  selector: 'pc-confirm-host',
  imports: [ModalComponent, AutofocusDirective, RunListComponent],
  template: `
    @if (confirm.pending(); as q) {
      <pc-modal [open]="true" [heading]="q.title" [width]="400" (dismiss)="q.mustChoose || confirm.answer(false)">
        @if (q.message) { <p class="msg">{{ q.message }}</p> }
        @if (q.lines; as lines) { <pc-run-list [lines]="lines" /> }
        <div class="actions">
          @if (q.stayDefault) {
            <button class="pc-btn ghost quiet-danger" (click)="confirm.answer(true)">{{ q.ok }}</button>
            <button class="pc-btn primary" pcAutofocus (click)="confirm.answer(false)">{{ q.cancel ?? 'Cancel' }}</button>
          } @else if (q.mustChoose) {
            <button class="pc-btn ghost" (click)="confirm.answer(false)">{{ q.cancel ?? 'Cancel' }}</button>
            <button class="pc-btn primary" pcAutofocus (click)="confirm.answer(true)">{{ q.ok }}</button>
          } @else {
            <button class="pc-btn ghost" pcAutofocus (click)="confirm.answer(false)">{{ q.cancel ?? 'Cancel' }}</button>
            <button class="pc-btn" [class.danger]="q.danger" [class.primary]="!q.danger" (click)="confirm.answer(true)">{{ q.ok }}</button>
          }
        </div>
      </pc-modal>
    }
  `,
  styles: [`
    .msg { margin: 4px 0 0; color: var(--text-2); font-size: 13px; line-height: 1.5; }
    .actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 18px; }
    .quiet-danger, .quiet-danger:hover { color: var(--err-text); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ConfirmHostComponent {
  readonly confirm = inject(ConfirmService);
}
