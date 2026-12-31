import { HttpClient } from '@angular/common/http';
import { computed, inject, Injectable, Signal, signal } from '@angular/core';
import { DeviceLayout } from '../../models/generated/backend.types';
import { DeviceStateService } from '../../services/device-state.service';
import { isVirtual } from '../../services/virtual-devices';

type LayoutItem = DeviceLayout['items'][number];

/** The function a device is in when none of its buttons has switched it. */
export const NORMAL = 'normal';

/**
 * Which function the drawing of each device shows, for a device that switches its controls to a second function by
 * itself (Master, Layer B). Kept for the session, so Home and the control page show the same one; it starts on normal.
 * A virtual device's is kept by the backend, so that its window on the screen shows the same one too.
 */
@Injectable({ providedIn: 'root' })
export class DeviceFunctionService {
  private readonly http = inject(HttpClient);
  private readonly state = inject(DeviceStateService);
  private readonly shownBySerial = signal<Record<string, string>>({});
  /** The function pointed at in the switch above a device's drawing, which marks its controls there. */
  private readonly pointedAt = signal<{ serial: string; fn: string } | null>(null);

  shownFor(serial: () => string | null | undefined): Signal<string> {
    return computed(() => {
      const s = serial();
      return (s && (isVirtual(s) ? this.state.devices()[s]?.function : this.shownBySerial()[s])) || NORMAL;
    });
  }

  pointedFor(serial: () => string | null | undefined): Signal<string | null> {
    return computed(() => {
      const p = this.pointedAt();
      return p && p.serial === serial() ? p.fn : null;
    });
  }

  show(serial: string, fn: string): void {
    if (isVirtual(serial)) {
      if (this.state.devices()[serial]?.function !== fn) {
        this.http.put<void>(`/api/midi/virtual/${encodeURIComponent(serial)}/function`, { function: fn }).subscribe();
      }
      return;
    }
    this.shownBySerial.update(m => m[serial] === fn ? m : { ...m, [serial]: fn });
  }

  point(serial: string, fn: string | null): void {
    this.pointedAt.set(fn ? { serial, fn } : null);
  }
}

/** Whether the drawing shows the item while `shown` is: it works in every function, or in that one. */
export function shownIn(item: LayoutItem, shown: string): boolean {
  return !item.worksIn || item.worksIn === shown;
}

/** The function the device is in after `item`, a switching button, is pressed: pressed again, a button switches back to normal. */
export function afterPress(item: LayoutItem, shown: string): string | null {
  if (!item.switchesTo) return null;
  if (item.switchesTo === NORMAL) return NORMAL;
  return shown === item.switchesTo ? NORMAL : item.switchesTo;
}

/**
 * The control of function `target` in the place of `item`, which works in another one: the one its rectangle overlaps most,
 * so the control page moves from Fader to Master fader and back. Null when none overlaps, or `item` works in every function.
 */
export function counterpart(items: readonly LayoutItem[], item: LayoutItem, target: string): LayoutItem | null {
  if (!item.worksIn || item.worksIn === target) return null;
  let best: LayoutItem | null = null;
  let bestArea = 0;
  for (const other of items) {
    if (other.worksIn !== target) continue;
    const w = Math.min(item.x + item.w, other.x + other.w) - Math.max(item.x, other.x);
    const h = Math.min(item.y + item.h, other.y + other.h) - Math.max(item.y, other.y);
    if (w > 0 && h > 0 && w * h > bestArea) {
      best = other;
      bestArea = w * h;
    }
  }
  return best;
}
