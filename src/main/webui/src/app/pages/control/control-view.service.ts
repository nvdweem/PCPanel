import { Injectable, signal } from '@angular/core';
import { ControlClick } from '../../devices/visual/control-click';

/** What the control page's right pane shows: the control's actions, its color, or what the device shows for it. */
export type ControlView = 'actions' | 'color' | 'outputs';

/**
 * The control page's Actions | Color | Outputs choice. One choice for every control, so it stays while clicking through
 * them on the control page; opening a control from Home starts it again. A control without the chosen view shows another
 * one meanwhile, and the next control that has it shows it again.
 */
@Injectable({ providedIn: 'root' })
export class ControlViewService {
  readonly view = signal<ControlView>('actions');

  /**
   * Home opens a control: a right-click on what it looks like (its Color, or its Outputs on a device without colored
   * lights), else on Actions; a control with only one view opens on it.
   */
  open(click: ControlClick, colored: boolean): void {
    this.view.set(ownView(click) ?? (click.contextClicked ? look(colored) : 'actions'));
  }

  /** Another control picked on the control page's device: a right-click opens what it looks like, an action chip its
   *  Actions, a control with only one view (the logo, a display) makes that the choice; a plain click keeps the choice. */
  pick(click: ControlClick, colored: boolean): void {
    const own = ownView(click);
    if (own) this.view.set(own);
    else if (click.contextClicked) this.view.set(look(colored));
    else if (click.slot || click.profile) this.view.set('actions');
  }

  set(view: ControlView): void { this.view.set(view); }
}

/** What a control looks like: its Color on a device with colored lights, else what the device shows for it. */
function look(colored: boolean): ControlView {
  return colored ? 'color' : 'outputs';
}

/** The one view of a control without actions: the logo's color, a display's or light's outputs. */
function ownView(click: ControlClick): ControlView | null {
  return click.kind === 'logo' ? 'color' : click.kind === 'output' ? 'outputs' : null;
}
