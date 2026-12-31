import { ChangeDetectionStrategy, ChangeDetectorRef, Component, computed, inject, Injector, input, model, output, signal } from '@angular/core';
import { OverlayModule } from '@angular/cdk/overlay';
import { A11yModule, ActiveDescendantKeyManager, Highlightable } from '@angular/cdk/a11y';
import { IconComponent, IconName } from '../icon/icon.component';
import { StatusDotComponent, StatusKind } from '../status-dot/status-dot.component';

export interface SelectOption<T = string> {
  value: T;
  label: string;
  status?: StatusKind;
  badge?: string;       // e.g. "MAIN"
  hint?: string;        // e.g. "auto", "offline"
  disabled?: boolean;
  font?: string;        // render this option's label in the given font-family (e.g. a font picker)
  icon?: string | null; // data-URI image shown before the label (e.g. an app's icon)
  glyph?: IconName;     // icon of the app's own shown before the label
  light?: 'on' | 'off' | 'blink'; // a small light before the label
  tag?: string;         // e.g. "DEFAULT": where the value comes from, in an outline after the label
  group?: string;       // heading shown above the first option of a run of options with this group
}

let nextOptionId = 0;

/** Wraps an option for CDK's ActiveDescendantKeyManager (which drives ↑/↓/Home/End, wrap and
 *  disabled-skip). The manager toggles {@link active} on the highlighted item; the template renders it. */
class ManagedOption<T> implements Highlightable {
  readonly id = `pc-opt-${nextOptionId++}`;
  active = false;
  constructor(public opt: SelectOption<T>) {}
  get disabled(): boolean { return !!this.opt.disabled; }
  getLabel(): string { return this.opt.label; }
  setActiveStyles(): void { this.active = true; }
  setInactiveStyles(): void { this.active = false; }
}

/** Dropdown select built on the CDK overlay. Keyboard navigation is handled by CDK's
 *  ActiveDescendantKeyManager (↑/↓ move the highlight, Home/End jump, Enter picks, Esc closes; closed ↑/↓
 *  step the value like a native select). Lists over 10 options get a filter field (auto-focused on open). */
@Component({
  selector: 'pc-select',
  standalone: true,
  imports: [OverlayModule, A11yModule, IconComponent, StatusDotComponent],
  template: `
    <button type="button" class="trigger" [class.block]="block()" cdkOverlayOrigin #trigger="cdkOverlayOrigin"
            role="combobox" [attr.aria-expanded]="open()" (click)="toggle()" (keydown)="onKey($event)">
      @if (microLabel()) { <span class="micro-label">{{ microLabel() }}</span> }
      <ng-content select="[selectPrefix]"></ng-content>
      @if (triggerIcon() && selectedIcon(); as icon) { <img class="ico" [src]="icon" alt=""> }
      @if (selected()?.glyph; as glyph) { <pc-icon class="glyph" [name]="glyph" [size]="14"></pc-icon> }
      @if (selected()?.light; as light) { <span class="light" [class.on]="light !== 'off'" [class.blink]="light === 'blink'"></span> }
      <span class="val" [style.font-family]="selectedFont()">{{ selectedLabel() }}</span>
      @if (selected()?.tag; as tag) { <span class="pc-tag">{{ tag }}</span> }
      <pc-icon name="chevron-down" [size]="13" [strokeWidth]="2.5"></pc-icon>
    </button>

    <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="trigger" [cdkConnectedOverlayOpen]="open()"
                 [cdkConnectedOverlayHasBackdrop]="true" cdkConnectedOverlayBackdropClass="cdk-overlay-transparent-backdrop"
                 [cdkConnectedOverlayWidth]="panelWidth()" [cdkConnectedOverlayOffsetY]="6"
                 (backdropClick)="open.set(false)" (detach)="open.set(false)">
      <div class="pc-select-panel panel" cdkTrapFocus [cdkTrapFocusAutoCapture]="showFilter()">
        @if (showFilter()) {
          <input class="filter" type="text" [value]="filter()" [placeholder]="filterPlaceholder()" cdkFocusInitial
                 role="combobox" aria-controls="pc-select-list" [attr.aria-activedescendant]="keyManager.activeItem?.id"
                 (input)="setFilter($event)" (keydown)="onKey($event)" (focus)="$any($event.target).select()" />
        }
        <div class="opts" id="pc-select-list" role="listbox" (mouseleave)="lit.set(false)">
          @for (item of items(); track item.id; let i = $index) {
            @if (item.opt.group && item.opt.group !== items()[i - 1]?.opt?.group) {
              <div class="group">{{ item.opt.group }}</div>
            } @else if (!item.opt.group && items()[i - 1]?.opt?.group) {
              <div class="divider"></div>
            }
            <button type="button" class="opt" role="option" [attr.id]="item.id"
                    [class.selected]="item.opt.value === value()" [class.active]="item.active && lit()"
                    [attr.aria-selected]="item.opt.value === value()" [disabled]="item.disabled"
                    (click)="pick(item.opt)" (mousemove)="setActive(i)">
              @if (item.opt.status) { <pc-status-dot [kind]="item.opt.status" [size]="7"></pc-status-dot> }
              @if (item.opt.icon) { <img class="ico" [class.drawing]="iconSize() > 18" [src]="item.opt.icon" alt="" [style.width.px]="iconSize()" [style.height.px]="iconSize()"> }
              @if (item.opt.glyph) { <pc-icon class="glyph" [name]="item.opt.glyph" [size]="14"></pc-icon> }
              @if (item.opt.light) { <span class="light" [class.on]="item.opt.light !== 'off'" [class.blink]="item.opt.light === 'blink'"></span> }
              <span class="opt-label" [style.font-family]="item.opt.font">{{ item.opt.label }}</span>
              @if (item.opt.hint) { <span class="hint">{{ item.opt.hint }}</span> }
              @if (item.opt.tag) { <span class="pc-tag">{{ item.opt.tag }}</span> }
              @if (item.opt.badge) { <span class="badge">{{ item.opt.badge }}</span> }
              <span class="check">@if (item.opt.value === value()) { <pc-icon name="check" [size]="14" [strokeWidth]="3"></pc-icon> }</span>
            </button>
          }
          @if (items().length === 0) {
            <div class="empty">No matches</div>
          }
        </div>
        @if (footerLabel()) {
          <div class="divider"></div>
          <button type="button" class="opt footer" (click)="footerAction.emit(); open.set(false)">
            <pc-icon name="plus" [size]="13" [strokeWidth]="2.2"></pc-icon>
            <span class="opt-label">{{ footerLabel() }}</span>
          </button>
        }
      </div>
    </ng-template>
  `,
  styles: [`
    :host { display: inline-flex; }
    .trigger {
      display: inline-flex; align-items: center; gap: 9px; cursor: pointer;
      background: var(--panel); border: 1px solid var(--raised-line); border-radius: var(--r-md);
      padding: 9px 13px; color: var(--text-1); font-family: var(--font-ui); font-size: 13px;
    }
    .trigger.block { display: flex; width: 100%; }
    .trigger:hover { border-color: var(--line-2); }
    .trigger:focus-visible { outline: 2px solid var(--accent-fg); outline-offset: 1px; }
    .micro-label { font-family: var(--font-mono); font-size: 10px; color: var(--text-3); letter-spacing: .04em; }
    .val { flex: 1; text-align: left; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .ico { width: 18px; height: 18px; object-fit: contain; flex: none; }
    /* A larger drawing keeps the row's height: it reaches into the row's padding. */
    .ico.drawing { margin: -6px 5px -6px 0; }
    .ico.drawing ~ .opt-label { text-box: trim-both cap alphabetic; }
    .group { padding: 8px 11px 4px; font-family: var(--font-mono); font-size: 10px; letter-spacing: .04em; color: var(--text-3); text-transform: uppercase; }
    pc-icon { color: var(--text-2); }
    pc-icon.glyph { color: var(--accent-fg); flex: none; }
    .light { flex: none; width: 9px; height: 9px; border-radius: 50%; background: var(--veil-3); }
    .light.on { background: var(--accent); box-shadow: 0 0 6px var(--accent); }
    .light.blink { animation: pcp-blink 1s steps(1) infinite; }
    .panel {
      background: var(--popover); border: 1px solid var(--raised-line); border-radius: var(--r-lg);
      padding: 6px; box-shadow: var(--sh-pop); min-width: 160px; display: flex; flex-direction: column;
    }
    .filter {
      margin: 2px 2px 6px; padding: 8px 10px; border-radius: 7px; border: 1px solid var(--raised-line);
      background: var(--panel); color: var(--text-1); font-family: var(--font-ui); font-size: 13px; outline: none;
    }
    .filter:focus { border-color: var(--accent-fg); }
    .opts { max-height: 280px; overflow-y: auto; display: flex; flex-direction: column; }
    .opt {
      display: flex; align-items: center; gap: 9px; width: 100%; text-align: left;
      border: none; background: transparent; color: var(--text-soft); cursor: pointer;
      font-family: var(--font-ui); font-size: 13px; padding: 9px 11px; border-radius: 7px;
    }
    .opt.active:not(:disabled), .opt.footer:hover { background: var(--row-hover); color: var(--text-1); }
    .opt.selected, .opt.selected.active:not(:disabled) { color: var(--accent-text); }
    /* Every row keeps the room for it, so what stands before it lines up. */
    .check { flex: none; width: 14px; display: inline-flex; }
    .check pc-icon { color: var(--accent-fg); }
    .opt:disabled { opacity: .4; cursor: not-allowed; }
    .opt-label { flex: 1; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .hint { font-family: var(--font-mono); font-size: 9.5px; color: var(--text-3); }
    .empty { padding: 10px 11px; color: var(--text-3); font-size: 12.5px; }
    .badge {
      font-family: var(--font-mono); font-size: 9.5px; color: var(--accent-ink);
      background: var(--accent); padding: 2px 6px; border-radius: var(--r-pill); font-weight: 600;
    }
    .opt.footer, .opt.footer:hover { color: var(--accent-fg); }
    .divider { height: 1px; background: var(--line); margin: 4px 8px; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SelectComponent<T = string> {
  readonly options = input.required<SelectOption<T>[]>();
  /** The selected value. The select shows what it is given; a pick is only emitted, so a page that keeps or
   *  normalizes its value is always what shows. */
  readonly value = input<T>();
  readonly valueChange = output<T>();
  readonly placeholder = input<string>('Select…');
  readonly microLabel = input<string>('');
  /** Size of the options' icons; above 18 they are drawings that reach into the row's padding. */
  readonly iconSize = input<number>(18);
  /** Show the chosen option's icon in the button too. */
  readonly triggerIcon = input<boolean>(true);
  readonly block = input<boolean>(false);
  readonly panelWidth = input<number | string>('auto');
  readonly footerLabel = input<string>('');
  readonly footerAction = output<void>();

  /** Force the filter field on even for short lists (for pickers that are expected to grow, e.g. Discord targets). */
  readonly searchable = input<boolean>(false);

  /**
   * Turns the filter field into a value field: typed text that matches no option is offered as an
   * extra entry at the end of the list, so it can be committed as the value. For fields where the
   * accepted values are open-ended and the options are suggestions (e.g. an audio device matched on
   * part of its name, which must stay settable while that device is unplugged).
   */
  readonly allowCustom = input<boolean>(false);

  readonly open = model<boolean>(false);
  readonly filter = signal('');
  /** The row that is active shows it: once the pointer or a key is on it, not just because the list opened. */
  readonly lit = signal(false);

  private readonly cdr = inject(ChangeDetectorRef);
  private readonly injector = inject(Injector);

  /** Show the filter field for long lists, or whenever the caller opts in via [searchable]/[allowCustom]. */
  readonly showFilter = computed(() => this.searchable() || this.allowCustom() || this.options().length > 10);

  readonly filterPlaceholder = computed(() => this.allowCustom() ? 'Filter or type a value…' : 'Filter…');

  /** One stable wrapper per option value, reused across change-detection cycles. This is load-bearing:
   *  callers often pass `[options]` from a method (e.g. a device list) that returns a NEW array every CD,
   *  so without reuse the wrappers — and their `@for` track ids — would churn each cycle, destroying and
   *  recreating the option DOM mid-click and dropping the click (the cause of the device dropdown that
   *  "did nothing"). Reuse keeps DOM nodes stable and lets the key manager preserve the active item. */
  private readonly wrappers = new Map<T, ManagedOption<T>>();
  private readonly allItems = computed<ManagedOption<T>[]>(() => {
    const seen = new Set<T>();
    const result = this.options().map(o => {
      seen.add(o.value);
      const existing = this.wrappers.get(o.value);
      if (existing) {
        existing.opt = o; // refresh label/status/etc. without changing identity
        return existing;
      }
      const created = new ManagedOption(o);
      this.wrappers.set(o.value, created);
      return created;
    });
    for (const key of this.wrappers.keys()) {
      if (!seen.has(key)) this.wrappers.delete(key);
    }
    return result;
  });

  /** Holds the [allowCustom] entry. One reused instance, for the identity reason {@link wrappers} explains. */
  private readonly customWrapper = new ManagedOption<T>({ value: '' as T, label: '' });

  readonly items = computed<ManagedOption<T>[]>(() => {
    const typed = this.filter().trim();
    const q = typed.toLowerCase();
    const all = this.allItems();
    const matches = q ? all.filter(i => i.opt.label.toLowerCase().includes(q)) : all;
    // Offered last, so typing to narrow the list and pressing Enter still picks the matching option.
    if (this.allowCustom() && typed && !all.some(i => i.opt.label.toLowerCase() === q)) {
      this.customWrapper.opt = { value: typed as T, label: `Use “${typed}”` };
      return [...matches, this.customWrapper];
    }
    return matches;
  });

  /** CDK drives ↑/↓/Home/End, wrap and disabled-skip. The signal overload makes it track {@link items}
   *  itself (its own internal effect re-syncs the active item) — no manual rebuild on list changes. */
  protected readonly keyManager = new ActiveDescendantKeyManager<ManagedOption<T>>(this.items, this.injector)
    .withWrap().withHomeAndEnd().skipPredicate(i => i.disabled);

  readonly selected = computed(() => this.options().find(o => o.value === this.value()));
  readonly selectedLabel = computed(() => {
    const v = this.value();
    const match = this.options().find(o => o.value === v);
    if (match) return match.label;
    // A configured value absent from the current options (e.g. an integration is offline so its live list
    // is empty) still shows its raw value rather than the placeholder — so a saved selection never looks blank.
    return v === undefined || v === null || v === '' ? this.placeholder() : String(v);
  });
  readonly selectedFont = computed(() => this.options().find(o => o.value === this.value())?.font);
  readonly selectedIcon = computed(() => this.options().find(o => o.value === this.value())?.icon ?? null);

  toggle(): void {
    this.open() ? this.open.set(false) : this.openPanel();
  }

  private openPanel(): void {
    this.filter.set('');
    this.lit.set(false);
    this.open.set(true);
    // Highlight the currently-selected option (or the first enabled one).
    const sel = this.items().find(i => i.opt.value === this.value());
    sel ? this.keyManager.setActiveItem(sel) : this.keyManager.setFirstItemActive();
    this.cdr.markForCheck();
  }

  setFilter(e: Event): void {
    this.filter.set((e.target as HTMLInputElement).value);
    // Highlight the best remaining match, so Enter commits what the narrowed list is showing.
    this.keyManager.setFirstItemActive();
    this.lit.set(true);
  }

  setActive(i: number): void {
    if (this.lit() && this.keyManager.activeItemIndex === i) return;
    this.keyManager.setActiveItem(i);
    this.lit.set(true);
    this.cdr.markForCheck();
  }

  onKey(e: KeyboardEvent): void {
    if (!this.open()) {
      if (e.key === 'ArrowDown' || e.key === 'ArrowUp') { e.preventDefault(); this.cycleValue(e.key === 'ArrowDown' ? 1 : -1); }
      else if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); this.openPanel(); }
      return;
    }
    if (e.key === 'Enter') {
      e.preventDefault();
      const active = this.keyManager.activeItem;
      if (active && this.lit()) this.pick(active.opt);
      else this.open.set(false);
      return;
    }
    if (e.key === 'Escape') { e.preventDefault(); this.open.set(false); return; }
    // ↑/↓/Home/End — let the CDK manager drive (it preventDefaults the keys it handles).
    const arrow = e.key === 'ArrowDown' || e.key === 'ArrowUp';
    // the first arrow goes on from the chosen row, or shows where the arrows start
    if (arrow && !this.lit() && this.keyManager.activeItem && this.keyManager.activeItem.opt.value !== this.value()) e.preventDefault();
    else this.keyManager.onKeydown(e);
    if (arrow || e.key === 'Home' || e.key === 'End') this.lit.set(true);
    this.cdr.markForCheck();
    queueMicrotask(() => document.querySelector('.pc-select-panel .opt.active')?.scrollIntoView({ block: 'nearest' }));
  }

  /** Closed-state ↑/↓: step the selected value through the enabled options (like a native select). */
  private cycleValue(delta: number): void {
    const opts = this.options().filter(o => !o.disabled);
    if (!opts.length) return;
    const cur = opts.findIndex(o => o.value === this.value());
    const next = cur < 0 ? (delta > 0 ? 0 : opts.length - 1) : clamp(cur + delta, 0, opts.length - 1);
    this.valueChange.emit(opts[next].value);
  }

  pick(opt: SelectOption<T>): void {
    if (opt.disabled) return;
    this.valueChange.emit(opt.value);
    this.open.set(false);
  }
}

function clamp(n: number, lo: number, hi: number): number {
  return Math.min(Math.max(n, lo), hi);
}
