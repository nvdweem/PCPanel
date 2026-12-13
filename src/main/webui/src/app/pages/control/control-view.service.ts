import { Injectable, signal } from '@angular/core';
import { ControlClick } from '../../devices/visual/control-click';

/** What the control page's right pane shows: the control's actions, or its color. */
export type ControlView = 'actions' | 'color';

/**
 * The control page's Actions | Color choice. One choice for every control, so it stays while clicking through them on
 * the control page; opening a control from Home starts it again.
 */
@Injectable({ providedIn: 'root' })
export class ControlViewService {
  readonly view = signal<ControlView>('actions');

  /** Home opens a control: on Color for a right-click, else on Actions. */
  open(click: ControlClick): void {
    this.view.set(click.contextClicked ? 'color' : 'actions');
  }

  /** Another control picked on the control page's device: a right-click opens its Color, an action chip its Actions;
   *  a plain click keeps the choice. */
  pick(click: ControlClick): void {
    if (click.contextClicked) this.view.set('color');
    else if (click.slot || click.profile) this.view.set('actions');
  }

  set(view: ControlView): void { this.view.set(view); }
}
