import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import { OnboardingService } from './services/onboarding.service';
import { SettingsService } from './services/settings.service';
import { PlatformService } from './services/platform.service';
import { AutostartService } from './services/autostart.service';
import { DebugService } from './services/debug.service';
import { DeviceStateService } from './services/device-state.service';
import { OnboardingIntegrationsComponent } from './onboarding-integrations.component';
import { IconComponent, ModalComponent, ToggleComponent } from './ui';
import { ToastService } from './ui/toast/toast.service';

const GITHUB_URL = 'https://github.com/nvdweem/PCPanel';

/**
 * Shows the first-run welcome dialog or the post-install/update dialog once on startup, based on the
 * backend onboarding hint. Both offer the integrations and how PCPanel starts, and explain that the app
 * keeps running in the tray. Hosted at the app root so it overlays regardless of route.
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
          <div class="startup-row">
            <div class="startup-text">
              <div class="startup-label">Open PCPanel when it starts</div>
              <div class="startup-sub">{{ trayNote() }}</div>
            </div>
            <pc-toggle [value]="openOnStartup()" (valueChange)="setOpenOnStartup($event)"></pc-toggle>
          </div>
          @if (platform.os() !== 'mac') {
            <div class="startup-row">
              <div class="startup-text">
                <div class="startup-label">Open in its own window</div>
                <div class="startup-sub">Shows PCPanel in an app window instead of a browser tab. Also in the tray menu.</div>
              </div>
              <pc-toggle [value]="appWindow()" (valueChange)="setAppWindow($event)"></pc-toggle>
            </div>
          }
          @if (autostart.supported()) {
            <div class="startup-row">
              <div class="startup-text">
                <div class="startup-label">{{ autostart.label() }}</div>
                @if (autostart.elevatedTask()) {
                  <div class="startup-sub">Set up by the installer to run as administrator.</div>
                } @else {
                  <div class="startup-sub">Starts PCPanel in the system tray when you sign in.</div>
                }
              </div>
              <pc-toggle [value]="autostart.enabled()" [disabled]="autostart.elevatedTask()"
                         (valueChange)="autostart.set($event)"></pc-toggle>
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
    .link { display: inline-flex; align-items: center; gap: 6px; font-size: 13px; color: var(--accent); text-decoration: none; width: fit-content; }
    .link:hover { text-decoration: underline; }
    app-onboarding-integrations { margin-top: 2px; padding-top: 16px; border-top: 1px solid var(--line); }
    .startup-row { display: flex; align-items: center; gap: 16px; padding-top: 2px; }
    .startup-text { flex: 1; }
    .startup-label { font-size: 13px; color: var(--text-1); font-weight: 500; }
    .startup-sub { font-size: 11.5px; color: var(--text-3); line-height: 1.5; margin-top: 2px; }
    .actions { display: flex; justify-content: flex-end; margin-top: 16px; }
  `],
})
export class OnboardingComponent {
  private readonly onboarding = inject(OnboardingService);
  private readonly settings = inject(SettingsService);
  readonly platform = inject(PlatformService);
  private readonly toast = inject(ToastService);
  readonly autostart = inject(AutostartService);
  private readonly debug = inject(DebugService);
  private readonly deviceState = inject(DeviceStateService);
  private connectedWas = false;

  readonly githubUrl = GITHUB_URL;
  private readonly dismissed = signal(false);
  private readonly info = this.onboarding.info;

  readonly version = computed(() => this.info()?.version ?? '');
  readonly changelogUrl = computed(() => this.info()?.changelogUrl ?? '');
  readonly openOnStartup = computed(() => this.settings.current()?.openBrowserOnStartup ?? false);
  readonly appWindow = computed(() => this.settings.current()?.appWindow ?? false);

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
      ? 'PCPanel keeps running in the menu bar — click its icon any time to reopen this page.'
      : 'PCPanel keeps running in your system tray — click its icon any time to reopen this page.');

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

  setOpenOnStartup(on: boolean): void {
    const cur = this.settings.current();
    if (!cur) return;
    this.settings.updateSettings({ ...cur, openBrowserOnStartup: on }).subscribe({
      next: () => this.settings.settings.reload(),
    });
  }

  setAppWindow(on: boolean): void {
    const cur = this.settings.current();
    if (!cur) return;
    this.settings.updateSettings({ ...cur, appWindow: on }).subscribe({
      next: () => {
        this.settings.settings.reload();
        if (on) this.toast.show('PCPanel opened in its own window', { sub: 'You can close this tab.' });
      },
    });
  }

  dismiss(): void {
    // A Debug-page preview just closes (don't acknowledge the real backend intent).
    if (this.debug.onboardingPreview()) {
      this.debug.previewOnboarding('');
      return;
    }
    this.dismissed.set(true);
    this.onboarding.ack();
  }
}
