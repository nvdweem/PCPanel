import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, afterRenderEffect, inject, input, output, signal, untracked, viewChild } from '@angular/core';

/** How close to its end the list counts as read to the end: scrolling stops a fraction of a pixel short on a scaled screen. */
const END_PX = 4;

/**
 * What the actions being agreed to run on this PC, one entry each, never cut short: long entries wrap and the list scrolls.
 * It tells when all of it has been on screen, so what is agreed to can wait for that.
 */
@Component({
  selector: 'pc-run-list',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <ul #list tabindex="0" (scroll)="measure()">
      @for (line of lines(); track $index) { <li>{{ line }}</li> }
    </ul>
    @if (!seen()) { <div class="more">Scroll to the end to read all of it</div> }
  `,
  styles: [`
    :host { display: block; }
    ul {
      margin: 8px 0 0; padding: 10px 12px; list-style: none; max-height: 40vh; overflow: auto;
      background: var(--input-bg); border: 1px solid var(--raised-line); border-radius: var(--r-md, 8px);
      font-family: var(--font-mono); font-size: 12px; line-height: 1.5; color: var(--text-soft);
    }
    li { white-space: pre-wrap; overflow-wrap: anywhere; }
    li + li { margin-top: 8px; padding-top: 8px; border-top: 1px solid var(--raised-line); }
    .more { margin-top: 6px; font-size: 12px; color: var(--accent-text); }
  `],
})
export class RunListComponent {
  readonly lines = input.required<string[]>();
  /** Whether all of the list has been on screen: at once when it fits, else once it was scrolled to its end. */
  readonly read = output<boolean>();
  readonly seen = signal(false);
  private readonly list = viewChild.required<ElementRef<HTMLElement>>('list');

  constructor() {
    afterRenderEffect(() => {
      this.lines();
      untracked(() => {
        this.set(false);
        this.measure();
      });
    });
    // the list can come to fit without a scroll: the window grew, or the dialog around it
    const resized = new ResizeObserver(() => this.measure());
    afterRenderEffect(() => resized.observe(this.list().nativeElement));
    inject(DestroyRef).onDestroy(() => resized.disconnect());
  }

  measure(): void {
    const list = this.list().nativeElement;
    // a list that isn't laid out yet has no height, and nothing of it has been read
    if (list.clientHeight > 0 && list.scrollTop + list.clientHeight >= list.scrollHeight - END_PX) {
      this.set(true);
    }
  }

  private set(seen: boolean): void {
    if (this.seen() !== seen) {
      this.seen.set(seen);
      this.read.emit(seen);
    }
  }
}
