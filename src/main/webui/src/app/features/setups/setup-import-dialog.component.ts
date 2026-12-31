import { ChangeDetectionStrategy, Component, effect, inject, input, output, signal, untracked } from '@angular/core';
import { ModalComponent } from '../../ui/modal/modal.component';
import { RunListComponent } from '../../ui/run-list/run-list.component';
import { ToggleComponent } from '../../ui/toggle/toggle.component';
import { ToastService } from '../../ui/toast/toast.service';
import { SetupPreview, StarterSetupDto } from '../../models/generated/backend.types';
import { refusal, SetupService } from '../../services/setup.service';

/**
 * Adds a setup as a new profile: one that ships with the app, or a shared one from a file or pasted text. The preview
 * says what it brings, and actions that run programs or send requests must be confirmed first.
 */
@Component({
  selector: 'pc-setup-import-dialog',
  standalone: true,
  imports: [ModalComponent, ToggleComponent, RunListComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <pc-modal [open]="open()" heading="New profile from a setup" [width]="480" (dismiss)="dismiss.emit()">
      <div class="body">
        @if (preview(); as p) {
          <div class="title">{{ p.name }}</div>
          @if (p.author) { <div class="sub">by {{ p.author }}</div> }
          @if (p.description) { <div class="desc">{{ p.description }}</div> }
          <div class="sub">Sets up {{ p.controls }} {{ p.controls === 1 ? 'control' : 'controls' }} in a new profile{{ p.notifications ? ', with ' + p.notifications + (p.notifications === 1 ? ' notification' : ' notifications') : '' }}.</div>
          @if (p.skipped.length) {
            <div class="note">Left out, not on this device: {{ p.skipped.join(', ') }}</div>
          }
          @if (p.runs.length) {
            <div class="note warn">
              <b>This setup runs things on this PC:</b>
              <pc-run-list [lines]="p.runs" (read)="read.set($event)" />
              <label class="confirm">I trust these <pc-toggle size="sm" [disabled]="!read()" [value]="confirmed() && read()" (valueChange)="confirmed.set($event)"></pc-toggle></label>
            </div>
          }
          <div class="actions">
            <button class="pc-btn ghost" (click)="preview.set(null)">Back</button>
            <button class="pc-btn primary" [disabled]="busy() || (p.runs.length > 0 && !(confirmed() && read()))" (click)="apply()">Add profile</button>
          </div>
        } @else {
          @if (starters().length) {
            <div class="section">Starter setups</div>
            @for (s of starters(); track s.id) {
              <button type="button" class="starter" (click)="pickStarter(s)">
                <span class="title">{{ s.name }}</span>
                @if (s.description) { <span class="sub">{{ s.description }}</span> }
              </button>
            }
          }
          <div class="section">A shared setup</div>
          <textarea class="pc-input paste" rows="5" placeholder="Paste a setup here" aria-label="Paste a setup" [value]="text()" (input)="text.set($any($event.target).value)"></textarea>
          <div class="actions">
            <label class="pc-btn ghost file">Open a file
              <input type="file" accept=".json,application/json" (change)="readFile($event)">
            </label>
            <button class="pc-btn ghost" (click)="browse()">Browse shared setups</button>
            <button class="pc-btn primary" [disabled]="!text().trim() || busy()" (click)="check(text())">Next</button>
          </div>
        }
      </div>
    </pc-modal>
  `,
  styles: [`
    .body { display: flex; flex-direction: column; gap: 8px; }
    .section { font-family: var(--font-mono); font-size: 10px; color: var(--text-3); letter-spacing: .04em; text-transform: uppercase; margin-top: 4px; }
    .starter { display: flex; flex-direction: column; gap: 2px; text-align: left; padding: 8px 10px; border-radius: 8px; cursor: pointer;
      background: var(--raised); border: 1px solid var(--raised-line); color: inherit; }
    .starter:hover { border-color: var(--accent-border-2); }
    .title { font-size: 13px; color: var(--text-1); }
    .sub, .desc { font-size: 12px; color: var(--text-3); }
    .desc { color: var(--text-2); }
    .paste { font-family: var(--font-mono); font-size: 11px; resize: vertical; }
    .note { font-size: 12px; color: var(--text-2); background: var(--raised); border-radius: 8px; padding: 8px 10px; }
    .note.warn { border: 1px solid var(--warn); }
    .confirm { margin-top: 8px; display: flex; align-items: center; justify-content: space-between; gap: 16px; cursor: pointer; color: var(--text-1); }
    .actions { display: flex; justify-content: flex-end; align-items: center; gap: 8px; margin-top: 4px; }
    .file { position: relative; overflow: hidden; margin-right: auto; }
    .file input { position: absolute; inset: 0; opacity: 0; cursor: pointer; }
  `],
})
export class SetupImportDialogComponent {
  private readonly setups = inject(SetupService);
  private readonly toast = inject(ToastService);

  readonly open = input(false);
  readonly serial = input<string | null>(null);
  readonly dismiss = output<void>();
  /** The name of the profile that was added. */
  readonly added = output<string>();

  readonly starters = signal<StarterSetupDto[]>([]);
  readonly text = signal('');
  readonly preview = signal<SetupPreview | null>(null);
  readonly confirmed = signal(false);
  /** Whether all of what the setup runs has been on screen: trusting it waits for that, as the harm can be at the end. */
  readonly read = signal(false);
  readonly busy = signal(false);
  private checkedText = '';

  private readonly reset = effect(() => {
    const serial = this.serial();
    if (this.open() && serial) {
      untracked(() => {
        this.text.set(''); this.preview.set(null); this.confirmed.set(false); this.read.set(false);
        this.setups.starters(serial).subscribe({ next: s => this.starters.set(s), error: () => this.starters.set([]) });
      });
    }
  });

  pickStarter(starter: StarterSetupDto): void {
    this.setups.starter(starter.id).subscribe(text => this.check(text));
  }

  readFile(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = ''; // so picking the same file again reads it again
    file?.text().then(text => { this.text.set(text); this.check(text); });
  }

  browse(): void {
    this.setups.browseLink().subscribe(link => window.open(link.url, '_blank', 'noopener'));
  }

  check(text: string): void {
    const serial = this.serial();
    if (!serial) return;
    this.busy.set(true);
    this.setups.preview(serial, text).subscribe({
      next: p => { this.checkedText = text; this.confirmed.set(false); this.read.set(false); this.preview.set(p); this.busy.set(false); },
      error: e => { this.busy.set(false); this.toast.show(refusal(e, 'This setup could not be read'), { kind: 'error' }); },
    });
  }

  apply(): void {
    const serial = this.serial();
    if (!serial) return;
    this.busy.set(true);
    this.setups.apply(serial, this.checkedText, this.confirmed()).subscribe({
      next: profile => { this.busy.set(false); this.added.emit(profile.name); },
      error: e => { this.busy.set(false); this.toast.show(refusal(e, 'Could not add the setup'), { kind: 'error' }); },
    });
  }
}
