import { ChangeDetectionStrategy, Component, effect, inject, input, output, signal, untracked } from '@angular/core';
import { ModalComponent } from '../../ui/modal/modal.component';
import { ToggleComponent } from '../../ui/toggle/toggle.component';
import { IconComponent } from '../../ui/icon/icon.component';
import { ToastService } from '../../ui/toast/toast.service';
import { SetupExport } from '../../models/generated/backend.types';
import { refusal, SetupService } from '../../services/setup.service';
import { copyText } from '../../services/copy-text';

/** Exports a profile as a setup file to download, copy or share in GitHub Discussions. */
@Component({
  selector: 'pc-setup-export-dialog',
  standalone: true,
  imports: [ModalComponent, ToggleComponent, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <pc-modal [open]="open()" heading="Share as a setup" [width]="460" (dismiss)="dismiss.emit()">
      <div class="body">
        <label class="field"><span>Name</span>
          <input class="pc-input" [value]="name()" (input)="name.set($any($event.target).value); result.set(null)">
        </label>
        <label class="field"><span>Description</span>
          <input class="pc-input" [value]="description()" placeholder="What it does" (input)="description.set($any($event.target).value); result.set(null)">
        </label>
        <label class="field"><span>Your name</span>
          <input class="pc-input" [value]="author()" placeholder="Optional" (input)="author.set($any($event.target).value); result.set(null)">
        </label>
        <div class="row">
          <div>
            <div class="title">Keep Discord members and servers</div>
            <div class="sub">For friends on the same server.</div>
          </div>
          <pc-toggle [value]="keepDiscord()" (valueChange)="keepDiscord.set($event); result.set(null)"></pc-toggle>
        </div>
        <div class="row">
          <div>
            <div class="title">Keep notifications</div>
            <div class="sub">The apps that light up a control or show on a display.</div>
          </div>
          <pc-toggle [value]="keepNotifications()" (valueChange)="keepNotifications.set($event); result.set(null)"></pc-toggle>
        </div>

        @if (result(); as r) {
          @if (r.discordNames.length) {
            <div class="note"><b>Discord names kept:</b> {{ r.discordNames.join(', ') }}</div>
          }
          @if (r.review.length) {
            <div class="note">
              <b>Look these over before sharing:</b>
              <ul>@for (line of r.review; track $index) { <li>{{ line }}</li> }</ul>
            </div>
          }
          <details class="file">
            <summary>Show the file</summary>
            <textarea class="pc-input" readonly rows="8" aria-label="The exported setup" [value]="r.json"></textarea>
          </details>
          <div class="actions">
            <button class="pc-btn ghost" (click)="download(r)"><pc-icon name="download" [size]="13"></pc-icon> Download</button>
            <button class="pc-btn ghost" (click)="copy(r)"><pc-icon name="copy" [size]="13"></pc-icon> Copy</button>
            <button class="pc-btn primary" (click)="share(r)">Share in Discussions</button>
          </div>
        } @else {
          <div class="actions">
            <button class="pc-btn ghost" (click)="dismiss.emit()">Cancel</button>
            <button class="pc-btn primary" [disabled]="!name().trim() || busy()" (click)="run()">Export</button>
          </div>
        }
      </div>
    </pc-modal>
  `,
  styles: [`
    .body { display: flex; flex-direction: column; gap: 10px; }
    .field { display: flex; flex-direction: column; gap: 4px; font-size: 12px; color: var(--text-2); }
    .row { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
    .title { font-size: 13px; color: var(--text-1); }
    .sub { font-size: 12px; color: var(--text-3); }
    .note { font-size: 12px; color: var(--text-2); background: var(--raised); border-radius: 8px; padding: 8px 10px; }
    .note ul { margin: 4px 0 0; padding-left: 18px; }
    .file summary { font-size: 12px; color: var(--text-2); cursor: pointer; }
    .file textarea { width: 100%; box-sizing: border-box; margin-top: 6px; font-family: var(--font-mono); font-size: 11px; resize: vertical; }
    .actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 4px; }
  `],
})
export class SetupExportDialogComponent {
  private readonly setups = inject(SetupService);
  private readonly toast = inject(ToastService);

  readonly open = input(false);
  readonly serial = input<string | null>(null);
  readonly profile = input<string | null>(null);
  readonly dismiss = output<void>();

  readonly name = signal('');
  readonly description = signal('');
  readonly author = signal('');
  readonly keepDiscord = signal(false);
  readonly keepNotifications = signal(true);
  readonly result = signal<SetupExport | null>(null);
  readonly busy = signal(false);

  private readonly reset = effect(() => {
    if (this.open()) {
      const profile = this.profile() ?? '';
      untracked(() => {
        this.name.set(profile); this.description.set(''); this.author.set('');
        this.result.set(null); this.keepDiscord.set(false); this.keepNotifications.set(true);
      });
    }
  });

  run(): void {
    const serial = this.serial();
    const profile = this.profile();
    if (!serial || !profile) return;
    this.busy.set(true);
    this.setups.export(serial, {
      profile, name: this.name().trim(), description: this.description().trim() || undefined,
      author: this.author().trim() || undefined, keepDiscord: this.keepDiscord(), keepNotifications: this.keepNotifications(),
    }).subscribe({
      next: r => { this.result.set(r); this.busy.set(false); },
      error: e => { this.busy.set(false); this.toast.show(refusal(e, 'Could not export the setup'), { kind: 'error' }); },
    });
  }

  download(r: SetupExport): void {
    const url = URL.createObjectURL(new Blob([r.json], { type: 'application/json' }));
    const a = document.createElement('a');
    a.href = url;
    a.download = `${fileName(this.name())}.pcpanel-setup.json`;
    a.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  copy(r: SetupExport): void {
    copyText(r.json).then(
      () => this.toast.show('Setup copied'),
      () => this.toast.show('Could not copy', { kind: 'error' }));
  }

  share(r: SetupExport): void {
    // opened during the click, so the browser doesn't block it as a popup; it goes to the post once the link is built
    const tab = window.open('', '_blank');
    if (tab) tab.opener = null;
    this.setups.shareLink({ title: this.name().trim(), description: this.description().trim() || undefined, json: r.json }).subscribe({
      next: link => {
        if (!link.fits) {
          this.download(r);
          this.toast.show('Attach the downloaded file to your post');
        }
        if (tab) tab.location.href = link.url; else window.open(link.url, '_blank', 'noopener');
      },
      error: () => { tab?.close(); this.toast.show('Could not open the post', { kind: 'error' }); },
    });
  }
}

function fileName(name: string): string {
  return name.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/(^-|-$)/g, '') || 'setup';
}
