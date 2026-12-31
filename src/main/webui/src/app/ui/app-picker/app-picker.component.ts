import { afterNextRender, ChangeDetectionStrategy, Component, computed, ElementRef, inject, Injector, input, linkedSignal, model, output, signal } from '@angular/core';
import { IconComponent } from '../icon/icon.component';
import { AutofocusDirective } from '../autofocus.directive';

export interface PickerItem {
  key: string;
  label: string;
  icon?: string | null;   // data-URI image (real process/device icon)
  sub?: string;           // right-aligned tag, e.g. OUTPUT / INPUT
  group?: string;         // heading above the first of a run of items with this group
}

/**
 * Searchable app / audio-device picker. Decoupled from data sources: feed it
 * `items`; it handles filtering, single/multi selection and the icon tiles.
 * Real icons render when provided; otherwise a colored letter tile is shown.
 * ↑/↓ move through the list and Enter picks, while the search field keeps the focus.
 */
@Component({
  selector: 'pc-app-picker',
  standalone: true,
  imports: [IconComponent, AutofocusDirective],
  template: `
    <div class="picker">
      <div class="head">
        <pc-icon name="search" [size]="15"></pc-icon>
        <input class="q" pcAutofocus [value]="query()" (input)="query.set($any($event.target).value)" (keydown)="onKey($event)"
               [placeholder]="placeholder()" spellcheck="false">
        @if (multi() && value().length) {
          <span class="count">{{ value().length }} selected</span>
        }
      </div>
      <div class="list" (mouseleave)="lit.set(false)">
        @if (typed(); as name) {
          <button type="button" class="row" [class.active]="lit() && active() === 0" (mousemove)="point(0)" (click)="toggle(name); query.set('')">
            <span class="tile"><pc-icon name="plus" [size]="13"></pc-icon></span>
            <span class="name">{{ multi() ? 'Add' : 'Use' }} “{{ name }}”</span>
          </button>
        }
        @for (it of filtered(); track it.key; let i = $index) {
          @if (it.group && it.group !== filtered()[i - 1]?.group) { <div class="group">{{ it.group }}</div> }
          <button type="button" class="row" [class.sel]="isSel(it.key)" [attr.data-at]="i + (typed() ? 1 : 0)" [class.active]="lit() && active() === i + (typed() ? 1 : 0)" (mousemove)="point(i + (typed() ? 1 : 0))" (click)="toggle(it.key)">
            <span class="tile" [style.background]="tileBg(it)">
              @if (it.icon) { <img [src]="it.icon" alt=""> } @else { {{ letter(it.label) }} }
            </span>
            <span class="name">{{ it.label }}</span>
            @if (it.sub) { <span class="sub">{{ it.sub }}</span> }
            @if (multi()) {
              <span class="check" [class.on]="isSel(it.key)">
                @if (isSel(it.key)) { <pc-icon name="check" [size]="11" [strokeWidth]="3.5"></pc-icon> }
              </span>
            } @else if (isSel(it.key)) {
              <pc-icon name="check" [size]="14" [strokeWidth]="3"></pc-icon>
            }
          </button>
        }
        @if (!filtered().length && !typed()) {
          <div class="empty">{{ emptyText() }}</div>
        }
      </div>
    </div>
  `,
  styles: [`
    .picker { background: var(--input); border: 1px solid var(--line); border-radius: var(--r-lg); overflow: hidden; }
    .head { display: flex; align-items: center; gap: 9px; padding: 11px 13px; border-bottom: 1px solid var(--line-hair); }
    .head pc-icon { color: var(--text-3); }
    .q { flex: 1; min-width: 0; background: transparent; border: none; outline: none; color: var(--text-1); font-size: 13px; }
    .q::placeholder { color: var(--text-3); }
    .count { font-family: var(--font-mono); font-size: 10px; color: var(--accent-fg); background: var(--accent-tint); padding: 3px 8px; border-radius: var(--r-pill); }
    .list { max-height: 260px; overflow-y: auto; }
    .row { display: flex; align-items: center; gap: 11px; width: 100%; text-align: left; border: none; background: transparent; color: var(--text-1); cursor: pointer; padding: 10px 13px; }
    .row.active { background: var(--row-hover); }
    .row.sel { color: var(--accent-text); }
    .tile { width: 28px; height: 28px; border-radius: 7px; display: flex; align-items: center; justify-content: center; font-weight: 700; font-size: 12px; color: #fff; flex: none; overflow: hidden; }
    .tile img { width: 100%; height: 100%; object-fit: contain; }
    .name { font-size: 13.5px; flex: 1; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .sub { font-family: var(--font-mono); font-size: 9.5px; color: var(--text-3); }
    .group { padding: 10px 13px 4px; font-family: var(--font-mono); font-size: 10px; letter-spacing: .04em; color: var(--text-3); text-transform: uppercase; }
    .check { width: 18px; height: 18px; border-radius: 5px; border: 1.5px solid var(--line-2); display: flex; align-items: center; justify-content: center; color: var(--accent-ink); }
    .check.on { background: var(--accent); border-color: var(--accent-fg); }
    .row pc-icon { color: var(--accent-fg); }
    .empty { padding: 18px; text-align: center; color: var(--text-3); font-size: 12.5px; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AppPickerComponent {
  readonly items = input.required<PickerItem[]>();
  readonly multi = input<boolean>(false);
  readonly value = model<string[]>([]);
  readonly placeholder = input<string>('Search apps…');
  /** What is typed can be added too, when it is no item. */
  readonly allowCustom = input<boolean>(false);
  readonly emptyText = input<string>('Nothing found');
  /** Fires after a single-select pick (consumer can close a popover). */
  readonly picked = output<string>();

  readonly query = signal('');

  readonly filtered = computed(() => {
    const q = this.query().trim().toLowerCase();
    const list = this.items();
    if (!q) return list;
    return list.filter(i => i.label.toLowerCase().includes(q) || i.key.toLowerCase().includes(q));
  });

  /** The typed text to offer: one that no item goes by. */
  readonly typed = computed(() => {
    const q = this.query().trim();
    const known = (text: string) => text.toLowerCase() === q.toLowerCase();
    return this.allowCustom() && q && !this.items().some(i => known(i.key) || known(i.label)) && !this.value().some(known) ? q : '';
  });

  /** The row ↑/↓ are on, the typed name counting as the first: at the start the chosen item, and while searching the best match. */
  readonly active = linkedSignal(() => {
    const offset = this.typed() ? 1 : 0;
    if (this.query().trim()) return this.filtered().length ? offset : 0;
    return this.multi() ? 0 : Math.max(0, this.filtered().findIndex(i => this.isSel(i.key)));
  });
  /** The row ↑/↓ are on shows it: while searching, and once the pointer or a key is on it. */
  readonly lit = linkedSignal(() => !!this.query().trim());
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);

  constructor() {
    afterNextRender(() => { if (!this.multi()) this.host.nativeElement.querySelector(`[data-at="${this.active()}"]`)?.scrollIntoView({ block: 'center' }); });
  }

  onKey(e: KeyboardEvent): void {
    const rows = this.filtered().length + (this.typed() ? 1 : 0);
    if (!rows || !['ArrowDown', 'ArrowUp', 'Enter'].includes(e.key)) return;
    e.preventDefault();
    if (e.key === 'Enter') {
      this.host.nativeElement.querySelector<HTMLElement>('.row.active')?.click();
      return;
    }
    // the first arrow goes on from the chosen row, or shows where the arrows start
    const chosen = !this.multi() && this.value().length > 0 && !this.typed() && this.isSel(this.filtered()[this.active()]?.key ?? '');
    if (this.lit() || chosen) this.active.set((this.active() + (e.key === 'ArrowDown' ? 1 : rows - 1)) % rows);
    this.lit.set(true);
    afterNextRender(() => this.reveal('nearest'), { injector: this.injector });
  }

  private reveal(block: ScrollLogicalPosition): void {
    this.host.nativeElement.querySelector('.row.active')?.scrollIntoView({ block });
  }

  point(at: number): void {
    this.active.set(at);
    this.lit.set(true);
  }

  isSel(key: string): boolean { return this.value().includes(key); }

  toggle(key: string): void {
    if (this.multi()) {
      const cur = this.value();
      this.value.set(cur.includes(key) ? cur.filter(k => k !== key) : [...cur, key]);
    } else {
      this.value.set([key]);
      this.picked.emit(key);
    }
  }

  letter(label: string): string { return (label.trim()[0] ?? '?').toUpperCase(); }

  tileBg(it: PickerItem): string {
    if (it.icon) return 'var(--raised)';
    // deterministic hue from the label so tiles look stable across renders
    let h = 0;
    for (const ch of it.label) h = (h * 31 + ch.charCodeAt(0)) % 360;
    return `linear-gradient(135deg, hsl(${h},55%,52%), hsl(${(h + 28) % 360},55%,38%))`;
  }
}
