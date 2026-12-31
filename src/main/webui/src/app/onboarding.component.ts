import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import { OnboardingService } from './services/onboarding.service';
import { SettingsService } from './services/settings.service';
import { SettingsDto } from './models/generated/backend.types';
import { PlatformService } from './services/platform.service';
import { AutostartService } from './services/autostart.service';
import { GnomeFocusService } from './services/gnome-focus.service';
import { DebugService } from './services/debug.service';
import { DeviceStateService } from './services/device-state.service';
import { OnboardingIntegrationsComponent } from './onboarding-integrations.component';
import { IconComponent, ModalComponent, ToggleComponent } from './ui';
import { ConfirmService } from './ui/confirm/confirm.service';
import { ToastService } from './ui/toast/toast.service';

const GITHUB_URL = 'https://github.com/nvdweem/PCPanel';

/**
 * Shows the first-run welcome dialog or the post-install/update dialog once on startup, based on the
 * backend onboarding hint. Both offer the integrations and how PCPanel starts and opens (the update dialog on Linux also force
 * volume, which only new installations have on, and on GNOME the extension that focus volume needs while it does not run), and explain that the app
 * keeps running in the tray. Starting with Windows is left out, as the installer asks for it, unless an administrator
 * startup needs correcting. Closing the welcome dialog with
 * starting at login still off asks about it once more; the update dialog never does. Hosted at the app root so it overlays regardless of route.
 */
@Component({
  selector: 'app-onboarding',
  standalone: true,
  imports: [ModalComponent, ToggleComponent, IconComponent, OnboardingIntegrationsComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <pc-modal [open]="view() !== null" [heading]="view() === 'post-install' ? 'PCPanel is up to date' : 'Welcome to PCPanel'"
              [width]="540" (dismiss)="dismiss()">
      @if (view(); as view) {
        <div class="ob">
          @if (view === 'new-user') {
            <p class="lead">Thanks for installing PCPanel — third-party control software for PCPanel devices and MIDI controllers.</p>
            <p class="body">A PCPanel is detected as soon as you plug it in over USB; add a MIDI controller with the + next to your
              devices. Then click a knob, slider or button on the device view to choose what it controls.</p>
            <a class="link" [href]="githubUrl" target="_blank" rel="noopener noreferrer">
              <pc-icon name="external-link" [size]="13"></pc-icon> Setup &amp; usage instructions on GitHub
            </a>
          } @else {
            <p class="lead">PCPanel has been updated{{ version() ? ' to ' + version() : '' }} and is running again.</p>
            @if (changelogUrl()) {
              <a class="link" [href]="changelogUrl()" target="_blank" rel="noopener noreferrer">
                <pc-icon name="external-link" [size]="13"></pc-icon> What's new in this version
              </a>
            }
          }
          <p class="body">{{ trayNote() }}</p>
          @if (offersAutostart()) {
            <div class="startup-row">
              <div class="startup-text">
                <div class="startup-label">{{ autostart.label() }}</div>
                <div class="startup-sub">Your PCPanel works right away, without opening this app first. It waits in the system tray.</div>
              </div>
              <pc-toggle [value]="startsAtLogin()" (valueChange)="setAutostart($event)"></pc-toggle>
            </div>
          }
          @if (autostart.elevatedTaskUnsafe()) {
            <div class="startup-row">
              <div class="startup-text">
                <div class="startup-label">{{ autostart.label() }}</div>
                <div class="startup-sub warn">PCPanel starts as administrator from a folder that any program can change, so another program could use it to get administrator rights. To keep starting it as administrator, run the installer again and choose <em>Install for all users</em>.</div>
              </div>
              <button class="pc-btn" (click)="autostart.set(true)">Start without administrator rights</button>
            </div>
          }
          @if (platform.os() !== 'mac') {
            <div class="startup-row">
              <div class="startup-text">
                <div class="startup-label">Open in its own window</div>
                <div class="startup-sub">Turn this off to use a tab in your browser instead, which takes less memory while PCPanel is open.</div>
              </div>
              <pc-toggle [value]="appWindow()" (valueChange)="setAppWindow($event)"></pc-toggle>
            </div>
          }
          @if (view === 'post-install' && platform.os() === 'linux') {
            <div class="startup-row">
              <div class="startup-text">
                <div class="startup-label">Force volume</div>
                <div class="startup-sub">Keeps an app at its control's level when its volume changes by itself; some apps go back to 100% with every new song.</div>
              </div>
              <pc-toggle [value]="forceVolume()" (valueChange)="setForceVolume($event)"></pc-toggle>
            </div>
          }
          @if (gnomeFocus.problem()) {
            <div class="startup-row">
              <div class="startup-text">
                <div class="startup-label">Focused app on GNOME</div>
                <div class="startup-sub">Focus volume needs a small GNOME extension that tells PCPanel, and only PCPanel, which app is in front.</div>
                <div class="startup-sub warn">{{ gnomeFocus.unavailable() ?? (gnomeFocus.waitsForLogin() ? 'Log out and in again to start it.' : 'Focus volume does not work until you switch this on and log out and in again.') }}</div>
              </div>
              <pc-toggle [value]="gnomeFocus.installed()" [disabled]="!gnomeFocus.installed() && !!gnomeFocus.unavailable()" (valueChange)="gnomeFocus.set($event)"></pc-toggle>
            </div>
          }
          <app-onboarding-integrations [onlyNew]="view === 'post-install'" (leave)="dismiss()"></app-onboarding-integrations>
        </div>
        <div class="actions"><button class="pc-btn primary" (click)="dismiss()">{{ view === 'new-user' ? 'Get started' : 'Done' }}</button></div>
      }
    </pc-modal>
  `,
  styles: [`
    /* Scrolls on a small window; the button below it stays in view. */
    .ob { display: flex; flex-direction: column; gap: 14px; max-height: calc(100vh - 170px); overflow-y: auto; margin-right: -10px; padding-right: 10px; }
    .ob > * { flex: none; }
    .lead { font-size: 14px; color: var(--text-1); margin: 0; line-height: 1.5; }
    .body { font-size: 12.5px; color: var(--text-2); margin: 0; line-height: 1.6; }
    .link { display: inline-flex; align-items: center; gap: 6px; font-size: 13px; color: var(--accent-fg); text-decoration: none; width: fit-content; }
    .link:hover { text-decoration: underline; }
    app-onboarding-integrations { margin-top: 2px; padding-top: 16px; border-top: 1px solid var(--line); }
    .startup-row { display: flex; align-items: center; gap: 16px; padding-top: 2px; }
    .startup-text { flex: 1; }
    .startup-label { font-size: 13px; color: var(--text-1); font-weight: 500; }
    .startup-sub { font-size: 11.5px; color: var(--text-3); line-height: 1.5; margin-top: 2px; }
    .startup-sub.warn { color: var(--warn-text, var(--warn)); }
    .actions { display: flex; justify-content: flex-end; margin-top: 16px; }
  `],
})
export class OnboardingComponent {
  private readonly onboarding = inject(OnboardingService);
  private readonly settings = inject(SettingsService);
  readonly platform = inject(PlatformService);
  private readonly toast = inject(ToastService);
  readonly autostart = inject(AutostartService);
  readonly gnomeFocus = inject(GnomeFocusService);
  private readonly debug = inject(DebugService);
  private readonly deviceState = inject(DeviceStateService);
  private readonly confirm = inject(ConfirmService);
  private connectedWas = false;
  private asking = false;

  readonly githubUrl = GITHUB_URL;
  private readonly dismissed = signal(false);
  private readonly info = this.onboarding.info;

  readonly version = computed(() => this.info()?.version ?? '');
  readonly changelogUrl = computed(() => this.info()?.changelogUrl ?? '');
  readonly appWindow = computed(() => this.settings.current()?.appWindow ?? false);

  readonly forceVolume = computed(() => this.settings.current()?.forceVolume ?? false);

  readonly offersAutostart = computed(() => this.autostart.supported() && this.platform.os() !== 'windows');
  /** What was picked here, ahead of the backend's answer. */
  private readonly autostartPick = signal<boolean | null>(null);
  readonly startsAtLogin = computed(() => this.autostartPick() ?? this.autostart.enabled());

  /** Which dialog to show, or null. A Debug-page preview wins; otherwise the backend onboarding intent
   *  (until dismissed). */
  readonly view = computed<'new-user' | 'post-install' | null>(() => {
    const preview = this.debug.onboardingPreview();
    if (preview === 'new-user' || preview === 'post-install') return preview;
    if (this.dismissed()) return null;
    const intent = this.info()?.intent;
    return intent === 'new-user' || intent === 'post-install' ? intent : null;
  });

  readonly trayNote = computed(() =>
    this.platform.os() === 'mac'
      ? 'PCPanel keeps running in the menu bar — click its icon any time to open it again.'
      : 'PCPanel keeps running in your system tray — click its icon any time to open it again.');

  constructor() {
    this.onboarding.load();
    // Re-check onboarding each time the websocket (re)connects. After an auto-update the app restarts and
    // this same tab reconnects; the backend then reports the "just updated" intent (installer arg
    // /updated), which surfaces the post-install dialog here without a new tab being opened.
    effect(() => {
      const connected = this.deviceState.connected();
      if (connected && !this.connectedWas) {
        this.dismissed.set(false);
        this.onboarding.load();
      }
      this.connectedWas = connected;
    });
  }

  setAutostart(on: boolean): void {
    this.autostartPick.set(on);
    this.autostart.set(on);
  }

  setAppWindow(on: boolean): void {
    this.save({ appWindow: on }, () => {
      if (on) this.toast.show('PCPanel opened in its own window', { sub: 'You can close this tab.' });
    });
  }

  setForceVolume(on: boolean): void {
    this.save({ forceVolume: on });
  }

  /** Saves a setting picked here; shown at once, so a next pick builds on it. */
  private save(change: Partial<SettingsDto>, done?: () => void): void {
    const cur = this.settings.current();
    if (!cur) return;
    const next = { ...cur, ...change };
    this.settings.settings.set(next);
    this.settings.updateSettings(next).subscribe({
      next: () => {
        this.settings.settings.reload();
        done?.();
      },
      error: () => {
        this.settings.settings.reload();
        this.toast.show('Could not save settings', { kind: 'error' });
      },
    });
  }

  async dismiss(): Promise<void> {
    if (this.asking) return;
    if (this.view() === 'new-user' && this.offersAutostart() && !this.startsAtLogin()) {
      this.asking = true;
      const start = await this.confirm.ask({
        title: `${this.autostart.label()}?`,
        message: 'Your knobs and buttons only work while PCPanel is running. If it doesn\'t start by itself, you open it yourself every time. You can change this later under Settings → General.',
        ok: 'Start when I sign in',
        cancel: 'Not now',
        mustChoose: true,
      });
      this.asking = false;
      if (start) this.setAutostart(true);
    }
    this.close();
  }

  private close(): void {
    this.autostartPick.set(null);
    // A Debug-page preview just closes (don't acknowledge the real backend intent).
    if (this.debug.onboardingPreview()) {
      this.debug.previewOnboarding('');
      return;
    }
    this.dismissed.set(true);
    this.onboarding.ack();
  }
}
