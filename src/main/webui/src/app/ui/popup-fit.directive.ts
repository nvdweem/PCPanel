import { Directive, ElementRef, HostListener, afterNextRender, inject, input } from '@angular/core';
import { CdkConnectedOverlay, CdkOverlayOrigin } from '@angular/cdk/overlay';

/** Space kept between a popup and the window's edge. */
const MARGIN = 16;
/** The gap the popups leave between themselves and their origin (their positions' offsetY). */
const GAP = 6;
/** The tallest a popup gets, wherever it opens; taller content scrolls inside it. */
const MAX_HEIGHT = 560;

/**
 * Sizes a popup the same wherever its origin sits: up to {@link MAX_HEIGHT}, opening on its own side when it fits there
 * and on the other side when it fits there instead. Only when neither side has room does it take the larger one,
 * scrolling inside. `pcPopupFit` is the origin; `pcPopupFitSide` the side it opens on.
 */
@Directive({ selector: '[pcPopupFit]', standalone: true })
export class PopupFitDirective {
  readonly pcPopupFit = input.required<CdkOverlayOrigin | HTMLElement>();
  readonly pcPopupFitSide = input<'below' | 'above'>('below');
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
    const below = window.innerHeight - rect.bottom - GAP - MARGIN;
    const above = rect.top - GAP - MARGIN;
    const [own, other] = this.pcPopupFitSide() === 'below' ? [below, above] : [above, below];
    host.style.maxHeight = '';
    const wanted = Math.min(host.scrollHeight, MAX_HEIGHT);
    const room = own >= wanted ? own : other >= wanted ? other : Math.max(own, other);
    host.style.maxHeight = `${Math.floor(Math.min(room, MAX_HEIGHT))}px`;
    // The overlay places the popup on the first side it fits on, so it moves with the height set here.
    this.overlay?.overlayRef?.updatePosition();
  }
}
