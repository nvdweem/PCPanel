import { Injectable, signal } from '@angular/core';
import { ControlClick } from '../../devices/visual/control-click';

/** What the control page's right pane shows: the control's actions, or its color. */
export type ControlView = 'actions' | 'color';

const STORAGE_KEY = 'pcpanel.controlView';

/**
 * The control page's Actions | Color choice. One choice for every control, so it stays while clicking through them,
 * and kept in the browser between sessions.
 */
@Injectable({ providedIn: 'root' })
export class ControlViewService {
  readonly view = signal<ControlView>(read());

  /** A click on the device that opens a control: a right-click opens its Color, an action chip its Actions; a plain
   *  click keeps the choice. */
  openFor(click: ControlClick): void {
    if (click.contextClicked) this.set('color');
    else if (click.slot || click.profile) this.set('actions');
  }

  set(view: ControlView): void {
    this.view.set(view);
    try {
      localStorage.setItem(STORAGE_KEY, view);
    } catch { /* storage unavailable: the choice simply isn't remembered */ }
  }
}

function read(): ControlView {
  try {
    return localStorage.getItem(STORAGE_KEY) === 'color' ? 'color' : 'actions';
  } catch {
    return 'actions';
  }
}
