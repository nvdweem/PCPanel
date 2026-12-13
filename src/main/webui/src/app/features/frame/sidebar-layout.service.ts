import { Injectable, signal } from '@angular/core';

export const SIDEBAR_MIN = 220;
export const SIDEBAR_MAX = 400;
export const SIDEBAR_DEFAULT = 260;
export const SIDEBAR_RAIL = 84;
/** A drag that leaves the sidebar narrower than this collapses it to the rail. */
export const SIDEBAR_SNAP = (SIDEBAR_RAIL + SIDEBAR_MIN) / 2;

const STORAGE_KEY = 'pcpanel.sidebar';

interface Stored { width?: number; collapsed?: boolean; }

/** The sidebar's width and collapsed state, kept in the browser between sessions. Nothing collapses it on its own. */
@Injectable({ providedIn: 'root' })
export class SidebarLayoutService {
  private readonly stored = read();
  readonly width = signal(clampWidth(this.stored.width ?? SIDEBAR_DEFAULT));
  readonly collapsed = signal(!!this.stored.collapsed);
  /** The Add a device dialog, opened from the sidebar's + or Home's empty state. */
  readonly addDeviceOpen = signal(false);

  setWidth(width: number): void {
    this.width.set(clampWidth(width));
  }

  /** Collapses or expands while a drag moves, saved by {@link commitWidth} when it ends. */
  setCollapsed(collapsed: boolean): void { this.collapsed.set(collapsed); }

  /** Saves the layout once a drag ends, rather than on every pointer move. */
  commitWidth(): void { this.persist(); }

  toggleCollapsed(): void {
    this.collapsed.update(c => !c);
    this.persist();
  }

  private persist(): void {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify({ width: this.width(), collapsed: this.collapsed() } satisfies Stored));
    } catch { /* storage unavailable: the layout simply isn't remembered */ }
  }
}

function clampWidth(width: number): number {
  return Number.isFinite(width) ? Math.min(SIDEBAR_MAX, Math.max(SIDEBAR_MIN, Math.round(width))) : SIDEBAR_DEFAULT;
}

function read(): Stored {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    return raw ? JSON.parse(raw) as Stored : {};
  } catch {
    return {};
  }
}
