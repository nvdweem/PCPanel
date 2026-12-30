import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { ConnectedPosition, OverlayModule } from '@angular/cdk/overlay';
import { CdkDragDrop, DragDropModule, moveItemInArray } from '@angular/cdk/drag-drop';
import { forkJoin } from 'rxjs';
import { DeviceStateService } from '../../services/device-state.service';
import { DeviceService } from '../../services/device.service';
import { IntegrationDataService } from '../../features/commands/integration-data.service';
import { ProfileSettingsDto } from '../../models/generated/backend.types';
import { AppPickerComponent } from '../app-picker/app-picker.component';
import { IconComponent } from '../icon/icon.component';
import { PopupFitDirective } from '../popup-fit.directive';
import { ModalComponent } from '../modal/modal.component';
import { ToastService } from '../toast/toast.service';
import { ToggleComponent } from '../toggle/toggle.component';
import { SetupExportDialogComponent } from '../../features/setups/setup-export-dialog.component';
import { SetupImportDialogComponent } from '../../features/setups/setup-import-dialog.component';

/**
 * The bottom bar's PROFILE select. Its list switches profiles, reorders them by drag, tags the main profile and the
 * base layer, and opens a profile's settings from the gear on its row: rename, delete, the apps that activate it,
 * returning to the main profile, and making it the main profile or the base layer.
 */
@Component({
  selector: 'pc-profile-select',
  standalone: true,
  imports: [OverlayModule, DragDropModule, IconComponent, ToggleComponent, AppPickerComponent, ModalComponent, PopupFitDirective,
    SetupExportDialogComponent, SetupImportDialogComponent],
  template: `
    <button type="button" class="trigger" role="combobox" [attr.aria-expanded]="listOpen()" [disabled]="!serial()"
            [attr.title]="serial() ? null : 'No device connected'"
            cdkOverlayOrigin #trigger="cdkOverlayOrigin" (click)="toggleList()">
      <span class="micro-label">PROFILE</span>
      <span class="val" [attr.title]="current()">{{ current() }}</span>
      <pc-icon name="chevron-down" [size]="13" [strokeWidth]="2.5"></pc-icon>
    </button>

    <!-- The list -->
    <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="trigger" [cdkConnectedOverlayOpen]="listOpen()"
                 [cdkConnectedOverlayHasBackdrop]="true" cdkConnectedOverlayBackdropClass="cdk-overlay-transparent-backdrop"
                 [cdkConnectedOverlayPositions]="above" [cdkConnectedOverlayWidth]="290"
                 (backdropClick)="listOpen.set(false)" (detach)="listOpen.set(false)">
      <div class="pc-popup list" role="listbox" [pcPopupFit]="trigger" pcPopupFitSide="above">
        <div class="opts" cdkDropList (cdkDropListDropped)="drop($event)">
          @for (p of profiles(); track p) {
            <div class="opt" cdkDrag cdkDragLockAxis="y" role="option" [attr.aria-selected]="p === current()" [class.selected]="p === current()"
                 (click)="switchTo(p)">
              <span class="grip" cdkDragHandle title="Drag to reorder" (click)="$event.stopPropagation()"><pc-icon name="grip" [size]="14"></pc-icon></span>
              <span class="opt-label" [attr.title]="p">{{ p }}</span>
              @if (p === mainProfile()) { <span class="tag mono">MAIN</span> }
              @if (p === baseLayer()) { <span class="tag mono">BASE LAYER</span> }
              <span class="check">@if (p === current()) { <pc-icon name="check" [size]="14" [strokeWidth]="3"></pc-icon> }</span>
              <button type="button" class="opt-gear" [class.accent]="customized(p)" title="Profile settings" aria-label="Profile settings"
                      (click)="$event.stopPropagation(); openSettings(p)">
                <pc-icon name="settings" [size]="14" [strokeWidth]="1.8"></pc-icon>
              </button>
            </div>
          }
        </div>
        <div class="divider"></div>
        <button type="button" class="opt footer" (click)="listOpen.set(false); newOpen.set(true)">
          <pc-icon name="plus" [size]="14"></pc-icon> New profile
        </button>
        <button type="button" class="opt footer" (click)="listOpen.set(false); importOpen.set(true)">
          <pc-icon name="download" [size]="14"></pc-icon> New profile from a setup…
        </button>
      </div>
    </ng-template>

    <!-- One profile's settings -->
    <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="trigger" [cdkConnectedOverlayOpen]="!!editing()"
                 [cdkConnectedOverlayHasBackdrop]="true" cdkConnectedOverlayBackdropClass="cdk-overlay-transparent-backdrop"
                 [cdkConnectedOverlayPositions]="above" [cdkConnectedOverlayWidth]="460"
                 (backdropClick)="closeSettings()" (detach)="closeSettings()">
      @if (editing(); as ps) {
        <div class="pc-popup settings" [pcPopupFit]="trigger" pcPopupFitSide="above">
          <div class="ps-head">
            @if (renaming()) {
              <input class="pc-inline-name name-input" [value]="ps.name" autofocus
                     (keydown.enter)="commitRename($any($event.target).value)" (keydown.escape)="renaming.set(false)"
                     (blur)="commitRename($any($event.target).value)">
            } @else {
              <span class="name" [attr.title]="ps.name" (click)="renaming.set(true)">{{ ps.name }}</span>
              <button class="pencil" title="Rename profile" aria-label="Rename profile" (click)="renaming.set(true)"><pc-icon name="pencil" [size]="13"></pc-icon></button>
            }
            <span class="spacer"></span>
            <button class="prof-del" [disabled]="profiles().length <= 1"
                    [title]="profiles().length > 1 ? 'Delete profile' : 'The last profile cannot be deleted'" aria-label="Delete profile"
                    (click)="pendingDelete.set(ps.name)">
              <pc-icon name="trash" [size]="14"></pc-icon>
            </button>
          </div>

          <div class="pc-card ps-card">
            <div class="ps-block">
              <div class="ps-title">Activate when these apps are focused</div>
              <div class="ps-sub">Switch to this profile automatically when one of these apps comes to the foreground.</div>
              <div class="ps-apps">
                @for (app of ps.activateApplications; track app) {
                  <span class="pc-chip ps-chip">
                    {{ app }}
                    <button class="ps-chip-x" (click)="removeApp(app)" title="Remove" aria-label="Remove"><pc-icon name="x" [size]="11"></pc-icon></button>
                  </span>
                }
              </div>
              <div class="ps-add">
                <button class="pc-btn ghost ps-pick" cdkOverlayOrigin #ap="cdkOverlayOrigin" (click)="appPickerOpen.set(true); integrations.refreshProcesses()">
                  <pc-icon name="plus" [size]="13"></pc-icon> Add app
                </button>
                <input class="pc-input ps-manual" placeholder="or type an executable name…" [value]="newApp()"
                       (input)="newApp.set($any($event.target).value)" (keydown.enter)="addManual()">
                <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="ap" [cdkConnectedOverlayOpen]="appPickerOpen()"
                             [cdkConnectedOverlayHasBackdrop]="true" cdkConnectedOverlayBackdropClass="cdk-overlay-transparent-backdrop"
                             [cdkConnectedOverlayWidth]="300" [cdkConnectedOverlayOffsetY]="6"
                             (backdropClick)="appPickerOpen.set(false)" (detach)="appPickerOpen.set(false)">
                  <pc-app-picker [items]="integrations.processItems()" (picked)="onAppPicked($event)"></pc-app-picker>
                </ng-template>
              </div>
            </div>
            <div class="ps-divider"></div>
            <div class="ps-row" [class.disabled]="!ps.activateApplications.length">
              <div class="ps-text">
                <div class="ps-title">Return to main profile when focus is lost</div>
                <div class="ps-sub">When a triggering app loses focus, switch back to the main profile.</div>
              </div>
              <pc-toggle [value]="ps.focusBackOnLost" [disabled]="!ps.activateApplications.length"
                         (valueChange)="save({ focusBackOnLost: $event })"></pc-toggle>
            </div>
          </div>

          <div class="ps-buttons">
            <button class="pc-btn ghost" [disabled]="ps.isMainProfile"
                    title="The fallback profile when no app-specific profile is active."
                    (click)="save({ isMainProfile: true })">Make main profile</button>
            <button class="pc-btn ghost" [disabled]="ps.isBaseLayer"
                    title="Fallback for any control other profiles leave unconfigured or unlit — actions and mute colors included."
                    (click)="save({ isBaseLayer: true })">Make base layer</button>
            <button class="pc-btn ghost" (click)="exportFor.set(ps.name); closeSettings()">Share as a setup…</button>
          </div>
        </div>
      }
    </ng-template>

    <pc-modal [open]="newOpen()" heading="New profile" (dismiss)="newOpen.set(false)">
      <div class="np-body">
        <input class="pc-input" placeholder="Profile name" [value]="newName()"
               (input)="newName.set($any($event.target).value)" (keydown.enter)="createProfile()" autofocus>
        <div class="np-actions">
          <button class="pc-btn ghost" (click)="newOpen.set(false)">Cancel</button>
          <button class="pc-btn primary" (click)="createProfile()">Create</button>
        </div>
      </div>
    </pc-modal>

    <pc-setup-export-dialog [open]="exportFor() !== null" [serial]="serial()" [profile]="exportFor()" (dismiss)="exportFor.set(null)"></pc-setup-export-dialog>
    <pc-setup-import-dialog [open]="importOpen()" [serial]="serial()" (dismiss)="importOpen.set(false)"
                            (added)="setupAdded($event)"></pc-setup-import-dialog>

    <pc-modal [open]="pendingDelete() !== null" heading="Delete profile?" (dismiss)="pendingDelete.set(null)">
      <div class="np-body">
        <p class="del-msg">"{{ pendingDelete() }}" and its assignments will be removed. This can't be undone.</p>
        <div class="np-actions">
          <button class="pc-btn ghost" (click)="pendingDelete.set(null)">Cancel</button>
          <button class="pc-btn danger" (click)="confirmDelete()">Delete</button>
        </div>
      </div>
    </pc-modal>
  `,
  styles: [`
    :host { display: inline-flex; }
    .trigger {
      display: inline-flex; align-items: center; gap: 9px; cursor: pointer;
      background: var(--panel); border: 1px solid var(--raised-line); border-radius: var(--r-md);
      padding: 9px 13px; color: var(--text-1); font-family: var(--font-ui); font-size: 13px;
    }
    .trigger:hover:not(:disabled) { border-color: var(--line-2); }
    .trigger:focus-visible { outline: 2px solid var(--accent); outline-offset: 1px; }
    .trigger:disabled { opacity: .4; cursor: not-allowed; }
    .micro-label { font-family: var(--font-mono); font-size: 10px; color: var(--text-3); letter-spacing: .04em; }
    .val { max-width: 200px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    pc-icon { color: var(--text-2); }

    .list { padding: 6px; gap: 0; }
    .opts { display: flex; flex-direction: column; }
    .opt {
      display: flex; align-items: center; gap: 9px; width: 100%; box-sizing: border-box; text-align: left;
      border: none; background: transparent; color: var(--text-soft); cursor: pointer;
      font-family: var(--font-ui); font-size: 13px; padding: 7px 8px 7px 6px; border-radius: 7px;
    }
    .opt:hover { background: var(--row-hover); }
    .check { flex: none; width: 14px; display: inline-flex; }
    .check pc-icon { color: var(--accent); }
    .opt.selected { color: var(--accent-text); }
    .opt.cdk-drag-preview { background: var(--raised); box-shadow: 0 8px 20px rgba(0,0,0,0.5); cursor: grabbing; color: var(--text-1); }
    .opt.cdk-drag-placeholder { opacity: 0; }
    .opts.cdk-drop-list-dragging .opt:not(.cdk-drag-placeholder) { transition: transform 200ms cubic-bezier(0, 0, 0.2, 1); }
    .grip { display: flex; color: var(--text-3); cursor: grab; }
    .opt-label { flex: 1; min-width: 0; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .tag {
      flex: none; font-size: 9.5px; padding: 2px 6px; border-radius: var(--r-sm); color: var(--accent-text);
      background: var(--accent-tint); border: 1px solid var(--accent-border);
    }
    .opt-gear { display: inline-flex; padding: 3px; border-radius: 6px; border: none; background: transparent; color: var(--text-3); cursor: pointer; }
    /* Raised and outlined: the row under it already has a hover background of its own. */
    .opt-gear:hover { color: var(--text-1); background: rgba(255,255,255,0.08); box-shadow: inset 0 0 0 1px var(--line-2); }
    .opt-gear.accent:hover { color: var(--accent-text); }
    .opt-gear.accent { color: var(--accent-text); }
    .divider { height: 1px; background: var(--line-hair); margin: 6px 4px; }
    .footer { gap: 8px; padding: 9px 11px; }
    .footer pc-icon { color: var(--accent); }

    .settings { padding: 14px; gap: 12px; max-height: none; }
    .prof-del {
      width: 30px; height: 30px; flex: none; border-radius: 7px; border: 1px dashed var(--line-2);
      background: transparent; color: var(--text-2); cursor: pointer; display: flex; align-items: center; justify-content: center;
    }
    .prof-del:hover:not(:disabled) { border-color: var(--err-border, var(--err-text)); color: var(--err-text); }
    .prof-del:disabled { opacity: .4; cursor: not-allowed; }
    .ps-head { display: flex; align-items: center; gap: 8px; min-height: 30px; }
    .name {
      font-family: var(--font-display); font-weight: 600; font-size: 16px; border-bottom: 1.5px dashed var(--raised-line);
      padding-bottom: 1px; cursor: pointer; max-width: 300px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
    }
    .name-input { font-size: 16px; }
    .pencil { border: none; background: transparent; color: var(--text-3); cursor: pointer; display: flex; padding: 2px; }
    .pencil:hover { color: var(--text-1); }
    .spacer { flex: 1; }
    .ps-card { display: flex; flex-direction: column; gap: 12px; padding: 14px; }
    .ps-block { display: flex; flex-direction: column; gap: 6px; }
    .ps-row { display: flex; align-items: center; gap: 12px; }
    .ps-row.disabled .ps-text { opacity: .5; }
    .ps-text { flex: 1; min-width: 0; }
    .ps-title { font-size: 13px; color: var(--text-1); }
    .ps-sub { font-size: 11.5px; color: var(--text-3); line-height: 1.45; }
    .ps-divider { height: 1px; background: var(--line-hair); }
    .ps-apps { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 4px; }
    .ps-apps:empty { display: none; }
    .ps-chip { gap: 6px; }
    .ps-chip-x { display: inline-flex; border: none; background: transparent; color: var(--text-3); cursor: pointer; padding: 0; }
    .ps-chip-x:hover { color: var(--text-1); }
    .ps-add { display: flex; gap: 8px; margin-top: 6px; }
    .ps-pick { flex: none; gap: 6px; }
    .ps-manual { flex: 1; min-width: 0; }
    .ps-buttons { display: flex; gap: 8px; }
    .np-body { width: 280px; }
    .np-actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 14px; }
    .del-msg { font-size: 13px; color: var(--text-2); margin: 0; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ProfileSelectComponent {
  private readonly state = inject(DeviceStateService);
  private readonly deviceService = inject(DeviceService);
  private readonly toast = inject(ToastService);
  readonly integrations = inject(IntegrationDataService);

  readonly serial = input<string | null>(null);
  private readonly snap = this.state.snapshotFor(this.serial);

  readonly profiles = computed(() => this.snap()?.profiles ?? []);
  readonly current = computed(() => this.snap()?.currentProfile ?? '');
  readonly baseLayer = computed(() => this.snap()?.baseLayerSnapshot?.name ?? this.settingsOf(s => s.isBaseLayer));
  readonly mainProfile = computed(() => this.settingsOf(s => s.isMainProfile));

  readonly listOpen = signal(false);
  readonly newOpen = signal(false);
  readonly importOpen = signal(false);
  /** The profile being shared as a setup. */
  readonly exportFor = signal<string | null>(null);
  readonly newName = signal('');
  readonly pendingDelete = signal<string | null>(null);
  /** Every profile's settings, read when the list opens: they give the tags and the gears' accents. */
  private readonly allSettings = signal<Record<string, ProfileSettingsDto>>({});
  /** The profile whose settings popup is open. */
  readonly editing = signal<ProfileSettingsDto | null>(null);
  readonly renaming = signal(false);
  readonly appPickerOpen = signal(false);
  readonly newApp = signal('');

  readonly above: ConnectedPosition[] = [
    { originX: 'end', originY: 'top', overlayX: 'end', overlayY: 'bottom', offsetY: -6 },
    { originX: 'end', originY: 'bottom', overlayX: 'end', overlayY: 'top', offsetY: 6 },
  ];

  private settingsOf(pick: (s: ProfileSettingsDto) => boolean): string | null {
    return Object.values(this.allSettings()).find(pick)?.name ?? null;
  }

  /** A profile whose settings differ from a plain one: apps that activate it, or returning to the main profile. */
  customized(name: string): boolean {
    const s = this.allSettings()[name];
    return !!s && (s.activateApplications.length > 0 || s.focusBackOnLost);
  }

  toggleList(): void {
    if (this.listOpen()) { this.listOpen.set(false); return; }
    this.listOpen.set(true);
    this.loadSettings();
  }

  private loadSettings(): void {
    const serial = this.serial();
    const names = this.profiles();
    if (!serial || !names.length) return;
    forkJoin(names.map(n => this.deviceService.getProfileSettings(serial, n))).subscribe({
      next: list => this.allSettings.set(Object.fromEntries(list.map(s => [s.name, s]))),
      error: () => { /* tags and accents are left out; the list still works */ },
    });
  }

  switchTo(name: string): void {
    this.listOpen.set(false);
    const serial = this.serial();
    if (!serial || name === this.current()) return;
    this.deviceService.switchProfile(serial, name).subscribe({
      error: () => this.toast.show('Profile switch failed', { kind: 'error' }),
    });
  }

  /** Drag-reorder; persist the new order (no WS echo for this). */
  drop(ev: CdkDragDrop<string[]>): void {
    const serial = this.serial();
    if (!serial || ev.previousIndex === ev.currentIndex) return;
    const order = [...this.profiles()];
    moveItemInArray(order, ev.previousIndex, ev.currentIndex);
    this.state.patchProfiles(serial, () => order);
    this.deviceService.reorderProfiles(serial, order)
      .subscribe({ error: () => this.toast.show('Could not reorder profiles', { kind: 'error' }) });
  }

  openSettings(name: string): void {
    const serial = this.serial();
    if (!serial) return;
    this.listOpen.set(false);
    this.renaming.set(false);
    const known = this.allSettings()[name];
    if (known) this.editing.set(known);
    this.deviceService.getProfileSettings(serial, name).subscribe({
      next: s => this.editing.set(s),
      error: () => this.toast.show('Could not read the profile settings', { kind: 'error' }),
    });
  }

  closeSettings(): void {
    this.editing.set(null);
    this.renaming.set(false);
    this.appPickerOpen.set(false);
  }

  save(part: Partial<ProfileSettingsDto>): void {
    const serial = this.serial();
    const cur = this.editing();
    if (!serial || !cur) return;
    const next = { ...cur, ...part };
    this.editing.set(next);
    this.allSettings.update(all => {
      const out = { ...all, [next.name]: next };
      // There is one main profile and one base layer: taking one over clears it on the others.
      for (const key of Object.keys(out)) {
        if (key === next.name) continue;
        if (part.isMainProfile) out[key] = { ...out[key], isMainProfile: false };
        if (part.isBaseLayer) out[key] = { ...out[key], isBaseLayer: false };
      }
      return out;
    });
    this.deviceService.setProfileSettings(serial, next.name, next)
      .subscribe({ error: () => this.toast.show('Could not save profile settings', { kind: 'error' }) });
  }

  addApp(name: string): void {
    const s = this.editing();
    const n = name.trim();
    if (!s || !n || s.activateApplications.some(a => a.toLowerCase() === n.toLowerCase())) return;
    this.save({ activateApplications: [...s.activateApplications, n] });
  }
  removeApp(name: string): void {
    const s = this.editing();
    if (!s) return;
    const apps = s.activateApplications.filter(a => a !== name);
    this.save({ activateApplications: apps, focusBackOnLost: apps.length ? s.focusBackOnLost : false });
  }
  addManual(): void { this.addApp(this.newApp()); this.newApp.set(''); }
  onAppPicked(name: string): void { this.appPickerOpen.set(false); this.addApp(name); }

  commitRename(value: string): void {
    this.renaming.set(false);
    const serial = this.serial();
    const s = this.editing();
    const newName = value.trim();
    if (!serial || !s || !newName || newName === s.name) return;
    if (this.profiles().includes(newName)) {
      this.toast.show('A profile with that name already exists', { kind: 'error' });
      return;
    }
    const oldName = s.name;
    this.deviceService.renameProfile(serial, oldName, newName).subscribe({
      next: () => {
        this.state.patchProfileRename(serial, oldName, newName);
        this.editing.set({ ...s, name: newName });
        this.allSettings.update(all => {
          const { [oldName]: renamed, ...rest } = all;
          return renamed ? { ...rest, [newName]: { ...renamed, name: newName } } : rest;
        });
      },
      error: () => this.toast.show('Could not rename profile', { kind: 'error' }),
    });
  }

  /** A setup was added as profile `name`: list it and switch to it. */
  setupAdded(name: string): void {
    this.importOpen.set(false);
    const serial = this.serial();
    if (!serial) return;
    this.state.patchProfiles(serial, ps => ps.includes(name) ? ps : [...ps, name]);
    this.switchTo(name);
  }

  createProfile(): void {
    const serial = this.serial();
    const name = this.newName().trim();
    this.newOpen.set(false);
    this.newName.set('');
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

  /** Deletes a profile; the active one is switched away from first. The last profile is never deleted. */
  confirmDelete(): void {
    const serial = this.serial();
    const name = this.pendingDelete();
    this.pendingDelete.set(null);
    const profiles = this.profiles();
    if (!serial || !name || profiles.length <= 1) return;
    this.closeSettings();
    const remove = () => this.deviceService.deleteProfile(serial, name).subscribe({
      next: () => {
        this.state.patchProfiles(serial, ps => ps.filter(p => p !== name));
        this.toast.show(`Deleted profile "${name}"`, { kind: 'success' });
      },
      error: () => this.toast.show('Could not delete profile', { kind: 'error' }),
    });
    if (name !== this.current()) { remove(); return; }
    const i = profiles.indexOf(name);
    this.deviceService.switchProfile(serial, profiles[i + 1] ?? profiles[i - 1]).subscribe({
      next: remove,
      error: () => this.toast.show('Could not switch profile', { kind: 'error' }),
    });
  }
}
