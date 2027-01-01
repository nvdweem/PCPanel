import { afterRenderEffect, ChangeDetectionStrategy, Component, computed, effect, ElementRef, inject, signal, untracked, viewChild } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { HttpClient, httpResource } from '@angular/common/http';
import { Router } from '@angular/router';
import { PanelAccessDto, PanelAllowDto } from '../../models/generated/backend.types';
import { safeResource } from '../../services/safe-resource';
import { bankOrders } from '../../services/banks';
import { BankOrderComponent } from '../../features/banks/bank-order.component';
import { DeviceStateService } from '../../services/device-state.service';
import { SelectedDeviceService } from '../../services/selected-device.service';
import { MidiStatusService } from '../../features/midi-device/midi-status.service';
import { SettingsService } from '../../services/settings.service';
import { PlatformService } from '../../services/platform.service';
import { DebugService } from '../../services/debug.service';
import { copyText } from '../../services/copy-text';
import { IconComponent, SegmentedComponent, SegmentOption, SpinnerComponent, ToastService } from '../../ui';
import { DeviceRendererComponent } from '../../devices/visual/device-renderer.component';
import { TemplateAssignmentsComponent } from '../../devices/visual/template-assignments.component';
import { ControlClick, controlRouteIndex } from '../../devices/visual/control-click';
import { AppFrameComponent } from '../../features/frame/app-frame.component';
import { LightingBarComponent } from '../../features/lighting/lighting-bar.component';
import { LightingEditor } from '../../features/lighting/lighting-editor.service';
import { SidebarLayoutService } from '../../features/frame/sidebar-layout.service';
import { ControlViewService } from '../control/control-view.service';
import { afterPress, DeviceFunctionService } from '../../devices/visual/device-functions';
import { isVirtual } from '../../services/virtual-devices';
import { VirtualDeviceShortcutComponent } from '../../features/shortcuts/virtual-device-shortcut.component';
import { FunctionSwitchComponent } from '../../devices/visual/function-switch.component';

/** Size of the device on the main stage when there is room for it. 1 = native, 1.5 = 50% larger. */
const MAX_DEVICE_ZOOM = 1.5;
/** Below this the controls get too small to use, so the stage scrolls instead of shrinking further. */
const MIN_DEVICE_ZOOM = 0.6;

/** Which virtual devices are used rather than set up, each a key of its own in localStorage. */
const USING_KEY = 'pcpanel.virtual-use.';

/** The rules of packaging/linux/70-pcpanel.rules as one line, written and loaded in one go. */
const LINUX_ACCESS_COMMAND = `echo 'KERNEL=="hidraw*", ATTRS{idVendor}=="04d8|0483", ATTRS{idProduct}=="eb52|a3c4|a3c5", TAG+="uaccess"' | sudo tee /etc/udev/rules.d/70-pcpanel.rules && sudo udevadm control --reload-rules && sudo udevadm trigger`;

@Component({
  selector: 'app-home',
  standalone: true,
  imports: [NgTemplateOutlet, AppFrameComponent, IconComponent, SpinnerComponent, DeviceRendererComponent, TemplateAssignmentsComponent, LightingBarComponent,
    FunctionSwitchComponent, BankOrderComponent, SegmentedComponent, VirtualDeviceShortcutComponent],
  providers: [LightingEditor],
  templateUrl: './home.component.html',
  styleUrl: './home.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HomeComponent {
  private readonly state = inject(DeviceStateService);
  private readonly facade = inject(SelectedDeviceService);
  private readonly settings = inject(SettingsService);
  private readonly platform = inject(PlatformService);
  private readonly toast = inject(ToastService);
  private readonly http = inject(HttpClient);
  readonly linuxAccessCommand = LINUX_ACCESS_COMMAND;
  /** The password dialog of Linux is open. */
  readonly allowing = signal(false);
  /** Linux gave access, which the PCPanel has yet to show by connecting. */
  readonly allowed = signal(false);
  readonly showCommand = signal(false);
  private readonly debug = inject(DebugService);
  private readonly router = inject(Router);
  private readonly views = inject(ControlViewService);
  private readonly lighting = inject(LightingEditor);
  private readonly layout = inject(SidebarLayoutService);
  private readonly functions = inject(DeviceFunctionService);

  readonly ready = this.state.ready;
  /** Real device presence, unless the debug "force no-device state" toggle overrides it to empty. */
  readonly hasDevices = computed(() => !this.debug.forceNoDevice() && this.facade.hasDevices());
  /** Backend host OS (or the debug OS override) — drives the platform-specific "not showing up?" hint. */
  readonly os = computed(() => this.debug.osOverride() || this.platform.os());
  private readonly access = safeResource(httpResource<PanelAccessDto>(() => this.ready() && !this.hasDevices() && this.platform.os() === 'linux' ? '/api/platform/panel-access' : undefined));
  /** What Linux says about a PCPanel that isn't connected. The debug "force no-device state" toggle previews the blocked help. */
  readonly panelAccess = computed<PanelAccessDto | undefined>(() => this.debug.forceNoDevice() ? { attached: true, blocked: true } : this.access.value());
  readonly selected = this.facade.selected;
  readonly selectedSerial = this.facade.selectedSerial;

  private readonly stageEl = viewChild<ElementRef<HTMLElement>>('stage');
  private readonly deviceStageEl = viewChild<ElementRef<HTMLElement>>('deviceStage');
  private readonly hintEl = viewChild<ElementRef<HTMLElement>>('hint');
  private readonly barEl = viewChild('bar', { read: ElementRef<HTMLElement> });
  /** Zoom that makes the device (plus the lighting row above it and the hint below it) fit the stage, capped at {@link MAX_DEVICE_ZOOM}. */
  readonly deviceZoom = signal(MAX_DEVICE_ZOOM);

  /** "Show control assignments in UI" setting — gates the device-visual chips. */
  /** The lighting row only on a device with lighting of its own; without it the device gets the room. */
  readonly hasLighting = computed(() => this.lighting.hasVisualizer());
  readonly showAssignments = computed(() => this.settings.current()?.mainUIIcons ?? true);
  /** A template device has too many small controls for chips under each, so its actions are listed beside it. */
  readonly showList = computed(() => this.showAssignments() && !!this.selected()?.descriptor?.layout);
  /** The template device control under the pointer, in the drawing or the list, which both mark. */
  readonly hovered = signal<number | null>(null);
  private readonly listEl = viewChild('list', { read: ElementRef<HTMLElement> });

  /** A device whose template has a second function (Master, Layer B): the switch above it picks which one is drawn. */
  readonly hasFunctions = computed(() => !!this.selected()?.descriptor?.layout?.functions?.length);
  /** The profile has banks: the button above the device shows their order. */
  readonly hasBanks = computed(() => bankOrders(this.selected()).length > 0);
  /** A virtual device: its controls are set up, as any device's, or used with the mouse. */
  readonly virtual = computed(() => isVirtual(this.selectedSerial()));
  readonly virtualModes: SegmentOption[] = [{ value: 'setup', label: 'Set up' }, { value: 'use', label: 'Use' }];
  private readonly usingBySerial = signal<Record<string, boolean>>({});
  readonly using = computed(() => {
    const serial = this.selectedSerial();
    return !!serial && this.virtual() && (this.usingBySerial()[serial] ?? localStorage.getItem(USING_KEY + serial) === '1');
  });
  private readonly midiStatus = inject(MidiStatusService);
  /** A MIDI device without controls, also while it is away: they are added in the template editor. */
  readonly emptyTemplate = computed(() => {
    const d = this.selected();
    const desc = d?.descriptor;
    if (!d || !desc || !this.midiStatus.status()[d.serial]?.templateId) return false;
    return !desc.layout?.items.length && !desc.analogInputs.length && !desc.digitalInputs.length;
  });
  private readonly shownFunction = this.functions.shownFor(this.selectedSerial);

  constructor() {
    effect(() => this.lighting.serial.set(this.selectedSerial()));
    // Plugging the panel in or allowing it changes the help, so it is looked at again while it shows.
    effect(onCleanup => {
      if (!this.ready() || this.hasDevices() || this.platform.os() !== 'linux') return;
      const timer = setInterval(() => this.access.reload(), 3000);
      onCleanup(() => clearInterval(timer));
    });
    // The drawing follows the device: a control of another function that is used, or a switching button that sends
    // something when pressed, shows that function.
    const opened = Date.now(); // what was used before the page opened is not followed again
    effect(() => {
      const moved = this.state.lastAnalog();
      if (moved && moved.at >= opened) untracked(() => this.followDevice(moved.serial, moved.index, false));
    });
    effect(() => {
      const press = this.state.lastButton();
      if (press?.pressed && press.at >= opened) untracked(() => this.followDevice(press.serial, press.button, true));
    });
    // Another device, or other parts around it: fitted before the browser paints, so it never shows at the size that
    // fitted what was there before.
    afterRenderEffect(() => {
      const stage = this.stageEl()?.nativeElement;
      const device = this.deviceStageEl()?.nativeElement;
      this.selected()?.descriptor;
      this.hasLighting();
      this.hasFunctions();
      this.hasBanks();
      this.virtual();
      this.showAssignments();
      if (stage && device) untracked(() => this.fitNow(stage, device));
    });
    // Refit whenever the window resizes the stage or the device's own size changes. The device element exists only while one is selected.
    effect(onCleanup => {
      const stage = this.stageEl()?.nativeElement;
      const device = this.deviceStageEl()?.nativeElement;
      if (!stage || !device) return;
      const observer = new ResizeObserver(() => untracked(() => this.deviceZoom.update(zoom => this.fittingZoom(stage, device, zoom))));
      observer.observe(stage);
      observer.observe(device);
      onCleanup(() => observer.disconnect());
    });
  }

  /** Fits the device at once. Sizes are rounded to the zoom they are measured at, so the outcome is measured again. */
  private fitNow(stage: HTMLElement, device: HTMLElement): void {
    let zoom = this.deviceZoom();
    for (let i = 0; i < 4; i++) {
      const next = this.fittingZoom(stage, device, zoom);
      if (next === zoom) break;
      zoom = next;
      device.style.setProperty('zoom', String(zoom));
    }
    this.deviceZoom.set(zoom);
  }

  /** The zoom at which the device, drawn at `zoom` now, fits the stage; `zoom` itself when it does. */
  private fittingZoom(stage: HTMLElement, device: HTMLElement, zoom: number): number {
    const rect = device.getBoundingClientRect();
    if (!rect.width || !rect.height) return zoom;
    const style = getComputedStyle(stage);
    const hint = this.hintEl()?.nativeElement;
    const bar = this.barEl()?.nativeElement as HTMLElement | undefined;
    const hintHeight = (hint ? hint.offsetHeight + parseFloat(getComputedStyle(hint).marginTop) : 0)
      + (bar ? bar.offsetHeight + parseFloat(getComputedStyle(bar).marginBottom) : 0);
    const list = this.listEl()?.nativeElement as HTMLElement | undefined;
    const listWidth = list ? list.offsetWidth + 24 : 0;
    const availableWidth = stage.clientWidth - parseFloat(style.paddingLeft) - parseFloat(style.paddingRight) - listWidth;
    // The stage's own height, not its client height: a horizontal scrollbar (a chip sticking out past the stage) must
    // not change the room the fit measures, or the fit would show and hide that scrollbar in turn.
    const height = stage.offsetHeight - parseFloat(style.borderTopWidth) - parseFloat(style.borderBottomWidth);
    const availableHeight = height - parseFloat(style.paddingTop) - parseFloat(style.paddingBottom) - hintHeight;
    const fit = Math.min(availableWidth / (rect.width / zoom), availableHeight / (rect.height / zoom));
    // A PCPanel stops at its cap; a template device (drawn small, with many controls) uses the room there is.
    const max = this.selected()?.descriptor?.layout ? Number.POSITIVE_INFINITY : MAX_DEVICE_ZOOM;
    const next = Math.max(MIN_DEVICE_ZOOM, Math.min(max, Math.floor(fit * 100) / 100));
    return Math.abs(next - zoom) >= 0.01 ? next : zoom;
  }

  setUsing(on: boolean): void {
    const serial = this.selectedSerial();
    if (!serial) return;
    if (on) localStorage.setItem(USING_KEY + serial, '1');
    else localStorage.removeItem(USING_KEY + serial);
    this.usingBySerial.update(m => ({ ...m, [serial]: on }));
  }

  addDevice(): void { this.layout.addDeviceOpen.set(true); }

  showFunction(fn: string): void {
    const serial = this.selectedSerial();
    if (serial) this.functions.show(serial, fn);
  }

  private followDevice(serial: string, index: number, pressed: boolean): void {
    if (serial !== this.selectedSerial() || !this.hasFunctions() || this.virtual()) return; // the backend follows a virtual device
    const item = this.selected()?.descriptor?.layout?.items.find(it => it.index === index);
    if (!item) return;
    const next = pressed ? afterPress(item, this.shownFunction()) : item.worksIn;
    if (next) this.functions.show(serial, next);
  }

  /** The selected MIDI device's template, in the editor. */
  editTemplate(): void {
    const serial = this.selectedSerial();
    const templateId = serial ? this.midiStatus.of(serial)?.templateId : undefined;
    if (templateId) this.router.navigate(['/midi/templates', templateId], { queryParams: { device: serial } });
  }

  onControlClick(e: ControlClick): void {
    const serial = this.selectedSerial();
    if (!serial) return;
    this.views.open(e, this.lighting.hasGlobalLighting());
    const queryParams: Record<string, string> = {};
    if (e.slot) queryParams['slot'] = e.slot;            // open a specific press/double-press tab
    if (e.profile) queryParams['profile'] = e.profile;   // edit the base-layer profile instead of the active one
    this.router.navigate(['/control', serial, controlRouteIndex(e)], Object.keys(queryParams).length ? { queryParams } : {});
  }

  /** Has Linux ask for the password and give access; the terminal command stands in where that fails. */
  allowPanel(): void {
    const failed = () => {
      this.allowing.set(false);
      this.showCommand.set(true);
      this.toast.show('Linux could not give access', { sub: 'Use the command in the terminal instead.', kind: 'error' });
    };
    this.allowing.set(true);
    this.http.post<PanelAllowDto>('/api/platform/panel-access/allow', null).subscribe({
      next: ({ outcome }) => {
        if (outcome === 'failed') return failed();
        this.allowing.set(false);
        this.allowed.set(outcome === 'allowed');
        this.access.reload();
      },
      error: failed,
    });
  }

  copyLinuxAccessCommand(): void {
    copyText(LINUX_ACCESS_COMMAND).then(
      () => this.toast.show('Copied'),
      () => this.toast.show('Could not copy', { kind: 'error' }));
  }
}
