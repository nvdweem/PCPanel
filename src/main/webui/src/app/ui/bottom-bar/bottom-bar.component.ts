import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { Router } from '@angular/router';
import { DeviceStateService } from '../../services/device-state.service';
import { DeviceService } from '../../services/device.service';
import { DeviceCapabilitiesService } from '../../services/device-capabilities.service';
import { IconComponent } from '../icon/icon.component';
import { SliderComponent } from '../slider/slider.component';
import { ToastService } from '../toast/toast.service';
import { ProfileSelectComponent } from '../profile-select/profile-select.component';
import { LightingEditor } from '../../features/lighting/lighting-editor.service';

/**
 * The bottom bar of the app frame: the device's brightness, its profile and the Settings button. Without a device
 * (none, or disconnected) the brightness and profile are disabled.
 *
 * While a brightness dial sets the brightness, or a button does until that dial turns, the saved value the slider
 * edits has no effect, so the slider is disabled and its tooltip names what sets it. A button's brightness on a device
 * without a brightness dial gives way to the slider.
 */
@Component({
  selector: 'pc-bottom-bar',
  standalone: true,
  imports: [IconComponent, SliderComponent, ProfileSelectComponent],
  template: `
    <footer class="strip">
      @if (showBrightness() || !snap()) {
        <div class="brightness" [class.locked]="brightnessLock().locked" [class.off]="!snap()"
             [attr.aria-disabled]="!snap() || null" [attr.title]="brightnessLock().reason">
          <pc-icon name="sun" [size]="17" [strokeWidth]="1.8" class="sun"></pc-icon>
          <div class="bright">
            <pc-slider [value]="level()" [disabled]="brightnessLock().locked"
                       (valueChange)="onBrightnessInput($event)" (changeEnd)="commitBrightness($event)"></pc-slider>
          </div>
          <span class="bright-val mono">{{ level() }}%</span>
        </div>
      }

      <span class="spacer"></span>

      <pc-profile-select [serial]="serial()"></pc-profile-select>
      <button class="pc-btn primary icon" title="Settings" aria-label="Settings" (click)="openSettings()">
        <pc-icon name="settings" [size]="17" [strokeWidth]="1.8"></pc-icon>
      </button>
    </footer>

  `,
  styles: [`
    :host { display: block; flex: none; }
    .strip { height: 74px; box-sizing: border-box; display: flex; align-items: center; gap: 20px; padding: 0 24px; border-top: 1px solid var(--line-soft); background: var(--bar); }
    .brightness { display: flex; align-items: center; gap: 20px; }
    .brightness.locked .sun, .brightness.locked .bright-val { opacity: .5; }
    .brightness.off { opacity: .4; }
    .sun { color: var(--accent-fg); }
    .bright { width: 200px; }
    .bright-val { font-size: 12.5px; color: var(--accent-fg); min-width: 34px; }
    .spacer { flex: 1; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class BottomBarComponent {
  private readonly state = inject(DeviceStateService);
  private readonly deviceService = inject(DeviceService);
  private readonly capsService = inject(DeviceCapabilitiesService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  /** The page's lighting editor: brightness is part of the lighting, so it is saved through the same copy, or the
   *  two would overwrite each other's edits. */
  private readonly lighting = inject(LightingEditor, { optional: true });
  private readonly editorOwns = computed(() => !!this.lighting && this.lighting.serial() === this.serial() && !!this.lighting.config());

  readonly serial = input<string | null>(null);
  /** The device's name while it is disconnected, for the brightness slider's tooltip. */
  readonly disconnectedName = input<string | null>(null);

  readonly snap = this.state.snapshotFor(this.serial);
  private readonly caps = this.capsService.forSerial(this.serial);
  private readonly pendingBrightness = signal<number | null>(null);

  /** Brightness slider shown only when the device has a global brightness control. */
  readonly showBrightness = this.caps.hasGlobalBrightness;

  readonly level = computed(() => this.editorOwns()
    ? (this.lighting!.config()?.globalBrightness ?? 0)
    : (this.pendingBrightness() ?? this.snap()?.lightingConfig?.globalBrightness ?? 0));
  /**
   * Whether the slider changes nothing, and why (its tooltip). A brightness dial always wins; a button's brightness
   * wins until its dial moves, or, without a dial, until the slider moves, so the slider stays usable then.
   */
  readonly brightnessLock = computed<{ locked: boolean; reason: string | null }>(() => {
    const s = this.snap();
    const owner = s?.brightnessOwner;
    if (!s) {
      const name = this.disconnectedName();
      return { locked: true, reason: name ? `${name} is disconnected` : 'No device connected' };
    }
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

  onBrightnessInput(v: number): void {
    if (this.editorOwns()) { this.lighting!.set('globalBrightness', v); return; }
    this.pendingBrightness.set(v);
  }

  commitBrightness(v: number): void {
    if (this.editorOwns()) { this.lighting!.set('globalBrightness', v); return; }
    const s = this.snap();
    if (!s) return;
    this.deviceService.setLighting(s.serial, { ...s.lightingConfig, globalBrightness: v })
      .subscribe({ error: () => this.toast.show('Could not set brightness', { kind: 'error' }) });
    setTimeout(() => this.pendingBrightness.set(null), 500);
  }

  openSettings(): void { this.router.navigate(['/settings']); }
}
