import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { Router } from '@angular/router';
import { DeviceStateService } from '../../services/device-state.service';
import { DeviceService } from '../../services/device.service';
import { DeviceCapabilitiesService } from '../../services/device-capabilities.service';
import { IconComponent } from '../icon/icon.component';
import { SliderComponent } from '../slider/slider.component';
import { SelectComponent, SelectOption } from '../select/select.component';
import { ToastService } from '../toast/toast.service';
import { ModalComponent } from '../modal/modal.component';

/**
 * The bottom bar of the app frame: the device's brightness, its profile and the Settings button. Without a device
 * the brightness and profile are disabled.
 *
 * While a brightness dial sets the brightness, or a button does until that dial turns, the saved value the slider
 * edits has no effect, so the slider is disabled and its tooltip names what sets it. A button's brightness on a device
 * without a brightness dial gives way to the slider.
 */
@Component({
  selector: 'pc-bottom-bar',
  standalone: true,
  imports: [IconComponent, SliderComponent, SelectComponent, ModalComponent],
  template: `
    <footer class="strip">
      @if (showBrightness() || !serial()) {
        <div class="brightness" [class.locked]="brightnessLock().locked" [attr.title]="brightnessLock().reason">
          <pc-icon name="sun" [size]="17" [strokeWidth]="1.8" class="sun"></pc-icon>
          <div class="bright">
            <pc-slider [value]="level()" [disabled]="brightnessLock().locked"
                       (valueChange)="onBrightnessInput($event)" (changeEnd)="commitBrightness($event)"></pc-slider>
          </div>
          <span class="bright-val mono">{{ level() }}%</span>
        </div>
      }

      <span class="spacer"></span>

      <pc-select microLabel="PROFILE" [options]="profileOptions()" [value]="currentProfile()"
                 (valueChange)="switchProfile($any($event))" footerLabel="New profile"
                 (footerAction)="newProfileOpen.set(true)"></pc-select>
      <button class="pc-btn primary icon" title="Settings" aria-label="Settings" (click)="openSettings()">
        <pc-icon name="settings" [size]="17" [strokeWidth]="1.8"></pc-icon>
      </button>
    </footer>

    <pc-modal [open]="newProfileOpen()" heading="New profile" (dismiss)="newProfileOpen.set(false)">
      <div class="np-body">
        <input class="pc-input" placeholder="Profile name" [value]="newProfileName()"
               (input)="newProfileName.set($any($event.target).value)" (keydown.enter)="createProfile()" autofocus>
        <div class="np-actions">
          <button class="pc-btn ghost" (click)="newProfileOpen.set(false)">Cancel</button>
          <button class="pc-btn primary" (click)="createProfile()">Create</button>
        </div>
      </div>
    </pc-modal>
  `,
  styles: [`
    :host { display: block; flex: none; }
    .strip { height: 74px; box-sizing: border-box; display: flex; align-items: center; gap: 20px; padding: 0 24px; border-top: 1px solid var(--line-soft); background: #0D0E12; }
    .brightness { display: flex; align-items: center; gap: 20px; }
    .brightness.locked .sun, .brightness.locked .bright-val { opacity: .5; }
    .sun { color: var(--accent); }
    .bright { width: 200px; }
    .bright-val { font-size: 12.5px; color: var(--accent); min-width: 34px; }
    .spacer { flex: 1; }
    .np-body { width: 280px; }
    .np-actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 14px; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class BottomBarComponent {
  private readonly state = inject(DeviceStateService);
  private readonly deviceService = inject(DeviceService);
  private readonly capsService = inject(DeviceCapabilitiesService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);

  readonly serial = input<string | null>(null);

  readonly newProfileOpen = signal(false);
  readonly newProfileName = signal('');

  private readonly snap = this.state.snapshotFor(this.serial);
  private readonly caps = this.capsService.forSerial(this.serial);
  private readonly pendingBrightness = signal<number | null>(null);

  /** Brightness slider shown only when the device has a global brightness control. */
  readonly showBrightness = this.caps.hasGlobalBrightness;

  readonly level = computed(() => this.pendingBrightness() ?? this.snap()?.lightingConfig?.globalBrightness ?? 0);
  /**
   * Whether the slider changes nothing, and why (its tooltip). A brightness dial always wins; a button's brightness
   * wins until its dial moves, or, without a dial, until the slider moves, so the slider stays usable then.
   */
  readonly brightnessLock = computed<{ locked: boolean; reason: string | null }>(() => {
    const s = this.snap();
    const owner = s?.brightnessOwner;
    if (!s) return { locked: true, reason: null };
    if (!owner) return { locked: false, reason: null };
    if (owner.analogIndex == null) {
      return { locked: false, reason: 'Set by a button (Run dial actions at a level) until you move this slider' };
    }
    const control = s.descriptor.analogInputs.find(a => a.index === owner.analogIndex)?.label ?? `K${owner.analogIndex + 1}`;
    const where = owner.profile && owner.profile !== s.currentProfile ? ` in profile “${owner.profile}”` : '';
    const reason = owner.source === 'BUTTON'
      ? `Set by a button (Run dial actions at a level) until you turn ${control}${where}`
      : `Set by the Brightness action on ${control}${where}`;
    return { locked: true, reason };
  });
  readonly profileOptions = computed<SelectOption[]>(() => (this.snap()?.profiles ?? []).map(p => ({ value: p, label: p })));
  readonly currentProfile = computed(() => this.snap()?.currentProfile ?? '');

  onBrightnessInput(v: number): void {
    this.pendingBrightness.set(v);
  }

  commitBrightness(v: number): void {
    const s = this.snap();
    if (!s) return;
    this.deviceService.setLighting(s.serial, { ...s.lightingConfig, globalBrightness: v })
      .subscribe({ error: () => this.toast.show('Could not set brightness', { kind: 'error' }) });
    setTimeout(() => this.pendingBrightness.set(null), 500);
  }

  switchProfile(name: string): void {
    const s = this.snap();
    if (!s || name === s.currentProfile) return;
    this.deviceService.switchProfile(s.serial, name).subscribe({
      next: () => this.toast.show(`Switched to ${name}`, { kind: 'success' }),
      error: () => this.toast.show('Profile switch failed', { kind: 'error' }),
    });
  }

  openSettings(): void { this.router.navigate(['/settings']); }

  createProfile(): void {
    const serial = this.serial();
    const name = this.newProfileName().trim();
    this.newProfileOpen.set(false);
    this.newProfileName.set('');
    if (!serial || !name) return;
    this.deviceService.createProfile(serial, name).subscribe({
      next: () => {
        this.state.patchProfiles(serial, ps => ps.includes(name) ? ps : [...ps, name]);
        this.deviceService.switchProfile(serial, name).subscribe({
          error: () => this.toast.show('Profile created, but switching to it failed', { kind: 'error' }),
        });
      },
      error: () => this.toast.show('Could not create profile', { kind: 'error' }),
    });
  }
}
