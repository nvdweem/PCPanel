import {
  AfterViewInit, ChangeDetectionStrategy, Component, DestroyRef, ElementRef, computed, effect, inject, input, model, signal, untracked, viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { CdkConnectedOverlay, ConnectedPosition, OverlayModule } from '@angular/cdk/overlay';
import { Subject, debounceTime, interval, of, switchMap, catchError } from 'rxjs';
import { IconComponent } from '../icon/icon.component';
import { TemplateContext, TemplateService } from '../../services/template.service';
import { TemplatePreviewDto } from '../../models/generated/backend.types';
import { CompletionContext, CompletionItem, applyCompletion, completionContext, drillsDown, filterItems } from './template-completion';

/**
 * A text field for a {{ }} template: auto-growing, with variable completion (typing {{ or the { } toggle inside the
 * field) that walks the live variable tree, and a preview of what the template renders for this control right now.
 */
@Component({
  selector: 'pc-template-input',
  standalone: true,
  imports: [OverlayModule, IconComponent],
  template: `
    <div class="tpl" cdkOverlayOrigin #origin="cdkOverlayOrigin">
      <textarea #area class="pc-input ta" [class.mono]="mono()" rows="1" spellcheck="false"
                [placeholder]="placeholder()" [value]="value()"
                role="combobox" aria-autocomplete="list" [attr.aria-expanded]="open()"
                (input)="onInput()" (keydown)="onKey($event)" (click)="onCaretMove()" (blur)="onBlur()"></textarea>
      <button type="button" class="toggle" [class.on]="open()" title="Insert a variable"
              (mousedown)="$event.preventDefault()" (click)="toggle()">
        <span class="braces">{{ braces }}</span>
      </button>
    </div>
    @if (showPreview() && preview(); as p) {
      <div class="preview" [class.err]="!!p.error || p.literalTags.length > 0">
        @if (p.error) {
          <span>{{ p.error }}</span>
        } @else if (p.literalTags.length > 0) {
          <span>Not a variable, shown as text: {{ p.literalTags.join(', ') }}</span>
        } @else {
          <span class="plabel">{{ live() ? 'Now' : 'Preview' }}</span><span class="pval">{{ p.output }}</span>
          @if (lightVerdict()) {
            @let state = lightState(p.output);
            <span class="arrow">→</span>
            <span class="verdict"><span class="dot" [class.on]="state !== 'off'" [class.blink]="state === 'blink'"></span>{{ state === 'blink' ? 'blinks' : 'light ' + state }}</span>
          }
        }
      </div>
    }

    <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="origin" [cdkConnectedOverlayOpen]="open()"
                 [cdkConnectedOverlayPositions]="positions" [cdkConnectedOverlayViewportMargin]="8"
                 [cdkConnectedOverlayMinWidth]="280" (attach)="reposition()" (detach)="open.set(false)">
      <div class="panel" role="listbox" [style.max-height.px]="panelMaxHeight()" (mousedown)="$event.preventDefault()">
        @if (path()) { <div class="crumb">{{ path() }}</div> }
        @for (item of visible(); track item.name; let i = $index) {
          <button type="button" class="opt" role="option" [class.active]="i === active()" [attr.aria-selected]="i === active()"
                  (mouseenter)="active.set(i)" (click)="choose(item)">
            <span class="name">{{ item.name }}</span>
            @if (item.label) { <span class="label">{{ item.label }}</span> }
            @if (item.value != null && item.kind !== 'function') { <span class="val">{{ item.value }}</span> }
            @if (isDrill(item)) { <pc-icon name="chevron-right" [size]="12"></pc-icon> }
            @if (item.description) { <span class="desc">{{ item.description }}</span> }
          </button>
        }
        @if (visible().length === 0) { <div class="empty">{{ loading() ? 'Loading…' : 'No matches' }}</div> }
      </div>
    </ng-template>
  `,
  styles: [`
    :host { display: block; }
    .tpl { position: relative; }
    textarea { width: 100%; resize: none; overflow: hidden; padding-right: 38px; min-height: 34px; box-sizing: border-box; }
    .toggle {
      position: absolute; top: 5px; right: 5px; height: 24px; min-width: 28px; padding: 0 5px;
      border: 1px solid var(--line); border-radius: var(--r-sm); background: transparent; color: var(--text-3);
      cursor: pointer; font-family: var(--font-mono, monospace); font-size: 11.5px; line-height: 1;
    }
    .toggle:hover, .toggle.on { color: var(--accent, #FFB020); border-color: var(--accent, #FFB020); }
    .preview { margin-top: 4px; font-size: 11.5px; color: var(--text-3); display: flex; gap: 6px; min-width: 0; }
    .preview .plabel { text-transform: uppercase; letter-spacing: .04em; font-size: 10px; flex: none; padding-top: 1px; }
    .preview .pval { color: var(--text-soft); font-family: var(--font-mono, monospace); white-space: pre-wrap; word-break: break-word; }
    .preview.err { color: var(--err-text); }
    .preview .arrow { flex: none; }
    .preview .verdict { flex: none; display: inline-flex; align-items: center; gap: 6px; color: var(--text-2); }
    .preview .dot { width: 8px; height: 8px; border-radius: 50%; background: rgba(255,255,255,0.12); }
    .preview .dot.on { background: var(--accent, #FFB020); box-shadow: 0 0 6px var(--accent, #FFB020); }
    .preview .dot.blink { animation: pcp-blink 1s steps(1) infinite; }
    .panel {
      background: var(--popover); border: 1px solid var(--raised-line); border-radius: var(--r-md); box-shadow: var(--sh-menu);
      padding: 5px; max-height: 320px; overflow-y: auto; min-width: 280px; max-width: 460px;
    }
    .crumb { font-family: var(--font-mono, monospace); font-size: 11px; color: var(--text-3); padding: 3px 10px 6px; }
    .opt {
      display: grid; grid-template-columns: auto 1fr auto auto; align-items: center; column-gap: 8px; width: 100%;
      text-align: left; border: none; background: transparent; color: var(--text-soft); cursor: pointer;
      font-family: var(--font-ui); font-size: 12.5px; padding: 6px 10px; border-radius: var(--r-sm);
    }
    .opt.active { background: var(--line); color: var(--text-1); }
    .name { font-family: var(--font-mono, monospace); }
    .label { color: var(--text-2); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .val { font-family: var(--font-mono, monospace); color: var(--text-3); max-width: 140px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .opt pc-icon { color: var(--text-3); }
    .desc { grid-column: 1 / -1; font-size: 11px; color: var(--text-3); }
    .empty { padding: 8px 10px; font-size: 12px; color: var(--text-3); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TemplateInputComponent implements AfterViewInit {
  private readonly templates = inject(TemplateService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  readonly value = model<string>('');
  readonly placeholder = input<string>('');
  readonly mono = input<boolean>(true);
  readonly context = input<TemplateContext | null>(null);
  readonly showPreview = input<boolean>(true);
  /** The field drives an output: the line under it shows what it renders now and follows changes every second. */
  readonly live = input<boolean>(false);
  /** The field decides whether a light is on: the line under it also says what the light does with the output. */
  readonly lightVerdict = input<boolean>(false);

  readonly open = signal(false);
  readonly active = signal(0);
  readonly path = signal('');
  readonly partial = signal('');
  readonly loading = signal(false);
  readonly items = signal<CompletionItem[]>([]);
  readonly preview = signal<TemplatePreviewDto | null>(null);
  readonly visible = computed(() => filterItems(this.items(), this.partial()));
  readonly braces = '{ }';
  readonly lightState = lightState;
  /** Below the field, or above it when the list does not fit below; right-aligned when a field near the right edge
   *  leaves no room for it to extend rightwards. */
  readonly positions: ConnectedPosition[] = [
    { originX: 'start', originY: 'bottom', overlayX: 'start', overlayY: 'top', offsetY: 4 },
    { originX: 'start', originY: 'top', overlayX: 'start', overlayY: 'bottom', offsetY: -4 },
    { originX: 'end', originY: 'bottom', overlayX: 'end', overlayY: 'top', offsetY: 4 },
    { originX: 'end', originY: 'top', overlayX: 'end', overlayY: 'bottom', offsetY: -4 },
  ];
  /** The list's height limit: the room on the roomier side of the field, so it always fits on one of them. */
  readonly panelMaxHeight = signal(320);

  private readonly area = viewChild.required<ElementRef<HTMLTextAreaElement>>('area');
  private readonly connectedOverlay = viewChild(CdkConnectedOverlay);
  private readonly catalogRequests = new Subject<string>();
  private readonly previewRequests = new Subject<string>();
  private loadedPath: string | null = null;
  private forced = false;
  /** Set while the list is loading for a first open: it only opens once its content is known, so the overlay
   *  picks above or below for the list it will actually show. */
  private openWhenLoaded = false;

  constructor() {
    this.catalogRequests.pipe(
      switchMap(path => this.templates.catalog(path, this.context()).pipe(catchError(() => of({ path, items: [] })))),
      takeUntilDestroyed(this.destroyRef),
    ).subscribe(result => {
      this.loading.set(false);
      this.items.set(result.items);
      this.active.set(0);
      if (this.openWhenLoaded) {
        this.openWhenLoaded = false;
        this.fitToViewport();
        this.open.set(true);
      }
    });
    // The overlay positions itself when it opens; a list that then grows or shrinks (drilling in, filtering) must be
    // re-placed, or it stays on the side chosen for the old size and runs off the screen.
    effect(() => {
      this.visible();
      if (untracked(() => this.open())) {
        this.reposition();
      }
    });
    this.previewRequests.pipe(
      debounceTime(300),
      // a light's field says what even a plain value does with the light
      switchMap(source => source.includes('{{') || (this.lightVerdict() && source.trim())
        ? this.templates.preview(source, this.context()).pipe(catchError(() => of(null))) : of(null)),
      takeUntilDestroyed(this.destroyRef),
    ).subscribe(p => this.preview.set(p));
    interval(1000).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => {
      if (this.live() && !document.hidden) {
        this.previewRequests.next(this.value() ?? '');
      }
    });
    // Keep the height and preview in step with values set from outside (profile switch, command change).
    effect(() => {
      const v = this.value();
      this.context();
      untracked(() => {
        queueMicrotask(() => this.autoGrow());
        this.previewRequests.next(v ?? '');
      });
    });
  }

  ngAfterViewInit(): void {
    this.autoGrow();
    // The field moves whenever this component changes size — the text wrapping to another line, the preview line
    // appearing or changing — and in a layout anchored below it that moves the field itself; keep an open list
    // against the field's current edge.
    const observer = new ResizeObserver(() => {
      if (this.open()) {
        this.reposition();
      }
    });
    observer.observe(this.host.nativeElement);
    this.destroyRef.onDestroy(() => observer.disconnect());
  }

  isDrill(item: CompletionItem): boolean {
    return drillsDown(item);
  }

  onInput(): void {
    const el = this.area().nativeElement;
    this.value.set(el.value);
    this.autoGrow();
    this.refresh(false);
  }

  onCaretMove(): void {
    if (this.open()) {
      this.refresh(this.forced);
    }
  }

  onBlur(): void {
    this.close();
  }

  toggle(): void {
    if (this.open()) {
      this.close();
      return;
    }
    this.forced = true;
    this.area().nativeElement.focus();
    this.refresh(true);
  }

  onKey(event: KeyboardEvent): void {
    if (!this.open()) {
      if (event.key === ' ' && event.ctrlKey) {
        event.preventDefault();
        this.toggle();
      }
      return;
    }
    const count = this.visible().length;
    switch (event.key) {
      case 'ArrowDown':
        event.preventDefault();
        this.active.set(count ? (this.active() + 1) % count : 0);
        break;
      case 'ArrowUp':
        event.preventDefault();
        this.active.set(count ? (this.active() - 1 + count) % count : 0);
        break;
      case 'Enter':
      case 'Tab': {
        const item = this.visible()[this.active()];
        if (item) {
          event.preventDefault();
          this.choose(item);
        }
        break;
      }
      case 'Escape':
        event.preventDefault();
        this.close();
        break;
    }
  }

  choose(item: CompletionItem): void {
    const el = this.area().nativeElement;
    const caret = el.selectionStart ?? el.value.length;
    const ctx = completionContext(el.value, caret);
    const result = applyCompletion(el.value, caret, ctx, item);
    el.value = result.text;
    el.setSelectionRange(result.caret, result.caret);
    this.value.set(result.text);
    this.autoGrow();
    if (drillsDown(item)) {
      this.refresh(true);
    } else {
      this.close();
    }
  }

  /** Recomputes what the caret is completing; opens the list inside a tag (or when forced by the toggle). */
  private refresh(force: boolean): void {
    const el = this.area().nativeElement;
    const ctx: CompletionContext = completionContext(el.value, el.selectionStart ?? el.value.length);
    if (!ctx.inTag && !force) {
      this.close();
      return;
    }
    const wasOpen = this.open();
    this.partial.set(ctx.partial);
    this.path.set(ctx.path);
    if (!wasOpen || this.loadedPath !== ctx.path) {
      this.loadedPath = ctx.path;
      this.loading.set(true);
      this.openWhenLoaded = !wasOpen;
      this.catalogRequests.next(ctx.path);
    } else {
      this.active.set(0);
    }
  }

  private close(): void {
    this.forced = false;
    this.openWhenLoaded = false;
    this.open.set(false);
  }

  /** Re-places the open list after its size changed, flipping it above the field when it no longer fits below. */
  reposition(): void {
    requestAnimationFrame(() => this.connectedOverlay()?.overlayRef?.updatePosition());
  }

  private fitToViewport(): void {
    const rect = this.area().nativeElement.getBoundingClientRect();
    const room = Math.max(window.innerHeight - rect.bottom, rect.top) - 20;
    this.panelMaxHeight.set(Math.max(120, Math.min(320, room)));
  }

  private autoGrow(): void {
    const el = this.area()?.nativeElement;
    if (!el) return;
    el.style.height = 'auto';
    el.style.height = el.scrollHeight + 2 + 'px';
  }
}

/** What a light does with its condition's output, as the backend reads it (FeedbackService.light). */
export function lightState(output: string | null | undefined): 'on' | 'off' | 'blink' {
  switch ((output ?? '').trim().toLowerCase()) {
    case 'true': case 'on': case '1': case 'yes': return 'on';
    case 'blink': return 'blink';
    default: return 'off';
  }
}
