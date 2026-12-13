import { Directive, ElementRef, HostListener, OnInit, inject, input } from '@angular/core';
import { CdkOverlayOrigin } from '@angular/cdk/overlay';

/** Space kept between a popup and the window's edge. */
const MARGIN = 16;
/** The gap the popups leave between themselves and their origin (their positions' offsetY). */
const GAP = 6;
/** Below this much room on its own side, a popup is sized for the other side, where the overlay then places it. */
const MIN_ROOM = 240;

/**
 * Caps a popup's height at the room between its origin and the window's edge, so a tall popup scrolls inside the
 * window instead of running past it. `pcPopupFit` is the origin; `pcPopupFitSide` the side it opens on.
 */
@Directive({ selector: '[pcPopupFit]', standalone: true })
export class PopupFitDirective implements OnInit {
  readonly pcPopupFit = input.required<CdkOverlayOrigin | HTMLElement>();
  readonly pcPopupFitSide = input<'below' | 'above'>('below');
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  ngOnInit(): void { this.fit(); }

  @HostListener('window:resize')
  fit(): void {
    const origin = this.pcPopupFit();
    const el = origin instanceof HTMLElement ? origin : origin.elementRef.nativeElement as HTMLElement;
    const rect = el.getBoundingClientRect();
    const below = window.innerHeight - rect.bottom - GAP - MARGIN;
    const above = rect.top - GAP - MARGIN;
    const own = this.pcPopupFitSide() === 'below' ? below : above;
    const room = own >= MIN_ROOM ? own : Math.max(own, this.pcPopupFitSide() === 'below' ? above : below);
    this.host.nativeElement.style.maxHeight = `${Math.max(120, Math.floor(room))}px`;
  }
}
