import { ConnectedPosition, OverlayModule } from '@angular/cdk/overlay';
import { HttpClient, httpResource } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { CommandShowVirtualDevice, ShortcutsDto, VirtualDeviceShortcutDto } from '../../models/generated/backend.types';
import { HistoryService } from '../../services/history.service';
import { safeResource } from '../../services/safe-resource';
import { SettingsService } from '../../services/settings.service';
import { IconComponent, KeyRecorderComponent, PopupFitDirective, ToastService } from '../../ui';
import { COMMAND_BY_TYPE, CommandDef } from '../commands/command-catalog';
import { CommandFieldsComponent } from '../commands/command-fields.component';
import { shortcutStatus } from './shortcut-status';

const REFRESH_MS = 1500;
const SHOW = COMMAND_BY_TYPE.get('device.show-virtual')!;

/**
 * The button above a virtual device for the keys that show it on the screen. They are one of the shortcuts of
 * Settings → Keyboard shortcuts, where it can do more.
 */
@Component({
  selector: 'pc-virtual-device-shortcut',
  imports: [OverlayModule, RouterLink, CommandFieldsComponent, IconComponent, KeyRecorderComponent, PopupFitDirective],
  template: `
    <button type="button" class="pc-btn ghost open-button" [class.open]="open()" [class.bad]="status()?.bad" [title]="keys() ? 'Keys that show this device on top of your other windows' : 'Choose keys that show this device on top of your other windows'"
            cdkOverlayOrigin #button="cdkOverlayOrigin" (click)="open.set(!open())">
      <pc-icon name="keyboard" [size]="15"></pc-icon> {{ keys() || 'Add a shortcut' }}
    </button>
    <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="button" [cdkConnectedOverlayOpen]="open()"
                 [cdkConnectedOverlayHasBackdrop]="true" cdkConnectedOverlayBackdropClass="cdk-overlay-transparent-backdrop"
                 [cdkConnectedOverlayPositions]="positions" [cdkConnectedOverlayWidth]="340" (backdropClick)="open.set(false)" (detach)="open.set(false)">
      <div class="pc-popup" [pcPopupFit]="button">
        <span class="micro-label">KEYBOARD SHORTCUT</span>
        <span class="hint">Press it in any app to show this device on top of your other windows.</span>
        @if (!keys() && shortcut.value(); as s) {
          <button type="button" class="pc-btn primary" (click)="set(s.suggested)">Use {{ s.suggested }}</button>
          <span class="hint">Or choose your own:</span>
        }
        <pc-key-recorder [shortcut]="true" [value]="keys()" (valueChange)="set($event)" (recordingChange)="recording($event)"></pc-key-recorder>
        @if (states.value()?.unavailable; as reason) { <span class="status bad">{{ reason }}</span> }
        @else if (status(); as text) { <span class="status" [class.bad]="text.bad">{{ text.text }}</span> }
        @if (toAllow(); as desktop) { <button type="button" class="pc-btn" (click)="allow()">Allow in {{ desktop }}</button> }
        <pc-command-fields [def]="showDef" [command]="$any(show())" (commandChange)="setShow($any($event))" slotKind="button"></pc-command-fields>
        <div class="foot">
          <a routerLink="/settings/shortcuts">All shortcuts</a>
          @if (keys()) { <button type="button" class="pc-btn ghost" (click)="set('')"><pc-icon name="trash" [size]="13"></pc-icon> Remove</button> }
        </div>
      </div>
    </ng-template>
  `,
  styles: [`
    :host { display: contents; }
    .open-button { flex: none; white-space: nowrap; }
    .open-button.bad { color: var(--err-text); }
    .micro-label { color: var(--text-3); }
    .hint, .status { font-size: 12px; line-height: 1.45; color: var(--text-2); }
    .status.bad { color: var(--err-text); }
    .foot { display: flex; align-items: center; justify-content: space-between; min-height: 32px; }
    .foot a { font-size: 12.5px; color: var(--accent-fg); text-decoration: none; }
    .foot a:hover { text-decoration: underline; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class VirtualDeviceShortcutComponent {
  private readonly http = inject(HttpClient);
  private readonly history = inject(HistoryService);
  private readonly settings = inject(SettingsService);
  private readonly toast = inject(ToastService);

  readonly serial = input.required<string>();
  readonly open = signal(false);
  private readonly url = computed(() => `/api/shortcuts/virtual-device/${encodeURIComponent(this.serial())}`);
  readonly shortcut = safeResource(httpResource<VirtualDeviceShortcutDto>(() => this.url()));
  readonly states = safeResource(httpResource<ShortcutsDto>(() => '/api/shortcuts'));
  readonly keys = computed(() => this.shortcut.value()?.keys ?? '');
  readonly status = computed(() => {
    const id = this.shortcut.value()?.id;
    return id ? shortcutStatus(this.states.value(), id, this.keys()) : null;
  });
  /** How the device is shown, all but which one. */
  readonly showDef: CommandDef = { ...SHOW, fields: SHOW.fields.filter(f => f.kind !== 'select-live') };
  /** What was chosen before there were keys to save it with. */
  private readonly chosen = signal<{ serial: string; show: CommandShowVirtualDevice } | null>(null);
  readonly show = computed(() => {
    const chosen = this.chosen();
    return !this.keys() && chosen?.serial === this.serial() ? chosen.show : this.shortcut.value()?.show ?? SHOW.buildEmpty() as unknown as CommandShowVirtualDevice;
  });
  /** The desktop that still has to be asked about this shortcut. */
  readonly toAllow = computed(() => {
    const states = this.states.value();
    const id = this.shortcut.value()?.id;
    return states?.desktop && !states.unavailable && states.states.some(s => s.id === id && s.status === 'NOT_ALLOWED') ? states.desktop : null;
  });

  readonly positions: ConnectedPosition[] = [
    { originX: 'start', originY: 'bottom', overlayX: 'start', overlayY: 'top', offsetY: 6 },
    { originX: 'start', originY: 'top', overlayX: 'start', overlayY: 'bottom', offsetY: -6 },
  ];

  constructor() {
    effect(() => {
      if (this.history.applied()) untracked(() => { this.shortcut.reload(); this.states.reload(); });
    });
    // The system answers a little later whether it gives the keys.
    effect(onCleanup => {
      if (!this.open()) return;
      const timer = setInterval(() => this.states.reload(), REFRESH_MS);
      onCleanup(() => clearInterval(timer));
    });
  }

  /** Without keys the shortcut goes. */
  set(keys: string): void { this.save(keys, this.show()); }

  setShow(show: CommandShowVirtualDevice): void {
    this.chosen.set({ serial: this.serial(), show });
    if (this.keys()) this.save(this.keys(), show);
  }

  private save(keys: string, show: CommandShowVirtualDevice): void {
    this.http.put<VirtualDeviceShortcutDto>(this.url(), { keys, show }).subscribe({
      next: saved => {
        this.shortcut.set(saved);
        this.states.reload();
        this.settings.settings.reload();
        this.history.refreshSoon();
      },
      error: () => this.toast.show('Could not save the shortcut', { kind: 'error' }),
    });
  }

  /** While keys are recorded no shortcut may take them. */
  recording(on: boolean): void { this.http.put<void>('/api/shortcuts/recording', { recording: on }).subscribe({ error: () => {} }); }

  allow(): void {
    this.http.post<void>('/api/shortcuts/allow', {}).subscribe({ error: () => this.toast.show('Could not ask for the shortcuts', { kind: 'error' }) });
  }
}
