import { ChangeDetectionStrategy, Component } from '@angular/core';

/**
 * The bar at the top of every page, so nothing in it moves from one page to the next. From the left: Back, the title and what
 * belongs to it; undo and redo go last, in `[barEnd]`, behind the page's own buttons.
 */
@Component({
  selector: 'pc-top-bar',
  template: `<ng-content></ng-content><span class="spacer"></span><ng-content select="[barEnd]"></ng-content>`,
  styles: [`
    :host { height: 56px; flex: none; box-sizing: border-box; display: flex; align-items: center; gap: 12px; padding: 0 22px; border-bottom: 1px solid var(--line-soft); }
    .spacer { flex: 1; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TopBarComponent {}
