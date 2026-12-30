import { inject, Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { CopiedLook, NotificationAlert, OutputSetting } from '../../models/generated/backend.types';
import { ConditionKind } from './condition-card.component';

/** A control's own color, as the kind of control it is on has it. */
export type CopiedColor = Pick<CopiedLook, 'knob' | 'slider' | 'sliderLabel' | 'logo'>;

/** What was last copied of what a control shows, which the backend keeps for every window of the UI, as it does copied actions. */
@Injectable({ providedIn: 'root' })
export class LookClipboardService {
  private readonly http = inject(HttpClient);

  copy(look: CopiedLook): Observable<void> { return this.http.put<void>('/api/look-clipboard', look); }
  read(): Observable<CopiedLook> { return this.http.get<CopiedLook>('/api/look-clipboard'); }
}

/** The place something is pasted: what shows there, and which of the control's two lists. */
export interface PastePlace {
  kind: ConditionKind;
  own: boolean;
  /** Only notifications count there: the panel shows one light over all its controls. */
  notificationsOnly: boolean;
  /** The control has "Is muted" of its own. */
  hasMuted: boolean;
}

/** What of a copy fits a place. */
export interface Pasted {
  lines: NotificationAlert[];
  /** How "Is muted" of the control's own action looks. */
  muted?: NotificationAlert;
  color?: CopiedColor;
  output?: OutputSetting;
}

/**
 * What of the copy the place takes. A line keeps what it is about everywhere, and how it looks only on the same kind of
 * control. What a control shows otherwise is the profile's, so it goes with the profile's own list.
 */
export function pastedLook(look: CopiedLook, to: PastePlace): Pasted {
  const same = look.kind === to.kind;
  const lines = look.lines
    .filter(a => a.trigger === 'MUTED' ? !!a.source && to.own && same && !to.notificationsOnly : a.trigger !== 'CONDITION' || !to.notificationsOnly)
    .map(a => ({ ...(same ? a : plain(a)), id: crypto.randomUUID() }));
  if (!same || !to.own || to.notificationsOnly) return { lines };
  const { knob, slider, sliderLabel, logo, output } = look;
  return {
    lines,
    muted: to.hasMuted ? look.lines.find(a => a.trigger === 'MUTED' && !a.source) : undefined,
    color: to.kind === 'color' && (knob || slider || logo) ? { knob, slider, sliderLabel, logo } : undefined,
    output: to.kind !== 'color' ? output : undefined,
  };
}

/** A line as it is when added, about the same thing. */
function plain(a: NotificationAlert): NotificationAlert {
  const blinks = a.trigger !== 'CONDITION' && a.trigger !== 'MIC_IN_USE';
  return {
    trigger: a.trigger, app: a.app, exceptApps: a.exceptApps, pattern: a.pattern, condition: a.condition, stopAfterSeconds: a.stopAfterSeconds,
    disabled: a.disabled, color: NEW_COLOR, effect: blinks ? 'BLINK' : 'STEADY', blink: blinks,
  };
}

export const NEW_COLOR = '#8A5CFF';
