import { Directive, ElementRef, HostListener, afterNextRender, inject, input } from '@angular/core';
import { CdkConnectedOverlay, CdkOverlayOrigin, FlexibleConnectedPositionStrategy } from '@angular/cdk/overlay';

/** Space kept between a popup and the window's edge, or the bottom bar. */
const MARGIN = 16;
/** The gap the popups leave between themselves and their origin (their positions' offsetY). */
const GAP = 6;
/** The height a popup is given wherever it opens: it opens on the side with this much room when its own side has less. */
const WANTED_HEIGHT = 560;

/**
 * Sizes a popup to the room on the side it opens on, scrolling inside when taller. It opens on its own side when that
 * fits it (or {@link WANTED_HEIGHT} of it) and on the other side when that does instead, so it never gets shorter
 * because its origin sits near an edge; only when neither side has that room does it take the larger one. A popup
 * opened above the bottom bar ends above it. `pcPopupFit` is the origin; `pcPopupFitSide` the side it opens on.
 *
 * With `pcPopupFitOver` the popup keeps its height instead: with too little room under the origin it moves up until it
 * ends above the bottom bar, over the origin where needed. It gets shorter only in a window that can't hold it.
 */
@Directive({ selector: '[pcPopupFit]', standalone: true })
export class PopupFitDirective {
  readonly pcPopupFit = input.required<CdkOverlayOrigin | HTMLElement>();
  readonly pcPopupFitSide = input<'below' | 'above'>('below');
  readonly pcPopupFitOver = input(false);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly overlay = inject(CdkConnectedOverlay, { optional: true });

  constructor() {
    afterNextRender(() => this.fit());
  }

  @HostListener('window:resize')
  fit(): void {
    const host = this.host.nativeElement;
    const origin = this.pcPopupFit();
    const rect = (origin instanceof HTMLElement ? origin : origin.elementRef.nativeElement as HTMLElement).getBoundingClientRect();
    // The bottom bar is the floor for a popup opened above it; one opened from the bar itself has the window's edge.
    const barTop = document.querySelector('pc-bottom-bar')?.getBoundingClientRect().top ?? window.innerHeight;
    const floor = rect.bottom <= barTop ? Math.min(barTop, window.innerHeight) : window.innerHeight;
    const strategy = this.overlay?.overlayRef?.getConfig().positionStrategy;
    if (this.pcPopupFitOver()) {
      host.style.maxHeight = `${Math.floor(floor - 2 * MARGIN)}px`;
      if (strategy instanceof FlexibleConnectedPositionStrategy) {
        strategy.withPush(true).withViewportMargin({ top: MARGIN, start: MARGIN, end: MARGIN, bottom: window.innerHeight - floor + MARGIN });
      }
      this.overlay?.overlayRef?.updatePosition();
      return;
    }
    const below = floor - rect.bottom - GAP - MARGIN;
    const above = rect.top - GAP - MARGIN;
    const [own, other] = this.pcPopupFitSide() === 'below' ? [below, above] : [above, below];
    host.style.maxHeight = '';
    const wanted = Math.min(host.scrollHeight, WANTED_HEIGHT);
    const room = own >= wanted ? own : other >= wanted ? other : Math.max(own, other);
    host.style.maxHeight = `${Math.floor(room)}px`;
    // The overlay places the popup on the first side it fits on, so it moves with the height set here; its viewport
    // ends at the floor, so a popup that does not fit above the bar flips rather than covering it.
    if (strategy instanceof FlexibleConnectedPositionStrategy) strategy.withViewportMargin({ bottom: window.innerHeight - floor });
    this.overlay?.overlayRef?.updatePosition();
  }
}
