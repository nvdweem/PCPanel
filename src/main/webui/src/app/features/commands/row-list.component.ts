import { ChangeDetectionStrategy, Component, computed, ElementRef, HostListener, inject, input, output, signal, viewChild } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { ConnectedPosition, OverlayModule } from '@angular/cdk/overlay';
import { A11yModule } from '@angular/cdk/a11y';
import { FindableRow, ROW_GROUPS, searchRows } from './command-rows';
import { GroupStatus, GroupStatusService } from './group-status.service';
import { IntegrationDataService } from './integration-data.service';
import { IconComponent, IconName, PopupFitDirective, StatusDotComponent } from '../../ui';

/** One thing to pick: an action, or something a condition or text can be about. */
export interface ListRow extends FindableRow {
  icon: IconName;
  picture?: string;
  tooltip?: string;
  /** In an outline after it, such as DEFAULT. */
  tag?: string;
  /** Can't be picked on this system, though its group can. */
  unsupported?: boolean;
}
export interface ListGroup { id: string; label: string; short?: string; icon?: IconName; integration?: string; }
interface ShownGroup extends ListGroup, GroupStatus { rows: ListRow[]; }

/** Rows found by searching that go elsewhere, in a frame that says where. */
export interface ListFrame {
  title: string;
  sub: string;
  label: string;
  glyph?: string;
  /** What picking one does; without it they are to look at only. */
  add?: string;
}

/** The list's width where it has the room, and what it keeps from the window's edges. */
const WIDTH = 660;
const EDGE = 16;
/** Below this width the column of groups is narrower. */
const NARROW = 600;

/**
 * The list behind every "add action", "add condition" and "shows" button: the groups on the left, their rows on the right,
 * each with its icon and one line that explains it. It opens on All, every group below each other; a click
 * on a group shows only that one. An integration's group shows its connection; one that is switched off is left out.
 * Searching shows the matches of every group in one flat list, and the matching {@link framed} rows after them in a
 * {@link frame}, which {@link pickFramed} emits.
 *
 * The focus stays in the filter box: the arrows move through the rows, Enter picks and Esc closes. The list is as wide as
 * it needs, but no wider than the nearest `data-picker-room` around it.
 */
@Component({
  selector: 'pc-row-list',
  standalone: true,
  imports: [NgTemplateOutlet, OverlayModule, A11yModule, IconComponent, PopupFitDirective, StatusDotComponent],
  template: `
    <button #trigger type="button" [class]="triggerClass()" [class.open]="open()" [attr.title]="title() || null" [attr.aria-label]="ariaLabel() || null"
            cdkOverlayOrigin #trig="cdkOverlayOrigin" aria-haspopup="dialog" [attr.aria-expanded]="open()" (click)="toggle()">
      @switch (variant()) {
        @case ('tool') { @if (icon(); as icon) { <pc-icon [name]="icon" [size]="13"></pc-icon> } {{ triggerLabel() }} }
        @case ('field') {
          @if (icon(); as icon) { <pc-icon class="field-icon" [name]="icon" [size]="14"></pc-icon> }
          <span class="field-text">{{ triggerLabel() }}</span>
          @if (tag()) { <span class="pc-tag">{{ tag() }}</span> }
          <pc-icon name="chevron-down" [size]="13" [strokeWidth]="2.5"></pc-icon>
        }
        @case ('chip') { <pc-icon name="plus" [size]="12" [strokeWidth]="2"></pc-icon> {{ triggerLabel() }}@if (note()) {<span class="note"> · {{ note() }}</span>} }
        @default { <pc-icon name="plus" [size]="13" [strokeWidth]="2.4"></pc-icon> {{ triggerLabel() }} }
      }
    </button>
    <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="trig" [cdkConnectedOverlayOpen]="open()"
                 [cdkConnectedOverlayHasBackdrop]="true" cdkConnectedOverlayBackdropClass="cdk-overlay-transparent-backdrop"
                 [cdkConnectedOverlayWidth]="place().width" [cdkConnectedOverlayPositions]="positions()"
                 (backdropClick)="close()" (detach)="close()">
      <div class="menu" role="dialog" [attr.aria-label]="ariaLabel() || triggerLabel()" [class.narrow]="place().width < narrow"
           cdkTrapFocus [cdkTrapFocusAutoCapture]="true" [pcPopupFit]="trig" [pcPopupFitOver]="true" (keydown)="onKey($event)">
        <div class="filter">
          <pc-icon name="search" [size]="13"></pc-icon>
          <input class="filter-in" placeholder="Filter…" aria-label="Filter" autocomplete="off" spellcheck="false"
                 role="combobox" aria-expanded="true" aria-autocomplete="list" [attr.aria-controls]="listId"
                 [attr.aria-activedescendant]="activeIndex() >= 0 ? listId + '-' + activeIndex() : null"
                 [value]="query()" (input)="search($any($event.target).value)">
        </div>
        <div class="body">
          @if (!searching()) {
            <div class="groups" role="group" aria-label="Groups">
              <button type="button" class="grp" [class.on]="!group()" [attr.aria-pressed]="!group()" (click)="show(null)">
                <span class="grp-icon"><pc-icon name="grid" [size]="14"></pc-icon></span>
                <span class="grp-title">All</span><span class="count">{{ total() }}</span>
              </button>
              @for (g of groups(); track g.id; let i = $index) {
                @if (g.integration && !groups()[i - 1]?.integration) { <div class="grp-label"><span class="grp-name">Integrations</span></div> }
                <button type="button" class="grp" [class.on]="group() === g.id" [class.offline]="g.offline || g.unsupported"
                        [attr.aria-pressed]="group() === g.id" (click)="show(g.id)">
                  <span class="grp-icon">
                    @if (g.icon) { <pc-icon [name]="g.icon" [size]="14"></pc-icon> } @else { <pc-status-dot [kind]="g.status ?? 'idle'" [size]="6"></pc-status-dot> }
                  </span>
                  <span class="grp-title">{{ g.label }}</span><span class="count">{{ g.rows.length }}</span>
                </button>
              }
            </div>
          }
          <div #list class="rows" role="listbox" [id]="listId" [attr.aria-label]="ariaLabel() || triggerLabel()">
            @if (searching()) {
              @for (r of found(); track r.key) {
                <ng-container [ngTemplateOutlet]="rowTpl" [ngTemplateOutletContext]="{ $implicit: r, index: $index, framed: false }"></ng-container>
              }
              @if (foundFramed().length && frame(); as f) {
                <div class="frame" role="group" [attr.aria-label]="f.label">
                  <div class="frame-head">
                    @if (f.glyph) { <span class="glyph">{{ f.glyph }}</span> }
                    <span class="frame-text">
                      <span class="frame-title">{{ f.title }}</span>
                      <span class="frame-sub">{{ f.sub }}</span>
                    </span>
                  </div>
                  @for (r of foundFramed(); track r.key) {
                    <ng-container [ngTemplateOutlet]="rowTpl" [ngTemplateOutletContext]="{ $implicit: r, index: found().length + $index, framed: true }"></ng-container>
                  }
                </div>
              }
              @if (!shown().length) { <div class="none">Nothing matches</div> }
            } @else {
              @if (!group()) {
                @for (r of top(); track r.key) {
                  <ng-container [ngTemplateOutlet]="rowTpl" [ngTemplateOutletContext]="{ $implicit: r, index: $index, framed: false }"></ng-container>
                }
              }
              @for (g of shownGroups(); track g.id) {
                <div class="grp-label">
                  @if (g.status) { <pc-status-dot [kind]="g.status" [size]="6"></pc-status-dot> }
                  <span class="grp-name">{{ g.label }}</span>
                  @if (g.statusText) { <span class="grp-status">{{ g.statusText }}</span> }
                </div>
                @for (r of g.rows; track r.key) {
                  <ng-container [ngTemplateOutlet]="rowTpl" [ngTemplateOutletContext]="{ $implicit: r, index: offsets().get(g.id)! + $index, framed: false }"></ng-container>
                }
              }
            }
          </div>
        </div>
      </div>
    </ng-template>
    <ng-template #rowTpl let-r let-index="index" let-framed="framed">
      @let at = statusOf(r);
      <button type="button" role="option" tabindex="-1" class="row" [id]="listId + '-' + index" [class.active]="activeIndex() === index"
              [attr.aria-selected]="activeIndex() === index" [class.offline]="at.offline || at.unsupported" [disabled]="!canUse(r, framed)"
              [title]="r.tooltip ?? ''" (mousemove)="active.set(index)" (click)="choose(r, framed)">
        @if (r.picture) { <img class="tile" [src]="r.picture" alt=""> } @else { <span class="tile"><pc-icon [name]="r.icon" [size]="14"></pc-icon></span> }
        <span class="row-main">
          <span class="row-name">{{ r.name }}</span>
          @if (r.description) { <span class="row-desc">{{ r.description }}</span> }
        </span>
        @if (framed && activeIndex() === index && frame()?.add; as add) {
          <span class="row-add"><pc-icon name="plus" [size]="12"></pc-icon> {{ add }}</span>
        } @else if (searching()) {
          <span class="row-group">{{ groupName(r) }}</span>
        }
        @if (r.tag) { <span class="pc-tag">{{ r.tag }}</span> }
      </button>
    </ng-template>
  `,
  styleUrl: './row-list.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RowListComponent {
  private static count = 0;
  private readonly integrations = inject(IntegrationDataService);
  private readonly status = inject(GroupStatusService);

  readonly rows = input.required<ListRow[]>();
  /** Rows above the groups, such as what it is without a choice. */
  readonly top = input<ListRow[]>([]);
  /** A group of the list's own, before the others. */
  readonly firstGroup = input<ListGroup | null>(null);
  readonly framed = input<ListRow[]>([]);
  readonly frame = input<ListFrame | null>(null);
  readonly triggerLabel = input<string>('');
  /** In gray after the label of a chip. */
  readonly note = input<string>('');
  readonly icon = input<IconName | null>(null);
  readonly tag = input<string>('');
  readonly title = input<string>('');
  readonly ariaLabel = input<string>('');
  /** 'subtle': a small dashed button (nested editors); 'chip': a dashed chip; 'field': a select that shows the choice; 'tool': a button of the text editor. */
  readonly variant = input<'subtle' | 'chip' | 'field' | 'tool'>('subtle');
  /** The side of the button the list lines up with. */
  readonly side = input<'start' | 'end'>('start');
  readonly pick = output<ListRow>();
  readonly pickFramed = output<ListRow>();
  readonly opened = output<void>();
  readonly closed = output<void>();

  readonly triggerClass = computed(() => ({ subtle: 'pc-btn trigger', chip: 'pc-chip dashed chip-trigger', field: 'field-trigger', tool: 'tool-trigger' })[this.variant()]);

  readonly listId = `pc-rows-${RowListComponent.count++}`;
  readonly narrow = NARROW;
  readonly open = signal(false);
  readonly query = signal('');
  readonly searching = computed(() => !!this.query().trim());
  /** The group picked; null shows them all. One that is no longer in the list counts as all. */
  private readonly pickedGroup = signal<string | null>(null);
  readonly group = computed(() => this.groups().find(g => g.id === this.pickedGroup())?.id ?? null);
  /** The row the arrows or the pointer are on, by its place in {@link shown}; -1 for none. */
  readonly active = signal(-1);
  readonly activeIndex = computed(() => this.active() < this.shown().length ? this.active() : -1);

  private readonly trigger = viewChild.required<ElementRef<HTMLElement>>('trigger');
  private readonly list = viewChild<ElementRef<HTMLElement>>('list');
  readonly place = signal({ width: WIDTH, offsetX: 0 });
  /** Only under the button: with too little room there the list moves up over it (PopupFitDirective). */
  readonly positions = computed<ConnectedPosition[]>(() => {
    const side = this.side();
    return [{ originX: side, originY: 'bottom', overlayX: side, overlayY: 'top', offsetY: 6, offsetX: this.place().offsetX }];
  });

  toggle(): void {
    if (this.open()) {
      this.close();
      return;
    }
    this.query.set('');
    this.pickedGroup.set(null);
    this.active.set(-1);
    this.fitRoom();
    this.integrations.refreshSonarStatus();
    this.opened.emit();
    this.open.set(true);
  }

  close(): void {
    if (!this.open()) return;
    this.open.set(false);
    this.closed.emit();
  }

  @HostListener('window:resize')
  onResize(): void { if (this.open()) this.fitRoom(); }

  /** Sizes the list to the room it has, and keeps it within that room's sides. */
  private fitRoom(): void {
    const button = this.trigger().nativeElement;
    const from = button.getBoundingClientRect();
    const room = button.closest('[data-picker-room]')?.getBoundingClientRect();
    const left = Math.max(EDGE, room?.left ?? 0);
    const right = Math.min(window.innerWidth - EDGE, room?.right ?? Infinity);
    const width = Math.min(WIDTH, right - left);
    const start = this.side() === 'end' ? from.right - width : from.left;
    this.place.set({ width, offsetX: Math.max(left, Math.min(start, right - width)) - start });
  }

  // ── what it lists ──────────────────────────────────────────────────────────
  private readonly allGroups = computed<ListGroup[]>(() => [...(this.firstGroup() ? [this.firstGroup()!] : []), ...ROW_GROUPS]);
  readonly groups = computed<ShownGroup[]>(() => this.allGroups()
    .map(g => ({ ...g, ...this.status.statuses().get(g.id), rows: this.rows().filter(r => r.group === g.id && !r.replaces) }))
    .filter(g => g.rows.length));
  readonly total = computed(() => this.groups().reduce((n, g) => n + g.rows.length, 0));
  readonly shownGroups = computed(() => this.group() ? this.groups().filter(g => g.id === this.group()) : this.groups());
  /** Where each shown group's rows start in {@link shown}. */
  readonly offsets = computed(() => {
    const offsets = new Map<string, number>();
    let at = this.group() ? 0 : this.top().length;
    for (const g of this.shownGroups()) {
      offsets.set(g.id, at);
      at += g.rows.length;
    }
    return offsets;
  });

  readonly found = computed(() => searchRows([...this.top(), ...this.rows()], this.query()));
  readonly foundFramed = computed(() => this.frame() ? searchRows(this.framed(), this.query()) : []);
  /** Every row in view, in order. */
  readonly shown = computed<ListRow[]>(() => this.searching() ? [...this.found(), ...this.foundFramed()]
    : [...(this.group() ? [] : this.top()), ...this.shownGroups().flatMap(g => g.rows)]);

  statusOf(row: ListRow): GroupStatus { return row.unsupported ? { unsupported: true } : this.status.statuses().get(row.group) ?? {}; }

  groupName(row: ListRow): string {
    const group = this.allGroups().find(g => g.id === row.group);
    return group?.short ?? group?.label ?? '';
  }

  // ── using it ───────────────────────────────────────────────────────────────
  show(group: string | null): void {
    this.pickedGroup.set(group);
    this.active.set(-1);
    this.scrollToTop();
  }

  /** The first match is ready for Enter. */
  search(query: string): void {
    this.query.set(query);
    this.active.set(this.searching() ? this.next(-1, 1) : -1);
    this.scrollToTop();
  }

  onKey(event: KeyboardEvent): void {
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      const to = this.next(this.activeIndex(), event.key === 'ArrowDown' ? 1 : -1);
      if (to < 0) return;
      this.active.set(to);
      document.getElementById(`${this.listId}-${to}`)?.scrollIntoView({ block: 'nearest' });
    } else if (event.key === 'Enter' && event.target instanceof HTMLInputElement) {
      event.preventDefault();
      const at = this.activeIndex();
      if (at >= 0) this.choose(this.shown()[at], this.isFramed(at));
    }
  }

  private isFramed(at: number): boolean { return this.searching() && at >= this.found().length; }

  /** The next row that can be picked from {@code at}, or {@code at} itself at the end of the list. */
  private next(at: number, by: 1 | -1): number {
    const rows = this.shown();
    for (let i = at + by; i >= 0 && i < rows.length; i += by) if (this.canUse(rows[i], this.isFramed(i))) return i;
    return at;
  }

  canUse(row: ListRow, framed: boolean): boolean {
    return !this.statusOf(row).unsupported && (!framed || !!this.frame()?.add);
  }

  private scrollToTop(): void {
    const list = this.list()?.nativeElement;
    if (list) list.scrollTop = 0;
  }

  choose(row: ListRow, framed: boolean): void {
    if (!this.canUse(row, framed)) return;
    (framed ? this.pickFramed : this.pick).emit(row);
    this.close();
  }
}
