import { Injectable, signal } from '@angular/core';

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
